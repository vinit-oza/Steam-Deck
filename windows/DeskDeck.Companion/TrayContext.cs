using System.Drawing.Drawing2D;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using DeskDeck.Core.Pairing;
using DeskDeck.Core.Server;
using DeskDeck.Core.Storage;

namespace DeskDeck.Companion;

/// <summary>Owns the tray icon, the store, the pairing window and the LAN server.</summary>
internal sealed class TrayContext : ApplicationContext
{
    public JsonDeckStore Store { get; }
    public PairingManager Pairing { get; } = new();
    public DeckServer? Server { get; private set; }
    public AdbBridge? Usb { get; private set; }
    public BluetoothBridge? Bluetooth { get; private set; }
    public MediaController? Media { get; private set; }
    public PcStatusSource? Status { get; private set; }
    public SystemStats? Stats { get; private set; }
    public ClipboardSync? Clip { get; private set; }
    public TransferList Transfers { get; } = new();
    /// <summary>Files from phones are saved here (Downloads\DeskDeck).</summary>
    public string IncomingDir { get; } = Path.Combine(KnownFolders.Downloads(), "DeskDeck");
    public NotifyIcon Tray => _tray;
    public string? ServerError { get; private set; }
    public ActivityLog Log { get; } = new();
    public (string name, DateTimeOffset at)? LastPaired { get; private set; }

    public bool IsConnected => (Server?.Connections.Count ?? 0) > 0;

    private readonly NotifyIcon _tray;
    private readonly SynchronizationContext _ui;
    private MainForm? _form;
    private bool _toldAboutTray;
    private string? _balloonFolder;

    public TrayContext(bool startMinimized)
    {
        var dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "DeskDeck");
        Store = new JsonDeckStore(Path.Combine(dir, "config.json"), new DpapiProtector(), Environment.MachineName);

        var menu = new ContextMenuStrip();
        // Creating the first control installs the WinForms UI synchronization context on this thread.
        _ui = SynchronizationContext.Current ?? new WindowsFormsSynchronizationContext();
        menu.Items.Add("Open DeskDeck", null, (_, _) => ShowForm(0));
        menu.Items.Add("Edit shortcuts…", null, (_, _) => ShowForm(global::DeskDeck.Companion.MainForm.PageShortcuts));
        menu.Items.Add("Send files to phone…", null, (_, _) => ShowForm(global::DeskDeck.Companion.MainForm.PageFiles));
        menu.Items.Add("Pair a phone…", null, (_, _) => ShowForm(global::DeskDeck.Companion.MainForm.PagePair));
        menu.Items.Add("Paired phones…", null, (_, _) => ShowForm(global::DeskDeck.Companion.MainForm.PagePhones));
        menu.Items.Add("Apps the phone can launch…", null, (_, _) => ShowForm(global::DeskDeck.Companion.MainForm.PageApps));
        var clip = new ToolStripMenuItem("Clipboard sync") { CheckOnClick = true };
        clip.Click += (_, _) =>
        {
            Store.SetFlag("clipboard", clip.Checked);
            Log.Add($"Clipboard sync turned {(clip.Checked ? "on" : "off")} on this PC");
        };
        menu.Opening += (_, _) => clip.Checked = Store.GetFlag("clipboard", true);
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add(clip);
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add("Exit", null, (_, _) => ExitThread());

        AppIcon = LoadIcon(null);
        _tray = new NotifyIcon { Icon = LoadIcon(SystemInformation.SmallIconSize), Visible = true, ContextMenuStrip = menu, Text = "DeskDeck Companion" };
        _tray.DoubleClick += (_, _) => ShowForm(0);
        _tray.BalloonTipClicked += (_, _) => { if (_balloonFolder != null) OpenFolder(_balloonFolder); };

        try
        {
            Media = new MediaController();
            _ = Media.StartAsync();
            Status = new PcStatusSource(Media);
            Status.Changed += () => Post(() => _form?.RefreshAll());
            Stats = new SystemStats();
            Server = new DeckServer(Store, new WindowsExecutor(Store, Media, Status), Pairing, Log.Add, status: Status,
                stats: Stats, transfers: new TransferOptions { IncomingDir = IncomingDir });
            Server.TransferChanged += u => Post(() => OnTransfer(u));
            Server.ConnectionsChanged += () => Post(() => { UpdateStatus(); if (!IsConnected) ScheduleTrim(); });
            Server.TransfersIdle += () => Post(ScheduleTrim);
            Server.DevicePaired += (_, name) => Post(() =>
            {
                LastPaired = (name, DateTimeOffset.Now);
                _tray.ShowBalloonTip(3000, "DeskDeck", $"Paired with {name}.", ToolTipIcon.Info);
                _form?.RefreshAll();
            });
            Server.LayoutChanged += _ => Post(() => _form?.RefreshShortcuts());
            Server.EditResult += (_, ok, err, op) => Post(() => _form?.ShowEditResult(ok, err, op));
            Server.Start();
            Clip = new ClipboardSync(Server, () => Store.GetFlag("clipboard", true), Log.Add);
            Clip.Post = (name, text) => Post(() => Clip.SetFromPhone(name, text));
            Usb = new AdbBridge(Store.Port);
            Usb.Changed += () => Post(() => _form?.RefreshAll());
            Usb.SetEnabled(Store.GetFlag("usb", false));
            Bluetooth = new BluetoothBridge(Server, Log.Add);
            Bluetooth.Changed += () => Post(() => _form?.RefreshAll());
            Bluetooth.SetEnabled(Store.GetFlag("bluetooth", false));
        }
        catch (SocketException e)
        {
            ServerError = $"Couldn't listen on port {Store.Port}: {e.Message}. Another program may be using it.";
            Log.Add(ServerError);
            Server = null;
        }
        UpdateStatus();
        if (!startMinimized) ShowForm(Store.Devices.Count == 0 ? global::DeskDeck.Companion.MainForm.PagePair : global::DeskDeck.Companion.MainForm.PageHome);
    }

    public void Post(Action a) => _ui.Post(_ => a(), null);

    private void OnTransfer(TransferUpdate u)
    {
        Transfers.Update(u);
        if (u.State == "done" && u.Incoming)
        {
            _balloonFolder = IncomingDir;
            _tray.ShowBalloonTip(4000, "DeskDeck", $"{u.Detail} from {u.DeviceName} in Downloads\\DeskDeck. Click to open.", ToolTipIcon.Info);
        }
        _form?.RefreshAll();
    }

    public static void OpenFolder(string dir, string? select = null)
    {
        try
        {
            Directory.CreateDirectory(dir);
            var args = select != null && File.Exists(select) ? $"/select,\"{select}\"" : $"\"{dir}\"";
            System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo("explorer.exe", args) { UseShellExecute = true });
        }
        catch (Exception) { }
    }

    /// <summary>
    /// The window (and its WebView2 browser processes, the biggest memory user) is closed, not hidden,
    /// when it goes to the tray. It's rebuilt in about a second when opened again.
    /// </summary>
    public void WindowClosedToTray()
    {
        _form = null;
        UpdateActivity();
        if (!_toldAboutTray)
        {
            _toldAboutTray = true;
            _balloonFolder = null;
            _tray.ShowBalloonTip(4000, "DeskDeck is still running", "Your phone stays connected. Right-click the tray icon and choose Exit to quit.", ToolTipIcon.Info);
        }
        Memory.Trim();
    }

    public void Exit() => ExitThread();

    /// <summary>How a phone is connected, from the remote end point text.</summary>
    public static string TransportOf(string remote) =>
        remote.StartsWith("Bluetooth") ? "Bluetooth" : remote.StartsWith("127.0.0.1") || remote.StartsWith("[::1]") ? "USB cable" : "Wi-Fi";

    public string StatusText()
    {
        if (ServerError != null) return "Error: " + ServerError;
        var conns = Server?.Connections ?? [];
        if (conns.Count > 0) return "Connected: " + string.Join(", ", conns.Select(c => $"{c.DeviceName} ({TransportOf(c.Remote)})"));
        return Store.Devices.Count == 0 ? "No phone paired yet" : "Waiting for your phone";
    }

    private System.Windows.Forms.Timer? _trimTimer;

    /// <summary>
    /// A few seconds after the last transfer ends (or the phone disconnects), give the memory it used back to
    /// Windows. Skipped if something started again in the meantime.
    /// </summary>
    private void ScheduleTrim()
    {
        _trimTimer ??= new System.Windows.Forms.Timer { Interval = 4000 };
        _trimTimer.Stop();
        _trimTimer.Tick -= OnTrimTick;
        _trimTimer.Tick += OnTrimTick;
        _trimTimer.Start();
    }

    private void OnTrimTick(object? sender, EventArgs e)
    {
        _trimTimer?.Stop();
        if (Server?.TransfersRunning == true) return;
        Memory.Trim();
    }

    /// <summary>Live PC status is only polled while a phone is connected or the window is open.</summary>
    private void UpdateActivity() => Status?.SetActive(IsConnected || (_form != null && !_form.IsDisposed));

    private void UpdateStatus()
    {
        UpdateActivity();
        var t = "DeskDeck: " + StatusText();
        _tray.Text = t.Length > 120 ? t[..120] : t;
        _form?.RefreshAll();
    }

    public void ShowForm(int tab)
    {
        if (_form == null || _form.IsDisposed) _form = new MainForm(this);
        UpdateActivity();
        _form.SelectTab(tab);
        _form.Show();
        if (_form.WindowState == FormWindowState.Minimized) _form.WindowState = FormWindowState.Normal;
        _form.Activate();
    }

    protected override void ExitThreadCore()
    {
        _tray.Visible = false;
        _trimTimer?.Dispose();
        _tray.Dispose();
        Usb?.Dispose();
        Bluetooth?.Dispose();
        Status?.Dispose();
        Clip?.Dispose();
        Stats?.Dispose();
        Media?.Dispose();
        Server?.DisposeAsync().AsTask().Wait(2000);
        base.ExitThreadCore();
    }

    /// <summary>IPv4 addresses the phone can try, LAN adapters with a gateway first.</summary>
    public static List<string> LocalAddresses()
    {
        var withGw = new List<string>();
        var other = new List<string>();
        foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (ni.OperationalStatus != OperationalStatus.Up) continue;
            if (ni.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;
            var props = ni.GetIPProperties();
            bool gw = props.GatewayAddresses.Any(g => g.Address.AddressFamily == AddressFamily.InterNetwork && !g.Address.Equals(System.Net.IPAddress.Any));
            foreach (var ua in props.UnicastAddresses)
            {
                if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                var s = ua.Address.ToString();
                if (s.StartsWith("169.254.")) continue;
                (gw ? withGw : other).Add(s);
            }
        }
        return withGw.Concat(other).Distinct().Take(4).ToList();
    }

    /// <summary>The window's icon (all sizes, for the title bar, taskbar and Alt+Tab).</summary>
    public Icon AppIcon { get; }

    /// <summary>The DeskDeck logo from deskdeck.ico (made by windows/tools/make_icon.py), at <paramref name="size"/> or all sizes.</summary>
    private static Icon LoadIcon(Size? size)
    {
        using var s = typeof(TrayContext).Assembly.GetManifestResourceStream("DeskDeck.Companion.deskdeck.ico")
            ?? throw new InvalidOperationException("deskdeck.ico is missing from the build");
        return size is { } sz ? new Icon(s, sz) : new Icon(s);
    }
}

internal sealed class ActivityLog
{
    private readonly List<string> _lines = [];
    public event Action? Changed;
    public void Add(string line)
    {
        lock (_lines)
        {
            _lines.Add($"{DateTime.Now:HH:mm:ss}  {line}");
            if (_lines.Count > 300) _lines.RemoveAt(0);
        }
        Changed?.Invoke();
    }
    public string[] Snapshot() { lock (_lines) return _lines.ToArray(); }
}

/// <summary>Latest state of recent file transfers, newest first, for the window.</summary>
internal sealed class TransferList
{
    private readonly List<TransferUpdate> _items = [];
    public void Update(TransferUpdate u)
    {
        lock (_items)
        {
            var i = _items.FindIndex(x => x.Id == u.Id);
            // A per-file "saved" update carries the path; keep the last one so the window can show it.
            if (i >= 0) { var keep = u.SavedPath ?? _items[i].SavedPath; _items.RemoveAt(i); u = u with { SavedPath = keep }; }
            _items.Insert(0, u);
            if (_items.Count > 20) _items.RemoveAt(_items.Count - 1);
        }
    }
    public TransferUpdate[] Snapshot() { lock (_items) return _items.ToArray(); }
}

internal static class KnownFolders
{
    private static readonly Guid DownloadsId = new("374DE290-123F-4565-9164-39C4925E467B");

    [System.Runtime.InteropServices.DllImport("shell32.dll")]
    private static extern int SHGetKnownFolderPath(in Guid id, uint flags, IntPtr token, out IntPtr path);

    /// <summary>The user's Downloads folder, even when it was moved to another drive.</summary>
    public static string Downloads()
    {
        try
        {
            if (SHGetKnownFolderPath(DownloadsId, 0, IntPtr.Zero, out var p) == 0)
            {
                try { return System.Runtime.InteropServices.Marshal.PtrToStringUni(p)!; }
                finally { System.Runtime.InteropServices.Marshal.FreeCoTaskMem(p); }
            }
        }
        catch (Exception) { }
        return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "Downloads");
    }
}

internal static class Memory
{
    [System.Runtime.InteropServices.DllImport("kernel32.dll")]
    private static extern bool SetProcessWorkingSetSize(IntPtr process, IntPtr min, IntPtr max);

    /// <summary>Gives memory back to Windows after the window closes.</summary>
    public static void Trim()
    {
        GC.Collect(2, GCCollectionMode.Aggressive, blocking: true, compacting: true);
        GC.WaitForPendingFinalizers();
        try { SetProcessWorkingSetSize(System.Diagnostics.Process.GetCurrentProcess().Handle, -1, -1); } catch (Exception) { }
    }
}
