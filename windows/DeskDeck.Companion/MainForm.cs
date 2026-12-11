using System.Diagnostics;
using DeskDeck.Core.Pairing;
using Microsoft.Win32;
using QRCoder;

namespace DeskDeck.Companion;

internal sealed class MainForm : Form
{
    private const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string RunName = "DeskDeck Companion";
    private readonly TrayContext _ctx;
    private readonly TabControl _tabs = new() { Dock = DockStyle.Fill };

    // Status
    private readonly Label _status = new() { AutoSize = true, Font = new Font("Segoe UI", 13f, FontStyle.Bold) };
    private readonly Label _pcInfo = new() { AutoSize = true };
    private readonly ListBox _log = new() { Dock = DockStyle.Fill, IntegralHeight = false, Font = new Font("Consolas", 9f) };
    private readonly CheckBox _startup = new() { Text = "Start DeskDeck Companion when I sign in to Windows", AutoSize = true };

    // Pair
    private readonly PictureBox _qr = new() { SizeMode = PictureBoxSizeMode.Zoom, Size = new Size(260, 260) };
    private readonly Label _code = new() { AutoSize = true, Font = new Font("Consolas", 26f, FontStyle.Bold) };
    private readonly Label _pairInfo = new() { AutoSize = true, MaximumSize = new Size(380, 0) };
    private readonly Button _pairBtn = new() { Text = "Start pairing", AutoSize = true };
    private readonly Button _cancelPair = new() { Text = "Cancel", AutoSize = true, Enabled = false };
    private readonly System.Windows.Forms.Timer _timer = new() { Interval = 1000 };

    // Phones
    private readonly ListView _phones = new() { Dock = DockStyle.Fill, View = View.Details, FullRowSelect = true, MultiSelect = false };

    // Apps
    private readonly ListView _apps = new() { Dock = DockStyle.Fill, View = View.Details, FullRowSelect = true, MultiSelect = false };

    public MainForm(TrayContext ctx)
    {
        _ctx = ctx;
        Text = "DeskDeck Companion";
        Size = new Size(720, 540);
        MinimumSize = new Size(600, 460);
        StartPosition = FormStartPosition.CenterScreen;
        Font = new Font("Segoe UI", 10f);
        Controls.Add(_tabs);
        _tabs.TabPages.Add(BuildStatusTab());
        _tabs.TabPages.Add(BuildPairTab());
        _tabs.TabPages.Add(BuildPhonesTab());
        _tabs.TabPages.Add(BuildAppsTab());

        _ctx.Log.Changed += OnLogChanged;
        _ctx.Store.Changed += OnStoreChanged;
        _ctx.Pairing.Changed += OnStoreChanged;
        _timer.Tick += (_, _) => RefreshPairing();
        _timer.Start();
        RefreshAll();
    }

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        // Closing the window keeps the companion running in the tray.
        if (e.CloseReason == CloseReason.UserClosing) { e.Cancel = true; Hide(); return; }
        base.OnFormClosing(e);
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing)
        {
            _ctx.Log.Changed -= OnLogChanged;
            _ctx.Store.Changed -= OnStoreChanged;
            _ctx.Pairing.Changed -= OnStoreChanged;
            _timer.Dispose();
        }
        base.Dispose(disposing);
    }

    private void OnLogChanged() => _ctx.Post(RefreshLog);
    private void OnStoreChanged() => _ctx.Post(RefreshAll);

    public void SelectTab(int i) => _tabs.SelectedIndex = Math.Clamp(i, 0, _tabs.TabCount - 1);

    private static FlowLayoutPanel Column() => new() { Dock = DockStyle.Top, AutoSize = true, FlowDirection = FlowDirection.TopDown, WrapContents = false, Padding = new Padding(12) };

    private TabPage BuildStatusTab()
    {
        var page = new TabPage("Status");
        var col = Column();
        col.Controls.Add(_status);
        col.Controls.Add(_pcInfo);
        _startup.Checked = IsStartupEnabled();
        _startup.CheckedChanged += (_, _) => SetStartup(_startup.Checked);
        col.Controls.Add(_startup);
        col.Controls.Add(new Label { Text = "Activity", AutoSize = true, Padding = new Padding(0, 8, 0, 0) });
        var logPanel = new Panel { Dock = DockStyle.Fill, Padding = new Padding(12, 0, 12, 12) };
        logPanel.Controls.Add(_log);
        page.Controls.Add(logPanel);
        page.Controls.Add(col);
        return page;
    }

    private TabPage BuildPairTab()
    {
        var page = new TabPage("Pair a phone");
        var row = new FlowLayoutPanel { Dock = DockStyle.Fill, Padding = new Padding(12), WrapContents = false };
        var left = new FlowLayoutPanel { AutoSize = true, FlowDirection = FlowDirection.TopDown, WrapContents = false };
        left.Controls.Add(_qr);
        var right = new FlowLayoutPanel { AutoSize = true, FlowDirection = FlowDirection.TopDown, WrapContents = false, Padding = new Padding(12, 0, 0, 0) };
        right.Controls.Add(new Label { Text = "Pairing code", AutoSize = true });
        right.Controls.Add(_code);
        right.Controls.Add(_pairInfo);
        var buttons = new FlowLayoutPanel { AutoSize = true };
        buttons.Controls.Add(_pairBtn);
        buttons.Controls.Add(_cancelPair);
        right.Controls.Add(buttons);
        _pairBtn.Click += (_, _) => { _ctx.Pairing.Start(); RefreshPairing(); };
        _cancelPair.Click += (_, _) => { _ctx.Pairing.Cancel(); RefreshPairing(); };
        row.Controls.Add(left);
        row.Controls.Add(right);
        page.Controls.Add(row);
        return page;
    }

    private TabPage BuildPhonesTab()
    {
        var page = new TabPage("Paired phones");
        _phones.Columns.Add("Phone", 220);
        _phones.Columns.Add("Paired", 170);
        _phones.Columns.Add("Status", 160);
        var revoke = new Button { Text = "Revoke selected phone", AutoSize = true };
        revoke.Click += (_, _) =>
        {
            if (_phones.SelectedItems.Count == 0) return;
            var id = (string)_phones.SelectedItems[0].Tag!;
            var name = _phones.SelectedItems[0].Text;
            if (MessageBox.Show(this, $"Revoke {name}? It will be disconnected and must pair again to control this PC.", "Revoke phone", MessageBoxButtons.YesNo, MessageBoxIcon.Warning) != DialogResult.Yes) return;
            _ctx.Store.RemoveDevice(id);
            _ctx.Log.Add($"Revoked {name}");
        };
        var bar = new FlowLayoutPanel { Dock = DockStyle.Bottom, AutoSize = true, Padding = new Padding(8) };
        bar.Controls.Add(revoke);
        page.Controls.Add(_phones);
        page.Controls.Add(bar);
        return page;
    }

    private TabPage BuildAppsTab()
    {
        var page = new TabPage("Apps");
        _apps.Columns.Add("Name", 200);
        _apps.Columns.Add("Path", 420);
        var add = new Button { Text = "Add app…", AutoSize = true };
        var remove = new Button { Text = "Remove", AutoSize = true };
        add.Click += (_, _) =>
        {
            using var dlg = new OpenFileDialog { Filter = "Programs and shortcuts (*.exe;*.lnk)|*.exe;*.lnk", Title = "Choose an app your phone may launch", DereferenceLinks = false };
            if (dlg.ShowDialog(this) != DialogResult.OK) return;
            string name;
            try { var vi = FileVersionInfo.GetVersionInfo(dlg.FileName); name = !string.IsNullOrWhiteSpace(vi.FileDescription) ? vi.FileDescription! : Path.GetFileNameWithoutExtension(dlg.FileName); }
            catch { name = Path.GetFileNameWithoutExtension(dlg.FileName); }
            if (name.Length > 40) name = name[..40];
            _ctx.Store.AddApp(name, dlg.FileName);
            _ctx.Log.Add($"Allowed app: {name}");
        };
        remove.Click += (_, _) =>
        {
            if (_apps.SelectedItems.Count == 0) return;
            _ctx.Store.RemoveApp((string)_apps.SelectedItems[0].Tag!);
        };
        var info = new Label
        {
            Text = "Your phone can only launch apps in this list. It can't run commands or open anything else on this PC.",
            AutoSize = true, MaximumSize = new Size(640, 0), Dock = DockStyle.Top, Padding = new Padding(8),
        };
        var bar = new FlowLayoutPanel { Dock = DockStyle.Bottom, AutoSize = true, Padding = new Padding(8) };
        bar.Controls.Add(add);
        bar.Controls.Add(remove);
        page.Controls.Add(_apps);
        page.Controls.Add(info);
        page.Controls.Add(bar);
        return page;
    }

    public void RefreshAll()
    {
        if (IsDisposed) return;
        _status.Text = _ctx.StatusText();
        _status.ForeColor = _ctx.ServerError != null ? Color.Firebrick : (_ctx.Server?.Connections.Count > 0 ? Color.SeaGreen : SystemColors.ControlText);
        var ips = TrayContext.LocalAddresses();
        _pcInfo.Text = $"This PC: {_ctx.Store.PcName}\nAddress: {(ips.Count == 0 ? "no network found" : string.Join(", ", ips))}   Port: {_ctx.Store.Port}";

        var conns = _ctx.Server?.Connections ?? [];
        _phones.BeginUpdate();
        _phones.Items.Clear();
        foreach (var d in _ctx.Store.Devices)
        {
            var c = conns.FirstOrDefault(x => x.DeviceId == d.Id);
            var item = new ListViewItem([d.Name, d.PairedAt.ToLocalTime().ToString("g"), c != null ? $"Connected ({c.Remote})" : "Not connected"]) { Tag = d.Id };
            _phones.Items.Add(item);
        }
        _phones.EndUpdate();

        _apps.BeginUpdate();
        _apps.Items.Clear();
        foreach (var a in _ctx.Store.Apps) _apps.Items.Add(new ListViewItem([a.Name, a.Path]) { Tag = a.Id });
        _apps.EndUpdate();

        RefreshPairing();
        RefreshLog();
    }

    private string? _qrForCode;

    private void RefreshPairing()
    {
        var code = _ctx.Pairing.DisplayCode;
        var exp = _ctx.Pairing.ExpiresAt;
        _pairBtn.Enabled = _ctx.Server != null;
        _cancelPair.Enabled = code != null;
        if (code == null || exp == null)
        {
            _code.Text = "—";
            _qr.Image?.Dispose();
            _qr.Image = null;
            _qrForCode = null;
            _pairInfo.Text = _ctx.Server == null
                ? (_ctx.ServerError ?? "The companion isn't listening.")
                : "Click Start pairing, then on the phone open the PC panel and scan the QR code, or type the code and this PC's address.\n\nThe code works once and expires after 3 minutes.";
            return;
        }
        var ips = TrayContext.LocalAddresses();
        if (_qrForCode != code)
        {
            var payload = $"deskdeck://pair?v=1&h={Uri.EscapeDataString(string.Join(",", ips))}&p={_ctx.Store.Port}&c={PairingManager.Normalize(code)}&n={Uri.EscapeDataString(_ctx.Store.PcName)}";
            using var gen = new QRCodeGenerator();
            using var data = gen.CreateQrCode(payload, QRCodeGenerator.ECCLevel.M);
            var png = new PngByteQRCode(data).GetGraphic(10);
            _qr.Image?.Dispose();
            _qr.Image = Image.FromStream(new MemoryStream(png));
            _qrForCode = code;
        }
        var left = exp.Value - DateTimeOffset.UtcNow;
        if (left < TimeSpan.Zero) left = TimeSpan.Zero;
        _code.Text = code;
        _pairInfo.Text = $"Address: {(ips.Count == 0 ? "no network found" : string.Join(" or ", ips))}\nPort: {_ctx.Store.Port}\nExpires in {left:m\\:ss}\n\nIf Windows asks about network access, allow it on Private networks only.";
    }

    private void RefreshLog()
    {
        if (IsDisposed) return;
        var lines = _ctx.Log.Snapshot();
        _log.BeginUpdate();
        _log.Items.Clear();
        for (int i = lines.Length - 1; i >= 0; i--) _log.Items.Add(lines[i]);
        _log.EndUpdate();
    }

    private static bool IsStartupEnabled()
    {
        using var k = Registry.CurrentUser.OpenSubKey(RunKey);
        return k?.GetValue(RunName) != null;
    }

    private void SetStartup(bool on)
    {
        using var k = Registry.CurrentUser.CreateSubKey(RunKey);
        if (on) k.SetValue(RunName, $"\"{Environment.ProcessPath}\" --minimized");
        else k.DeleteValue(RunName, throwOnMissingValue: false);
    }
}
