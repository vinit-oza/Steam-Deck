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
    public NotifyIcon Tray => _tray;
    public string? ServerError { get; private set; }
    public ActivityLog Log { get; } = new();
    public (string name, DateTimeOffset at)? LastPaired { get; private set; }

    public bool IsConnected => (Server?.Connections.Count ?? 0) > 0;

    private readonly NotifyIcon _tray;
    private readonly SynchronizationContext _ui;
    private MainForm? _form;

    public TrayContext(bool startMinimized)
    {
        var dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "DeskDeck");
        Store = new JsonDeckStore(Path.Combine(dir, "config.json"), new DpapiProtector(), Environment.MachineName);

        var menu = new ContextMenuStrip();
        // Creating the first control installs the WinForms UI synchronization context on this thread.
        _ui = SynchronizationContext.Current ?? new WindowsFormsSynchronizationContext();
        menu.Items.Add("Open DeskDeck", null, (_, _) => ShowForm(0));
        menu.Items.Add("Edit shortcuts…", null, (_, _) => ShowForm(global::DeskDeck.Companion.MainForm.PageShortcuts));
        menu.Items.Add("Pair a phone…", null, (_, _) => ShowForm(global::DeskDeck.Companion.MainForm.PagePair));
        menu.Items.Add("Paired phones…", null, (_, _) => ShowForm(global::DeskDeck.Companion.MainForm.PagePhones));
        menu.Items.Add("Apps the phone can launch…", null, (_, _) => ShowForm(global::DeskDeck.Companion.MainForm.PageApps));
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add("Exit", null, (_, _) => ExitThread());

        _tray = new NotifyIcon { Icon = MakeIcon(), Visible = true, ContextMenuStrip = menu, Text = "DeskDeck Companion" };
        _tray.DoubleClick += (_, _) => ShowForm(0);

        try
        {
            Media = new MediaController();
            _ = Media.StartAsync();
            Status = new PcStatusSource(Media);
            Status.Changed += () => Post(() => _form?.RefreshAll());
            Server = new DeckServer(Store, new WindowsExecutor(Store, Media, Status), Pairing, Log.Add, status: Status);
            Server.ConnectionsChanged += () => Post(UpdateStatus);
            Server.DevicePaired += (_, name) => Post(() =>
            {
                LastPaired = (name, DateTimeOffset.Now);
                _tray.ShowBalloonTip(3000, "DeskDeck", $"Paired with {name}.", ToolTipIcon.Info);
                _form?.RefreshAll();
            });
            Server.LayoutChanged += _ => Post(() => _form?.RefreshShortcuts());
            Server.EditResult += (_, ok, err) => Post(() => _form?.ShowEditResult(ok, err));
            Server.Start();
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

    private void UpdateStatus()
    {
        var t = "DeskDeck: " + StatusText();
        _tray.Text = t.Length > 120 ? t[..120] : t;
        _form?.RefreshAll();
    }

    public void ShowForm(int tab)
    {
        if (_form == null || _form.IsDisposed) _form = new MainForm(this);
        _form.SelectTab(tab);
        _form.Show();
        if (_form.WindowState == FormWindowState.Minimized) _form.WindowState = FormWindowState.Normal;
        _form.Activate();
    }

    protected override void ExitThreadCore()
    {
        _tray.Visible = false;
        _tray.Dispose();
        Usb?.Dispose();
        Bluetooth?.Dispose();
        Status?.Dispose();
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

    private static Icon MakeIcon()
    {
        using var bmp = new Bitmap(32, 32);
        using (var g = Graphics.FromImage(bmp))
        {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            using var path = new GraphicsPath();
            path.AddArc(1, 1, 10, 10, 180, 90); path.AddArc(21, 1, 10, 10, 270, 90);
            path.AddArc(21, 21, 10, 10, 0, 90); path.AddArc(1, 21, 10, 10, 90, 90); path.CloseFigure();
            using var bg = new LinearGradientBrush(new Rectangle(0, 0, 32, 32), Color.FromArgb(40, 70, 140), Color.FromArgb(20, 150, 160), 45f);
            g.FillPath(bg, path);
            using var tile = new SolidBrush(Color.FromArgb(230, 255, 255, 255));
            for (int r = 0; r < 2; r++)
                for (int c = 0; c < 3; c++)
                    g.FillRectangle(tile, 6 + c * 7, 10 + r * 8, 5, 5);
        }
        return Icon.FromHandle(bmp.GetHicon());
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
