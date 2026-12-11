using System.Diagnostics;
using System.Drawing.Drawing2D;
using DeskDeck.Core.Pairing;
using Microsoft.Win32;
using QRCoder;

namespace DeskDeck.Companion;

/// <summary>Companion window: dark sidebar navigation with Status, Pair, Phones and Apps pages.</summary>
internal sealed class MainForm : Form
{
    private const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string RunName = "DeskDeck Companion";
    private readonly TrayContext _ctx;
    private readonly Panel _content = new() { Dock = DockStyle.Fill, BackColor = Theme.Bg, Padding = new Padding(28, 22, 28, 22) };
    private readonly Label _pageTitle = new() { AutoSize = true, Font = Theme.Ui(20f, FontStyle.Bold), ForeColor = Theme.Text, BackColor = Theme.Bg };
    private readonly Label _pageSub = new() { AutoSize = true, Font = Theme.Ui(10.5f), ForeColor = Theme.TextDim, BackColor = Theme.Bg };
    private readonly List<NavItem> _nav = [];
    private readonly List<Control> _pages = [];
    private readonly System.Windows.Forms.Timer _timer = new() { Interval = 250 };
    private readonly System.Windows.Forms.Timer _fx = new() { Interval = 15 };
    private int _current = -1;
    private float _slide;

    // Status
    private readonly PulseDot _dot = new();
    private readonly Label _status = Lbl(16f, FontStyle.Bold);
    private readonly Label _pcInfo = Lbl(10.5f, dim: true);
    private readonly CheckBox _startup = new() { Text = "Start DeskDeck Companion when I sign in to Windows", AutoSize = true, ForeColor = Theme.Text, BackColor = Theme.Card, Font = Theme.Ui(10.5f) };
    private readonly ListBox _log = new() { Dock = DockStyle.Fill, IntegralHeight = false, BorderStyle = BorderStyle.None, BackColor = Theme.Card, ForeColor = Theme.TextDim, Font = new Font("Cascadia Mono", 9.5f), DrawMode = DrawMode.OwnerDrawFixed, ItemHeight = 22 };

    // Pair
    private readonly PictureBox _qr = new() { SizeMode = PictureBoxSizeMode.Zoom, Size = new Size(240, 240), BackColor = Color.White };
    private readonly Label _code = new() { AutoSize = true, Font = new Font("Cascadia Mono", 26f, FontStyle.Bold), ForeColor = Theme.Text, BackColor = Theme.Card };
    private readonly Label _pairInfo = Lbl(10.5f, dim: true, max: 360);
    private readonly Label _paired = Lbl(12f, FontStyle.Bold);
    private readonly CountdownRing _ring = new();
    private readonly GlowButton _pairBtn = new() { Text = "Start pairing" };
    private readonly GlowButton _cancelPair = new() { Text = "Cancel", Secondary = true, Width = 110 };

    // Phones / Apps
    private readonly ListView _phones = DarkList();
    private readonly ListView _apps = DarkList();

    public MainForm(TrayContext ctx)
    {
        _ctx = ctx;
        Text = "DeskDeck Companion";
        Size = new Size(980, 640);
        MinimumSize = new Size(840, 560);
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = Theme.Bg;
        Font = Theme.Ui(10f);
        Opacity = 0;
        DoubleBuffered = true;

        var header = new Panel { Dock = DockStyle.Top, Height = 78, BackColor = Theme.Bg };
        header.Controls.Add(_pageSub);
        header.Controls.Add(_pageTitle);
        _pageTitle.Location = new Point(28, 14);
        _pageSub.Location = new Point(30, 50);

        _pages.Add(BuildStatusPage());
        _pages.Add(BuildPairPage());
        _pages.Add(BuildPhonesPage());
        _pages.Add(BuildAppsPage());
        foreach (var p in _pages) { p.Visible = false; _content.Controls.Add(p); }

        Controls.Add(_content);
        Controls.Add(header);
        Controls.Add(BuildSidebar());

        _ctx.Log.Changed += OnLogChanged;
        _ctx.Store.Changed += OnStoreChanged;
        _ctx.Pairing.Changed += OnStoreChanged;
        _timer.Tick += (_, _) => RefreshPairing();
        _timer.Start();
        _fx.Tick += (_, _) => Animate();
        Shown += (_, _) => { Theme.DarkTitleBar(this); _fx.Start(); };
        SelectTab(0);
        RefreshAll();
    }

    private static Label Lbl(float size, FontStyle style = FontStyle.Regular, bool dim = false, int max = 0) => new()
    {
        AutoSize = true, Font = Theme.Ui(size, style), ForeColor = dim ? Theme.TextDim : Theme.Text, BackColor = Theme.Card,
        MaximumSize = max > 0 ? new Size(max, 0) : Size.Empty,
    };

    private static ListView DarkList()
    {
        var lv = new ListView
        {
            Dock = DockStyle.Fill, View = View.Details, FullRowSelect = true, MultiSelect = false, BorderStyle = BorderStyle.None,
            BackColor = Theme.Card, ForeColor = Theme.Text, Font = Theme.Ui(10.5f), OwnerDraw = true, HeaderStyle = ColumnHeaderStyle.Nonclickable,
        };
        lv.DrawColumnHeader += (_, e) =>
        {
            using var b = new SolidBrush(Theme.Sidebar);
            e.Graphics.FillRectangle(b, e.Bounds);
            TextRenderer.DrawText(e.Graphics, e.Header?.Text, Theme.Ui(9.5f, FontStyle.Bold), Rectangle.Inflate(e.Bounds, -8, 0), Theme.TextDim, TextFormatFlags.VerticalCenter | TextFormatFlags.Left);
        };
        lv.DrawItem += (_, e) => { };
        lv.DrawSubItem += (_, e) =>
        {
            var sel = e.Item!.Selected;
            using var b = new SolidBrush(sel ? Theme.Lerp(Theme.Card, Theme.Accent, 0.25f) : (e.ItemIndex % 2 == 0 ? Theme.Card : Theme.Lerp(Theme.Card, Color.White, 0.03f)));
            e.Graphics.FillRectangle(b, e.Bounds);
            var col = e.ColumnIndex == 2 && e.SubItem!.Text.StartsWith("Connected") ? Theme.Ok : Theme.Text;
            TextRenderer.DrawText(e.Graphics, e.SubItem!.Text, lv.Font, Rectangle.Inflate(e.Bounds, -8, 0), col, TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis);
        };
        return lv;
    }

    private Control BuildSidebar()
    {
        var side = new Panel { Dock = DockStyle.Left, Width = 230, BackColor = Theme.Sidebar };
        var logo = new Panel { Dock = DockStyle.Top, Height = 92, BackColor = Theme.Sidebar };
        logo.Paint += (_, e) =>
        {
            var g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            var r = new RectangleF(22, 26, 40, 40);
            using (var path = Theme.Rounded(r, 11))
            using (var b = new LinearGradientBrush(r, Color.FromArgb(37, 99, 235), Color.FromArgb(13, 148, 136), 45f)) g.FillPath(b, path);
            using (var w = new SolidBrush(Color.FromArgb(235, 255, 255, 255)))
                for (int row = 0; row < 2; row++) for (int c = 0; c < 3; c++) g.FillRectangle(w, 29 + c * 9, 37 + row * 10, 6, 6);
            TextRenderer.DrawText(g, "DeskDeck", Theme.Ui(15f, FontStyle.Bold), new Point(72, 26), Theme.Text);
            TextRenderer.DrawText(g, "Companion", Theme.Ui(9.5f), new Point(74, 52), Theme.TextDim);
        };
        var items = new (string glyph, string text)[] { ("", "Status"), ("", "Pair a phone"), ("", "Paired phones"), ("", "Apps") };
        var list = new FlowLayoutPanel { Dock = DockStyle.Fill, FlowDirection = FlowDirection.TopDown, WrapContents = false, BackColor = Theme.Sidebar, Padding = new Padding(0, 8, 0, 0) };
        for (int i = 0; i < items.Length; i++)
        {
            int idx = i;
            var n = new NavItem { Glyph = items[i].glyph, Text = items[i].text, Width = 228 };
            n.Click += (_, _) => SelectTab(idx);
            _nav.Add(n);
            list.Controls.Add(n);
        }
        var foot = new Label { Dock = DockStyle.Bottom, Height = 40, Text = "  Local Wi-Fi only · no cloud", ForeColor = Theme.TextDim, BackColor = Theme.Sidebar, Font = Theme.Ui(9f), TextAlign = ContentAlignment.MiddleLeft };
        side.Controls.Add(list);
        side.Controls.Add(foot);
        side.Controls.Add(logo);
        return side;
    }

    private static CardPanel Card(DockStyle dock, int height = 0)
    {
        var c = new CardPanel { Dock = dock };
        if (height > 0) c.Height = height;
        return c;
    }

    private static Panel Gap(int h) => new() { Dock = DockStyle.Top, Height = h, BackColor = Theme.Bg };

    private Control BuildStatusPage()
    {
        var page = new Panel { Dock = DockStyle.Fill, BackColor = Theme.Bg };
        var hero = Card(DockStyle.Top, 120);
        _dot.Location = new Point(18, 24);
        _status.Location = new Point(52, 22);
        _pcInfo.Location = new Point(54, 60);
        hero.Controls.AddRange([_dot, _status, _pcInfo]);

        var opts = Card(DockStyle.Top, 64);
        _startup.Location = new Point(18, 20);
        _startup.Checked = IsStartupEnabled();
        _startup.CheckedChanged += (_, _) => SetStartup(_startup.Checked);
        opts.Controls.Add(_startup);

        var logCard = Card(DockStyle.Fill);
        var logTitle = new Label { Text = "Activity", Dock = DockStyle.Top, Height = 28, ForeColor = Theme.TextDim, BackColor = Theme.Card, Font = Theme.Ui(10f, FontStyle.Bold) };
        _log.DrawItem += (_, e) =>
        {
            if (e.Index < 0) return;
            using var b = new SolidBrush(Theme.Card);
            e.Graphics.FillRectangle(b, e.Bounds);
            var text = _log.Items[e.Index]?.ToString() ?? "";
            var col = text.Contains("Rejected") || text.Contains("failed") ? Theme.Bad
                : text.Contains("connected from") || text.Contains("Paired") ? Theme.Ok
                : e.Index == 0 ? Theme.Text : Theme.TextDim;
            TextRenderer.DrawText(e.Graphics, text, _log.Font, e.Bounds, col, TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis);
        };
        logCard.Controls.Add(_log);
        logCard.Controls.Add(logTitle);

        page.Controls.Add(logCard);
        page.Controls.Add(Gap(14));
        page.Controls.Add(opts);
        page.Controls.Add(Gap(14));
        page.Controls.Add(hero);
        return page;
    }

    private Control BuildPairPage()
    {
        var page = new Panel { Dock = DockStyle.Fill, BackColor = Theme.Bg };
        var card = Card(DockStyle.Fill);
        card.Tint = Theme.Accent2;
        var qrFrame = new Panel { Location = new Point(22, 22), Size = new Size(264, 264), BackColor = Color.White, Padding = new Padding(12) };
        qrFrame.Region = new Region(Theme.Rounded(new RectangleF(0, 0, 264, 264), 18));
        _qr.Dock = DockStyle.Fill;
        qrFrame.Controls.Add(_qr);

        var title = Lbl(10f, FontStyle.Bold, dim: true);
        title.Text = "PAIRING CODE";
        title.Location = new Point(316, 26);
        _code.Location = new Point(312, 48);
        _ring.Location = new Point(316, 104);
        _pairInfo.Location = new Point(412, 112);
        _pairBtn.Location = new Point(316, 214);
        _cancelPair.Location = new Point(488, 214);
        _paired.Location = new Point(316, 266);
        _paired.ForeColor = Theme.Ok;
        _pairBtn.Click += (_, _) => { _ctx.Pairing.Start(); RefreshPairing(); };
        _cancelPair.Click += (_, _) => { _ctx.Pairing.Cancel(); RefreshPairing(); };
        card.Controls.AddRange([qrFrame, title, _code, _ring, _pairInfo, _pairBtn, _cancelPair, _paired]);

        var how = Card(DockStyle.Bottom, 92);
        var howText = Lbl(10.5f, dim: true, max: 640);
        howText.Text = "On the phone: tap the status pill at the top of DeskDeck, then Scan QR code, or type this PC's address and the code. " +
                       "The code works once and expires after 3 minutes. If Windows asks about network access, allow Private networks only.";
        howText.Location = new Point(18, 18);
        how.Controls.Add(howText);

        page.Controls.Add(card);
        page.Controls.Add(Gap(14));
        page.Controls.Add(how);
        return page;
    }

    private Control BuildPhonesPage()
    {
        var page = new Panel { Dock = DockStyle.Fill, BackColor = Theme.Bg };
        _phones.Columns.Add("Phone", 240);
        _phones.Columns.Add("Paired", 180);
        _phones.Columns.Add("Status", 220);
        var card = Card(DockStyle.Fill);
        card.Controls.Add(_phones);
        var revoke = new GlowButton { Text = "Revoke selected phone", Fill = Theme.Bad, Width = 210 };
        revoke.Click += (_, _) =>
        {
            if (_phones.SelectedItems.Count == 0) return;
            var id = (string)_phones.SelectedItems[0].Tag!;
            var name = _phones.SelectedItems[0].Text;
            if (MessageBox.Show(this, $"Revoke {name}? It will be disconnected and must pair again to control this PC.", "Revoke phone", MessageBoxButtons.YesNo, MessageBoxIcon.Warning) != DialogResult.Yes) return;
            _ctx.Store.RemoveDevice(id);
            _ctx.Log.Add($"Revoked {name}");
        };
        var bar = new Panel { Dock = DockStyle.Bottom, Height = 60, BackColor = Theme.Bg };
        revoke.Location = new Point(0, 16);
        bar.Controls.Add(revoke);
        page.Controls.Add(card);
        page.Controls.Add(bar);
        return page;
    }

    private Control BuildAppsPage()
    {
        var page = new Panel { Dock = DockStyle.Fill, BackColor = Theme.Bg };
        _apps.Columns.Add("Name", 220);
        _apps.Columns.Add("Path", 440);
        var card = Card(DockStyle.Fill);
        card.Controls.Add(_apps);
        var add = new GlowButton { Text = "Add app…", Width = 140 };
        var remove = new GlowButton { Text = "Remove", Secondary = true, Width = 120 };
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
        remove.Click += (_, _) => { if (_apps.SelectedItems.Count > 0) _ctx.Store.RemoveApp((string)_apps.SelectedItems[0].Tag!); };
        var bar = new Panel { Dock = DockStyle.Bottom, Height = 60, BackColor = Theme.Bg };
        add.Location = new Point(0, 16);
        remove.Location = new Point(152, 16);
        bar.Controls.AddRange([add, remove]);
        page.Controls.Add(card);
        page.Controls.Add(bar);
        return page;
    }

    private static readonly string[] Titles = ["Status", "Pair a phone", "Paired phones", "Apps your phone can start"];
    private static readonly string[] Subs =
    [
        "Connection, this PC's address, and recent activity.",
        "Scan the QR code with DeskDeck on your phone, or type the code.",
        "Phones that can control this PC. Revoke one to lock it out at once.",
        "Only apps in this list can be started from the phone. Websites open in your default browser.",
    ];

    public void SelectTab(int i)
    {
        i = Math.Clamp(i, 0, _pages.Count - 1);
        if (i == _current) return;
        for (int k = 0; k < _pages.Count; k++) { _pages[k].Visible = k == i; _nav[k].Selected = k == i; }
        _current = i;
        _pageTitle.Text = Titles[i];
        _pageSub.Text = Subs[i];
        _slide = 1f;
        _content.Padding = new Padding(28 + 24, 22, 28, 22);
        _fx.Start();
    }

    private void Animate()
    {
        bool busy = false;
        if (Opacity < 1) { Opacity = Math.Min(1, Opacity + 0.08); busy = true; }
        if (_slide > 0.01f)
        {
            _slide *= 0.72f;
            _content.Padding = new Padding(28 + (int)(24 * _slide), 22, 28, 22);
            busy = true;
        }
        else if (_slide != 0) { _slide = 0; _content.Padding = new Padding(28, 22, 28, 22); }
        if (!busy) _fx.Stop();
    }

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        // Closing the window keeps the companion running in the tray.
        if (e.CloseReason == CloseReason.UserClosing) { e.Cancel = true; Hide(); Opacity = 0; return; }
        base.OnFormClosing(e);
    }

    protected override void OnVisibleChanged(EventArgs e)
    {
        base.OnVisibleChanged(e);
        if (Visible) _fx.Start();
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing)
        {
            _ctx.Log.Changed -= OnLogChanged;
            _ctx.Store.Changed -= OnStoreChanged;
            _ctx.Pairing.Changed -= OnStoreChanged;
            _timer.Dispose();
            _fx.Dispose();
        }
        base.Dispose(disposing);
    }

    private void OnLogChanged() => _ctx.Post(RefreshLog);
    private void OnStoreChanged() => _ctx.Post(RefreshAll);

    public void RefreshAll()
    {
        if (IsDisposed) return;
        _status.Text = _ctx.StatusText();
        _dot.DotColor = _ctx.ServerError != null ? Theme.Bad : _ctx.IsConnected ? Theme.Ok : Theme.Warn;
        var ips = TrayContext.LocalAddresses();
        _pcInfo.Text = $"This PC: {_ctx.Store.PcName}   ·   Address: {(ips.Count == 0 ? "no network found" : string.Join(", ", ips))}   ·   Port: {_ctx.Store.Port}";

        var conns = _ctx.Server?.Connections ?? [];
        _phones.BeginUpdate();
        _phones.Items.Clear();
        foreach (var d in _ctx.Store.Devices)
        {
            var c = conns.FirstOrDefault(x => x.DeviceId == d.Id);
            _phones.Items.Add(new ListViewItem([d.Name, d.PairedAt.ToLocalTime().ToString("g"), c != null ? $"Connected ({c.Remote})" : "Not connected"]) { Tag = d.Id });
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
        if (IsDisposed) return;
        var code = _ctx.Pairing.DisplayCode;
        var exp = _ctx.Pairing.ExpiresAt;
        _pairBtn.Enabled = _ctx.Server != null;
        _cancelPair.Visible = code != null;
        _pairBtn.Text = code != null ? "New code" : "Start pairing";
        var lp = _ctx.LastPaired;
        _paired.Text = lp != null && DateTimeOffset.Now - lp.Value.at < TimeSpan.FromMinutes(5) ? $"✓  Paired with {lp.Value.name}" : "";
        if (code == null || exp == null)
        {
            _code.Text = "—————";
            _ring.Fraction = 0; _ring.Label = ""; _ring.Invalidate();
            _qr.Image?.Dispose();
            _qr.Image = null;
            _qrForCode = null;
            _pairInfo.Text = _ctx.Server == null ? (_ctx.ServerError ?? "The companion isn't listening.") : "Click Start pairing to show a QR code and a one-time code.";
            return;
        }
        var ips = TrayContext.LocalAddresses();
        if (_qrForCode != code)
        {
            var payload = $"deskdeck://pair?v=1&h={Uri.EscapeDataString(string.Join(",", ips))}&p={_ctx.Store.Port}&c={PairingManager.Normalize(code)}&n={Uri.EscapeDataString(_ctx.Store.PcName)}";
            using var gen = new QRCodeGenerator();
            using var data = gen.CreateQrCode(payload, QRCodeGenerator.ECCLevel.M);
            var png = new PngByteQRCode(data).GetGraphic(10, Color.FromArgb(11, 16, 34), Color.White, true);
            _qr.Image?.Dispose();
            _qr.Image = Image.FromStream(new MemoryStream(png));
            _qrForCode = code;
        }
        var left = exp.Value - DateTimeOffset.UtcNow;
        if (left < TimeSpan.Zero) left = TimeSpan.Zero;
        _code.Text = code;
        _ring.Fraction = (float)(left.TotalSeconds / _ctx.Pairing.Lifetime.TotalSeconds);
        _ring.Label = left.ToString(@"m\:ss");
        _ring.Invalidate();
        _pairInfo.Text = $"Address: {(ips.Count == 0 ? "no network found" : string.Join("  or  ", ips))}\nPort: {_ctx.Store.Port}";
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

    private static void SetStartup(bool on)
    {
        using var k = Registry.CurrentUser.CreateSubKey(RunKey);
        if (on) k.SetValue(RunName, $"\"{Environment.ProcessPath}\" --minimized");
        else k.DeleteValue(RunName, throwOnMissingValue: false);
    }
}
