using System.Diagnostics;
using DeskDeck.Core.Server;
using InTheHand.Net.Sockets;

namespace DeskDeck.Companion;

/// <summary>
/// USB cable support. Uses Android's own adb tool to forward the phone's localhost:47821 to this PC
/// ("adb reverse"), so the phone connects through the cable with the same encrypted protocol.
/// Needs USB debugging on the phone and Android platform-tools (adb) on the PC.
/// </summary>
internal sealed class AdbBridge : IDisposable
{
    private readonly int _port;
    private readonly System.Threading.Timer _timer;
    private readonly HashSet<string> _forwarded = [];
    private int _busy;

    public AdbBridge(int port)
    {
        _port = port;
        _timer = new System.Threading.Timer(_ => Poll(), null, Timeout.Infinite, Timeout.Infinite);
    }

    public event Action? Changed;
    public bool Enabled { get; private set; }
    public string? AdbPath { get; private set; }
    public string Status { get; private set; } = "Off";

    public void SetEnabled(bool on)
    {
        Enabled = on;
        if (on) { AdbPath = FindAdb(); _timer.Change(0, 4000); }
        else { _timer.Change(Timeout.Infinite, Timeout.Infinite); _forwarded.Clear(); Set("Off"); }
    }

    private void Set(string s) { if (s != Status) { Status = s; Changed?.Invoke(); } }

    private void Poll()
    {
        if (Interlocked.Exchange(ref _busy, 1) == 1) return;
        try
        {
            AdbPath ??= FindAdb();
            if (AdbPath == null) { Set("adb not found. Install Android SDK Platform-Tools and add it to PATH."); return; }
            var (ok, output) = Run("devices");
            if (!ok) { Set("adb didn't respond."); return; }
            var devices = output.Split('\n').Skip(1).Select(l => l.Trim().Split('\t')).Where(p => p.Length == 2).ToList();
            var ready = devices.Where(p => p[1] == "device").Select(p => p[0]).ToList();
            if (devices.Any(p => p[1] == "unauthorized")) { Set("Phone found: tap Allow on the USB debugging prompt on the phone."); return; }
            if (ready.Count == 0) { _forwarded.Clear(); Set("Waiting for a phone on USB (turn on USB debugging)."); return; }
            foreach (var serial in ready)
            {
                var (listed, list) = Run($"-s {serial} reverse --list");
                if (listed && list.Contains($"tcp:{_port}")) { _forwarded.Add(serial); continue; }
                var (done, _) = Run($"-s {serial} reverse tcp:{_port} tcp:{_port}");
                if (done) _forwarded.Add(serial);
            }
            _forwarded.IntersectWith(ready);
            Set(_forwarded.Count > 0 ? $"Cable ready ({_forwarded.Count} phone{(_forwarded.Count > 1 ? "s" : "")})." : "Couldn't set up the cable link.");
        }
        catch (Exception e) { Set("USB error: " + e.Message); }
        finally { Interlocked.Exchange(ref _busy, 0); }
    }

    private (bool ok, string output) Run(string args)
    {
        var psi = new ProcessStartInfo(AdbPath!, args) { UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, RedirectStandardError = true };
        using var p = Process.Start(psi)!;
        var outTask = p.StandardOutput.ReadToEndAsync();
        if (!p.WaitForExit(6000)) { try { p.Kill(); } catch { } return (false, ""); }
        return (p.ExitCode == 0, outTask.Result);
    }

    private static string? FindAdb()
    {
        var candidates = new List<string>();
        foreach (var dir in (Environment.GetEnvironmentVariable("PATH") ?? "").Split(Path.PathSeparator))
            if (!string.IsNullOrWhiteSpace(dir)) candidates.Add(Path.Combine(dir.Trim('"'), "adb.exe"));
        foreach (var env in new[] { "ANDROID_HOME", "ANDROID_SDK_ROOT" })
            if (Environment.GetEnvironmentVariable(env) is { Length: > 0 } root) candidates.Add(Path.Combine(root, "platform-tools", "adb.exe"));
        candidates.Add(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Android", "Sdk", "platform-tools", "adb.exe"));
        candidates.Add(@"C:\platform-tools\adb.exe");
        candidates.Add(Path.Combine(AppContext.BaseDirectory, "platform-tools", "adb.exe"));
        return candidates.FirstOrDefault(File.Exists);
    }

    public void Dispose() => _timer.Dispose();
}

/// <summary>
/// Bluetooth support: a classic Bluetooth (RFCOMM) service the phone can connect to after the phone
/// and PC are paired in Windows Bluetooth settings. Runs the same encrypted DeskDeck protocol.
/// </summary>
internal sealed class BluetoothBridge : IDisposable
{
    public static readonly Guid ServiceId = new("6f1d6e1a-3c2b-4f4e-9d7a-5b1e0c9a7d42");
    private readonly DeckServer _server;
    private readonly Action<string> _log;
    private BluetoothListener? _listener;
    private CancellationTokenSource? _cts;

    public BluetoothBridge(DeckServer server, Action<string> log) { _server = server; _log = log; }

    public event Action? Changed;
    public bool Enabled { get; private set; }
    public string Status { get; private set; } = "Off";

    private void Set(string s) { Status = s; Changed?.Invoke(); }

    public void SetEnabled(bool on)
    {
        Stop();
        Enabled = on;
        if (!on) { Set("Off"); return; }
        try
        {
            _listener = new BluetoothListener(ServiceId) { ServiceName = "DeskDeck" };
            _listener.Start();
            _cts = new CancellationTokenSource();
            var token = _cts.Token;
            _ = Task.Run(() => AcceptLoop(token));
            Set("Ready. Pair the phone with this PC in Windows Bluetooth settings, then choose this PC in the app.");
        }
        catch (Exception e)
        {
            _listener = null;
            Set("Bluetooth isn't available: " + e.Message);
        }
    }

    private void AcceptLoop(CancellationToken token)
    {
        while (!token.IsCancellationRequested && _listener != null)
        {
            BluetoothClient client;
            try { client = _listener.AcceptBluetoothClient(); }
            catch { if (token.IsCancellationRequested) return; Thread.Sleep(500); continue; }
            _ = Task.Run(async () =>
            {
                using var c = client;
                string name;
                try { name = c.RemoteMachineName; } catch { name = "phone"; }
                try
                {
                    using var stream = c.GetStream();
                    await _server.AcceptStreamAsync(stream, $"Bluetooth ({name})");
                }
                catch (Exception e) { _log("Bluetooth connection ended: " + e.Message); }
            }, token);
        }
    }

    private void Stop()
    {
        _cts?.Cancel();
        try { _listener?.Stop(); } catch { }
        _listener = null;
    }

    public void Dispose() => Stop();
}
