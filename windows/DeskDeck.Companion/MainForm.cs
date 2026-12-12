using System.Diagnostics;
using System.Reflection;
using System.Text.Json;
using System.Text.Json.Nodes;
using DeskDeck.Core.Actions;
using DeskDeck.Core.Pairing;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;
using Microsoft.Win32;
using QRCoder;

namespace DeskDeck.Companion;

/// <summary>
/// The DeskDeck window. The interface is a local HTML page (embedded in the exe) shown in WebView2,
/// which ships with Windows 11 and current Windows 10. The page has no network access (strict CSP,
/// navigation blocked) and talks to this class only through WebView2's message channel.
/// </summary>
internal sealed class MainForm : Form
{
    public const int PageHome = 0, PageShortcuts = 1, PagePair = 2, PagePhones = 3, PageApps = 4, PageSettings = 5, PageFiles = 6;
    private static readonly string[] PageIds = ["home", "shortcuts", "pair", "phones", "apps", "settings", "files"];
    private const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string RunName = "DeskDeck Companion";

    private readonly TrayContext _ctx;
    private readonly WebView2 _web = new() { Dock = DockStyle.Fill, DefaultBackgroundColor = Color.FromArgb(0, 0, 0) };
    private readonly System.Windows.Forms.Timer _push = new() { Interval = 120 };
    private readonly System.Windows.Forms.Timer _expiry = new() { Interval = 1000 };
    private bool _ready;
    private string _page = "home";
    private string? _qrFor, _qrData;

    public MainForm(TrayContext ctx)
    {
        _ctx = ctx;
        Text = "DeskDeck Companion";
        AutoScaleMode = AutoScaleMode.Dpi;
        ClientSize = new Size(1180, 760);
        MinimumSize = new Size(900, 600);
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = Color.FromArgb(0, 0, 0);
        Icon = ctx.AppIcon;
        Controls.Add(_web);

        _push.Tick += (_, _) => { _push.Stop(); PushState(); };
        // Codes expire without an event; notice it so the page goes back to "Start pairing".
        _expiry.Tick += (_, _) => { if (_ctx.Pairing.DisplayCode != _qrFor && !(_qrFor == null && _ctx.Pairing.DisplayCode == null)) { if (_ctx.Pairing.DisplayCode == null) _qrFor = null; Schedule(); } };
        _expiry.Start();
        _ctx.Log.Changed += OnChanged;
        _ctx.Store.Changed += OnChanged;
        _ctx.Pairing.Changed += OnChanged;
        if (_ctx.Server != null) _ctx.Server.ConnectionsChanged += OnChanged;
        HandleCreated += (_, _) => DarkTitleBar();
        Load += async (_, _) => await InitWebAsync();
    }

    private async Task InitWebAsync()
    {
        try
        {
            var dataDir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "DeskDeck", "WebView2");
            var env = await CoreWebView2Environment.CreateAsync(null, dataDir);
            await _web.EnsureCoreWebView2Async(env);
            var core = _web.CoreWebView2;
            core.Settings.AreDevToolsEnabled = false;
            core.Settings.AreDefaultContextMenusEnabled = false;
            core.Settings.IsStatusBarEnabled = false;
            core.Settings.IsZoomControlEnabled = false;
            core.Settings.AreBrowserAcceleratorKeysEnabled = false;
            core.Settings.IsGeneralAutofillEnabled = false;
            core.Settings.IsPasswordAutosaveEnabled = false;
            // Only our own page: no links, no downloads, no new windows.
            core.NavigationStarting += (_, e) => { if (!e.Uri.StartsWith("data:", StringComparison.Ordinal) && e.Uri != "about:blank") e.Cancel = true; };
            core.NewWindowRequested += (_, e) => e.Handled = true;
            core.DownloadStarting += (_, e) => e.Cancel = true;
            core.WebMessageReceived += (_, e) => OnWebMessage(e.WebMessageAsJson, DroppedPaths(e));
            core.NavigateToString(LoadPage());
        }
        catch (Exception e)
        {
            // WebView2 runtime missing (rare: very old Windows 10). Explain how to get it.
            Controls.Remove(_web);
            var msg = new LinkLabel
            {
                Dock = DockStyle.Fill, TextAlign = ContentAlignment.MiddleCenter, ForeColor = Color.Gainsboro, LinkColor = Color.FromArgb(250, 204, 21),
                Font = new Font("Segoe UI", 11f),
                Text = "DeskDeck needs the Microsoft Edge WebView2 Runtime to show its window.\nIt's free from Microsoft: search for \"WebView2 Runtime\" and install the Evergreen version.\n\nDeskDeck keeps running in the tray; your phone can still connect.\n\n(" + e.Message + ")",
            };
            Controls.Add(msg);
        }
    }

    private static string LoadPage()
    {
        using var s = Assembly.GetExecutingAssembly().GetManifestResourceStream("DeskDeck.Companion.web.index.html")
            ?? throw new InvalidOperationException("UI resource missing");
        using var r = new StreamReader(s);
        return r.ReadToEnd();
    }

    // ---------- messages from the page ----------

    /// <summary>Full paths of files dragged onto the window (WebView2 hands them over with the message).</summary>
    private static List<string> DroppedPaths(CoreWebView2WebMessageReceivedEventArgs e)
    {
        var paths = new List<string>();
        try
        {
            var objs = e.AdditionalObjects;
            if (objs == null) return paths;
            foreach (var o in objs) if (o is CoreWebView2File f && !string.IsNullOrEmpty(f.Path)) paths.Add(f.Path);
        }
        catch (Exception) { }
        return paths;
    }

    private void OnWebMessage(string json, List<string> dropped)
    {
        JsonObject m;
        try { m = JsonNode.Parse(json) as JsonObject ?? []; } catch (JsonException) { return; }
        string S(string k) => (m[k] as JsonValue)?.TryGetValue<string>(out var v) == true ? v : "";
        bool B(string k) => (m[k] as JsonValue)?.TryGetValue<bool>(out var v) == true && v;
        double D(string k) => m[k] is JsonValue jv && jv.TryGetValue<double>(out var d) ? d : double.NaN;
        switch (S("cmd"))
        {
            case "ready": _ready = true; PushState(); break;
            case "page": _page = S("page"); break;
            case "exit": _ctx.Exit(); break;
            case "startPairing": _ctx.Pairing.Start(); break;
            case "cancelPairing": _ctx.Pairing.Cancel(); break;
            case "revoke":
                if (_ctx.Store.RemoveDevice(S("id"))) _ctx.Log.Add("Revoked a phone");
                break;
            case "addApp": AddApp(); break;
            case "removeApp": _ctx.Store.RemoveApp(S("id")); break;
            case "setFlag":
                var name = S("name"); var on = B("value");
                if (name is "closeToTray" or "usb" or "bluetooth" or "clipboard") _ctx.Store.SetFlag(name, on);
                if (name == "clipboard") _ctx.Log.Add($"Clipboard sync turned {(on ? "on" : "off")} on this PC");
                if (name == "usb") _ctx.Usb?.SetEnabled(on);
                if (name == "bluetooth") _ctx.Bluetooth?.SetEnabled(on);
                Schedule();
                break;
            case "setStartup": SetStartup(B("value")); Schedule(); break;
            case "saveTile": SaveTile(m); break;
            case "moveTile": MoveTile(m); break;
            case "dropFiles": OfferFiles(S("deviceId"), dropped); break;
            case "chooseFiles":
                using (var dlg = new OpenFileDialog { Multiselect = true, Title = "Choose files to send to your phone" })
                    if (dlg.ShowDialog(this) == DialogResult.OK) OfferFiles(S("deviceId"), dlg.FileNames.ToList());
                break;
            case "openIncoming": TrayContext.OpenFolder(_ctx.IncomingDir); break;
            case "xfer":
                var op = S("op");
                if (op is "pause" or "resume" or "cancel" && _ctx.Server?.ControlTransfer(S("id"), op) != true) Schedule();
                break;
            case "showFile":
                var path = S("path");
                // Only reveal files DeskDeck itself saved.
                if (path.StartsWith(_ctx.IncomingDir + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase)) TrayContext.OpenFolder(_ctx.IncomingDir, path);
                break;
            case "media":
                if (ActionParser.MediaNames.TryGetValue(S("key"), out var key)) RunAction(new MediaAction(key));
                break;
            case "volume":
                var lv = D("level");
                if (lv is >= 0 and <= 1) RunAction(new VolumeSetAction((float)lv));
                break;
            case "brightness":
                var bl = D("level");
                if (bl is >= 0 and <= 100) RunAction(new BrightnessSetAction((int)bl));
                break;
        }
    }

    private void OfferFiles(string deviceId, List<string> paths)
    {
        if (_ctx.Server == null || paths.Count == 0) return;
        var conns = _ctx.Server.Connections;
        if (string.IsNullOrEmpty(deviceId)) deviceId = conns.FirstOrDefault()?.DeviceId ?? "";
        var dirs = paths.Count(Directory.Exists);
        var id = _ctx.Server.OfferFiles(deviceId, paths, out var error);
        if (id == null) _ctx.Log.Add("Files not sent: " + error);
        else if (dirs > 0) _ctx.Log.Add($"Skipped {dirs} folder(s): send the files inside them instead");
        Schedule();
    }

    private void RunAction(DeckAction a) => Task.Run(() =>
    {
        var r = new WindowsExecutor(_ctx.Store, _ctx.Media, _ctx.Status).Execute(a);
        if (r.Status is "failed" or "blocked") _ctx.Log.Add(r.Detail);
    });

    private void SaveTile(JsonObject m)
    {
        var deviceId = (m["deviceId"] as JsonValue)?.GetValue<string>() ?? "";
        int page = m["page"] is JsonValue p && p.TryGetValue<int>(out var pi) ? pi : -1;
        int index = m["index"] is JsonValue i && i.TryGetValue<int>(out var ii) ? ii : -1;
        if (m["tile"] is not JsonObject tile || page < 0 || index < 0 || _ctx.Server == null) return;
        // Check here too, so the user gets the reason before anything is sent. The phone checks again.
        var action = tile["action"] as JsonObject;
        var type = (action?["type"] as JsonValue)?.GetValue<string>();
        string? error = null;
        if (type == "pc_hotkey")
        {
            if (!KeyCombo.TryParse((action!["combo"] as JsonValue)?.GetValue<string>(), out var combo, out var e1)) error = e1;
            else action["combo"] = combo!.ToString();
        }
        if (type == "pc_url")
        {
            if (!UrlRules.TryNormalize((action!["url"] as JsonValue)?.GetValue<string>(), out var uri, out var e2)) error = e2;
            else action["url"] = uri!.AbsoluteUri;
        }
        if (error != null) { ShowEditResult(false, error); return; }
        _ = _ctx.Server.SendTileEditAsync(deviceId, page, index, tile);
    }

    /// <summary>Asks the phone to swap two of its tiles (dragged in this window). The phone checks and answers.</summary>
    private async void MoveTile(JsonObject m)
    {
        var deviceId = (m["deviceId"] as JsonValue)?.GetValue<string>() ?? "";
        if (m["from"] is not JsonObject from || m["to"] is not JsonObject to || _ctx.Server == null) return;
        static int Num(JsonObject o, string k) => o[k] is JsonValue v && v.TryGetValue<int>(out var x) ? x : -1;
        static string? Id(JsonObject o) => o["id"] is JsonValue v && v.TryGetValue<string>(out var s) ? s : null;
        int fp = Num(from, "page"), fi = Num(from, "index"), tp = Num(to, "page"), ti = Num(to, "index");
        if (fp < 0 || fi < 0 || tp < 0 || ti < 0) return;
        bool sent;
        try { sent = await _ctx.Server.SendTileMoveAsync(deviceId, fp, fi, Id(from), tp, ti, Id(to)); }
        catch { sent = false; }
        if (!sent) ShowEditResult(false, "That phone isn't connected right now.", "move");
    }

    public void AddApp()
    {
        using var dlg = new OpenFileDialog { Filter = "Programs and shortcuts (*.exe;*.lnk)|*.exe;*.lnk", Title = "Choose an app your phone may launch", DereferenceLinks = false };
        if (dlg.ShowDialog(this) != DialogResult.OK) return;
        string name;
        try { var vi = FileVersionInfo.GetVersionInfo(dlg.FileName); name = !string.IsNullOrWhiteSpace(vi.FileDescription) ? vi.FileDescription! : Path.GetFileNameWithoutExtension(dlg.FileName); }
        catch { name = Path.GetFileNameWithoutExtension(dlg.FileName); }
        if (name.Length > 40) name = name[..40];
        _ctx.Store.AddApp(name, dlg.FileName);
        _ctx.Log.Add($"Allowed app: {name}");
    }

    // ---------- state to the page ----------

    private void OnChanged() => _ctx.Post(Schedule);

    /// <summary>Coalesces bursts of changes into one update of the page.</summary>
    private void Schedule() { if (!IsDisposed) { _push.Stop(); _push.Start(); } }

    public void RefreshAll() => Schedule();
    public void RefreshShortcuts() => Schedule();

    public void ShowEditResult(bool ok, string? error, string? op = null)
    {
        if (!_ready || IsDisposed) return;
        _web.CoreWebView2?.PostWebMessageAsJson(new JsonObject { ["type"] = "editResult", ["ok"] = ok, ["error"] = error, ["op"] = op }.ToJsonString());
    }

    public void SelectTab(int i)
    {
        _page = PageIds[Math.Clamp(i, 0, PageIds.Length - 1)];
        if (_ready) _web.CoreWebView2?.PostWebMessageAsJson(new JsonObject { ["type"] = "page", ["page"] = _page }.ToJsonString());
    }

    private void PushState()
    {
        if (!_ready || IsDisposed || _web.CoreWebView2 == null) return;
        _web.CoreWebView2.PostWebMessageAsJson(new JsonObject { ["type"] = "state", ["state"] = BuildState(), ["page"] = _page }.ToJsonString());
    }

    private JsonObject BuildState()
    {
        var conns = _ctx.Server?.Connections ?? [];
        var ips = TrayContext.LocalAddresses();
        string Via(string t) => conns.Any(c => TrayContext.TransportOf(c.Remote) == t) ? "Connected now · " : "";
        JsonObject T(string text, string level) => new() { ["text"] = text, ["level"] = level };

        var wifi = _ctx.ServerError != null ? T(_ctx.ServerError, "bad")
            : T(Via("Wi-Fi") + (ips.Count > 0 ? "listening on " + string.Join(", ", ips) : "no network"), conns.Any(c => TrayContext.TransportOf(c.Remote) == "Wi-Fi") ? "ok" : ips.Count > 0 ? "warn" : "bad");
        var usbOn = _ctx.Usb?.Enabled == true;
        var usb = T(Via("USB cable") + (usbOn ? _ctx.Usb!.Status : "Off (turn on in Settings)"), conns.Any(c => TrayContext.TransportOf(c.Remote) == "USB cable") ? "ok" : usbOn ? "warn" : "");
        var btOn = _ctx.Bluetooth?.Enabled == true;
        var bt = T(Via("Bluetooth") + (btOn ? _ctx.Bluetooth!.Status : "Off (turn on in Settings)"), conns.Any(c => TrayContext.TransportOf(c.Remote) == "Bluetooth") ? "ok" : btOn ? "warn" : "");

        var layouts = new JsonObject();
        foreach (var c in conns) if (_ctx.Server!.GetLayout(c.DeviceId) is { } l) layouts[c.DeviceId] = l;

        JsonObject? pairing = null;
        var code = _ctx.Pairing.DisplayCode;
        if (code != null && _ctx.Pairing.ExpiresAt is { } exp)
        {
            if (_qrFor != code)
            {
                var payload = $"deskdeck://pair?v=1&h={Uri.EscapeDataString(string.Join(",", ips))}&p={_ctx.Store.Port}&c={PairingManager.Normalize(code)}&n={Uri.EscapeDataString(_ctx.Store.PcName)}";
                using var gen = new QRCodeGenerator();
                using var data = gen.CreateQrCode(payload, QRCodeGenerator.ECCLevel.M);
                _qrData = "data:image/png;base64," + Convert.ToBase64String(new PngByteQRCode(data).GetGraphic(8, drawQuietZones: false));
                _qrFor = code;
            }
            pairing = new JsonObject
            {
                ["code"] = code, ["expiresAt"] = exp.ToUnixTimeMilliseconds(), ["lifetime"] = _ctx.Pairing.Lifetime.TotalSeconds, ["qr"] = _qrData,
            };
        }

        var live = _ctx.Status?.Snapshot() ?? [];
        if (_ctx.Status?.Artwork() is { } art) live["art"] = "data:image/jpeg;base64," + Convert.ToBase64String(art.Jpeg);

        var lp = _ctx.LastPaired;
        string level = _ctx.ServerError != null ? "bad" : conns.Count > 0 ? "ok" : "warn";
        return new JsonObject
        {
            ["version"] = Application.ProductVersion.Split('+')[0],
            ["status"] = T(_ctx.StatusText(), level),
            ["serverError"] = _ctx.ServerError,
            ["pc"] = new JsonObject { ["name"] = _ctx.Store.PcName, ["addresses"] = new JsonArray(ips.Select(i => (JsonNode)i).ToArray()), ["port"] = _ctx.Store.Port },
            ["connections"] = new JsonArray(conns.Select(c => (JsonNode)new JsonObject
            {
                ["deviceId"] = c.DeviceId, ["name"] = c.DeviceName, ["transport"] = TrayContext.TransportOf(c.Remote), ["remote"] = c.Remote,
                ["clip"] = _ctx.Server?.ClipboardOn(c.DeviceId) ?? false, ["link"] = NetLink.Describe(c.Remote),
            }).ToArray()),
            ["devices"] = new JsonArray(_ctx.Store.Devices.Select(d =>
            {
                var c = conns.FirstOrDefault(x => x.DeviceId == d.Id);
                return (JsonNode)new JsonObject
                {
                    ["id"] = d.Id, ["name"] = d.Name, ["pairedAt"] = d.PairedAt.ToLocalTime().ToString("g"),
                    ["connected"] = c != null, ["transport"] = c != null ? TrayContext.TransportOf(c.Remote) : null,
                };
            }).ToArray()),
            ["apps"] = new JsonArray(_ctx.Store.Apps.Select(a => (JsonNode)new JsonObject { ["id"] = a.Id, ["name"] = a.Name, ["path"] = a.Path }).ToArray()),
            ["pairing"] = pairing,
            ["lastPaired"] = lp != null && DateTimeOffset.Now - lp.Value.at < TimeSpan.FromMinutes(5) ? lp.Value.name : null,
            ["settings"] = new JsonObject
            {
                ["closeToTray"] = _ctx.Store.GetFlag("closeToTray", true), ["startup"] = IsStartupEnabled(),
                ["usb"] = _ctx.Store.GetFlag("usb", false), ["bluetooth"] = _ctx.Store.GetFlag("bluetooth", false),
                ["clipboard"] = _ctx.Store.GetFlag("clipboard", true),
            },
            ["transports"] = new JsonObject { ["wifi"] = wifi, ["usb"] = usb, ["bluetooth"] = bt },
            ["layouts"] = layouts,
            ["live"] = live,
            ["transfers"] = new JsonArray(_ctx.Transfers.Snapshot().Select(t => (JsonNode)new JsonObject
            {
                ["id"] = t.Id, ["device"] = t.DeviceName, ["incoming"] = t.Incoming, ["name"] = t.Name, ["index"] = t.Index, ["count"] = t.Count,
                ["bytes"] = t.Bytes, ["total"] = t.Total, ["bps"] = t.BytesPerSecond, ["state"] = t.State, ["detail"] = t.Detail, ["path"] = t.SavedPath,
                ["lanes"] = t.Lanes, ["active"] = t.Active,
            }).ToArray()),
            ["incomingDir"] = _ctx.IncomingDir,
            ["log"] = new JsonArray(_ctx.Log.Snapshot().TakeLast(60).Select(s => (JsonNode)s).ToArray()),
        };
    }

    // ---------- window behaviour ----------

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        if (e.CloseReason == CloseReason.UserClosing)
        {
            if (!_ctx.Store.GetFlag("closeToTray", true))
            {
                e.Cancel = true;
                BeginInvoke(_ctx.Exit);
                return;
            }
            // Close for real: this ends WebView2's browser processes. TrayContext rebuilds the window when needed.
            base.OnFormClosing(e);
            return;
        }
        base.OnFormClosing(e);
    }

    protected override void OnFormClosed(FormClosedEventArgs e)
    {
        base.OnFormClosed(e);
        if (e.CloseReason == CloseReason.UserClosing) BeginInvoke(() => { Dispose(); _ctx.WindowClosedToTray(); });
    }

    protected override void OnResize(EventArgs e)
    {
        base.OnResize(e);
        UpdateMemoryTarget();
    }

    protected override void OnActivated(EventArgs e)
    {
        base.OnActivated(e);
        UpdateMemoryTarget();
    }

    protected override void OnDeactivate(EventArgs e)
    {
        base.OnDeactivate(e);
        UpdateMemoryTarget();
    }

    /// <summary>
    /// While the window is minimised or another app is in front, ask WebView2 to keep as little in memory as it
    /// can (it drops caches it can rebuild). Back to normal as soon as you click the window.
    /// </summary>
    private void UpdateMemoryTarget()
    {
        try
        {
            if (_web.CoreWebView2 == null) return;
            bool background = WindowState == FormWindowState.Minimized || Form.ActiveForm != this;
            _web.CoreWebView2.MemoryUsageTargetLevel = background ? CoreWebView2MemoryUsageTargetLevel.Low : CoreWebView2MemoryUsageTargetLevel.Normal;
        }
        catch (Exception) { }
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing)
        {
            _ctx.Log.Changed -= OnChanged;
            _ctx.Store.Changed -= OnChanged;
            _ctx.Pairing.Changed -= OnChanged;
            if (_ctx.Server != null) _ctx.Server.ConnectionsChanged -= OnChanged;
            _push.Dispose();
            _expiry.Dispose();
        }
        base.Dispose(disposing);
    }

    private void DarkTitleBar()
    {
        try
        {
            int on = 1;
            DwmSetWindowAttribute(Handle, 20, ref on, sizeof(int)); // immersive dark mode
            int color = 0x00000000; // caption colour matching the page (BGR), Windows 11 only
            DwmSetWindowAttribute(Handle, 35, ref color, sizeof(int));
        }
        catch (Exception) { }
    }

    [System.Runtime.InteropServices.DllImport("dwmapi.dll")]
    private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int value, int size);

    private static bool IsStartupEnabled()
    {
        using var k = Registry.CurrentUser.OpenSubKey(RunKey);
        return k?.GetValue(RunName) != null;
    }

    private static void SetStartup(bool on)
    {
        using var k = Registry.CurrentUser.CreateSubKey(RunKey);
        if (on) k.SetValue(RunName, $"\"{Environment.ProcessPath}\" --minimized");
        else k.DeleteValue(RunName, throwOnMissingValue: false);
    }
}
