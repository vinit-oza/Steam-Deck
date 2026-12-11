using System.Diagnostics;
using System.Drawing.Drawing2D;
using DeskDeck.Core.Pairing;
using Microsoft.Win32;
using QRCoder;

namespace DeskDeck.Companion;

/// <summary>
/// Companion window: dark sidebar with Home, Shortcuts, Pair, Phones, Apps and Settings pages.
/// Layout uses auto-sizing panels (no fixed pixel positions), so it scales with Windows display zoom.
/// </summary>
internal sealed class MainForm : Form
{
    public const int PageHome = 0, PageShortcuts = 1, PagePair = 2, PagePhones = 3, PageApps = 4, PageSettings = 5;
    private const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string RunName = "DeskDeck Companion";

    private readonly TrayContext _ctx;
    private readonly Panel _content = new() { Dock = DockStyle.Fill, BackColor = Theme.Bg, Padding = new Padding(24, 8, 24, 20) };
    private readonly Label _pageTitle = new() { AutoSize = true, Font = Theme.Ui(20f, FontStyle.Bold), ForeColor = Theme.Text, BackColor = Theme.Bg, Margin = new Padding(0) };
    private readonly Label _pageSub = new() { AutoSize = true, Font = Theme.Ui(10.5f), ForeColor = Theme.TextDim, BackColor = Theme.Bg, Margin = new Padding(2, 2, 0, 0) };
    private readonly List<NavItem> _nav = [];
    private readonly List<Control> _pages = [];
    private readonly System.Windows.Forms.Timer _timer = new() { Interval = 500 };
    private int _current = -1;
    private bool _toldAboutTray;

    // Home
    private readonly PulseDot _dot = new() { Margin = new Padding(0, 4, 8, 0) };
    private readonly Label _status = Lbl(15f, FontStyle.Bold);
    private readonly Label _pcInfo = Lbl(10f, dim: true);
    private readonly Label _wifiState = Lbl(10f, dim: true), _usbState = Lbl(10f, dim: true), _btState = Lbl(10f, dim: true);
    private readonly ListBox _log = new() { Dock = DockStyle.Fill, IntegralHeight = false, BorderStyle = BorderStyle.None, BackColor = Theme.Card, ForeColor = Theme.TextDim, Font = new Font("Consolas", 9.5f), DrawMode = DrawMode.OwnerDrawFixed, ItemHeight = 22 };

    // Shortcuts
    private readonly ComboBox _phonePick = DarkCombo(220);
    private readonly FlowLayoutPanel _pageTabs = new() { AutoSize = true, BackColor = Theme.Bg, WrapContents = true, Margin = new Padding(0, 6, 0, 6) };
    private readonly TableLayoutPanel _grid = new() { Dock = DockStyle.Fill, BackColor = Theme.Card };
    private readonly Label _shortcutsHint = Lbl(10.5f, dim: true, max: 700);
    private readonly Label _editResult = Lbl(10.5f, FontStyle.Bold);
    private int _shortcutPage;

    // Pair
    private readonly PictureBox _qr = new() { SizeMode = PictureBoxSizeMode.Zoom, Size = new Size(250, 250), BackColor = Color.White, Margin = new Padding(0) };
    private readonly Label _code = new() { AutoSize = true, Font = new Font("Consolas", 26f, FontStyle.Bold), ForeColor = Theme.Text, BackColor = Color.Transparent };
    private readonly Label _pairInfo = Lbl(10.5f, dim: true, max: 380);
    private readonly Label _paired = Lbl(12f, FontStyle.Bold);
    private readonly CountdownRing _ring = new() { Margin = new Padding(0, 8, 12, 8) };
    private readonly GlowButton _pairBtn = new() { Text = "Start pairing", Margin = new Padding(0, 8, 10, 0) };
    private readonly GlowButton _cancelPair = new() { Text = "Cancel", Secondary = true, Width = 110, Margin = new Padding(0, 8, 0, 0) };

    // Phones / Apps
    private readonly ListView _phones = DarkList();
    private readonly ListView _apps = DarkList();

    // Settings
    private readonly CheckBox _startup = DarkCheck("Start DeskDeck Companion when I sign in to Windows");
    private readonly RadioButton _closeTray = DarkRadio("Closing the window keeps DeskDeck running in the tray (recommended: the phone stays connected)");
    private readonly RadioButton _closeExit = DarkRadio("Closing the window exits DeskDeck completely");
    private readonly CheckBox _usbOn = DarkCheck("Allow connecting with a USB cable (uses adb from Android Platform-Tools)");
    private readonly CheckBox _btOn = DarkCheck("Allow connecting over Bluetooth");

    public MainForm(TrayContext ctx)
    {
        _ctx = ctx;
        AutoScaleDimensions = new SizeF(96F, 96F);
        AutoScaleMode = AutoScaleMode.Dpi;
        Text = "DeskDeck Companion";
        Size = new Size(1040, 700);
        MinimumSize = new Size(880, 600);
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = Theme.Bg;
        ForeColor = Theme.Text;
        Font = Theme.Ui(10f);
        DoubleBuffered = true;
        Icon = ctx.Tray.Icon;

        var header = new FlowLayoutPanel { Dock = DockStyle.Top, AutoSize = true, FlowDirection = FlowDirection.TopDown, BackColor = Theme.Bg, Padding = new Padding(24, 18, 24, 10), WrapContents = false };
        header.Controls.Add(_pageTitle);
        header.Controls.Add(_pageSub);

        _pages.Add(BuildHomePage());
        _pages.Add(BuildShortcutsPage());
        _pages.Add(BuildPairPage());
        _pages.Add(BuildPhonesPage());
        _pages.Add(BuildAppsPage());
        _pages.Add(BuildSettingsPage());
        foreach (var p in _pages) { p.Dock = DockStyle.Fill; p.Visible = false; _content.Controls.Add(p); }

        Controls.Add(_content);
        Controls.Add(header);
        Controls.Add(BuildSidebar());

        _ctx.Log.Changed += OnLogChanged;
        _ctx.Store.Changed += OnStoreChanged;
        _ctx.Pairing.Changed += OnStoreChanged;
        if (_ctx.Server != null) _ctx.Server.ConnectionsChanged += OnStoreChanged;
        _timer.Tick += (_, _) => RefreshPairing();
        _timer.Start();
        Shown += (_, _) => Theme.DarkTitleBar(this);
        SelectTab(PageHome);
        RefreshAll();
    }

    // ---------- small control factories ----------

    private static Label Lbl(float size, FontStyle style = FontStyle.Regular, bool dim = false, int max = 0) => new()
    {
        AutoSize = true, Font = Theme.Ui(size, style), ForeColor = dim ? Theme.TextDim : Theme.Text, BackColor = Color.Transparent,
        MaximumSize = max > 0 ? new Size(max, 0) : Size.Empty, Margin = new Padding(0, 2, 0, 2),
    };

    private static CheckBox DarkCheck(string text) => new() { Text = text, AutoSize = true, ForeColor = Theme.Text, BackColor = Color.Transparent, Font = Theme.Ui(10.5f), Margin = new Padding(0, 6, 0, 6) };
    private static RadioButton DarkRadio(string text) => new() { Text = text, AutoSize = true, ForeColor = Theme.Text, BackColor = Color.Transparent, Font = Theme.Ui(10.5f), Margin = new Padding(0, 6, 0, 6) };

    private static ComboBox DarkCombo(int width) => new()
    {
        DropDownStyle = ComboBoxStyle.DropDownList, Width = width, FlatStyle = FlatStyle.Flat, BackColor = Theme.Card, ForeColor = Theme.Text, Font = Theme.Ui(10.5f),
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
        lv.DrawItem += (_, _) => { };
        lv.DrawSubItem += (_, e) =>
        {
            var sel = e.Item!.Selected;
            using var b = new SolidBrush(sel ? Theme.Lerp(Theme.Card, Theme.Accent, 0.25f) : (e.ItemIndex % 2 == 0 ? Theme.Card : Theme.Lerp(Theme.Card, Color.White, 0.03f)));
            e.Graphics.FillRectangle(b, e.Bounds);
            var col = e.SubItem!.Text.StartsWith("Connected") ? Theme.Ok : Theme.Text;
            TextRenderer.DrawText(e.Graphics, e.SubItem.Text, lv.Font, Rectangle.Inflate(e.Bounds, -8, 0), col, TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis);
        };
        return lv;
    }

    private static CardPanel Card(Control content, DockStyle dock = DockStyle.Top)
    {
        var c = new CardPanel { Dock = dock, Padding = new Padding(18, 16, 18, 16) };
        if (dock == DockStyle.Top) { c.AutoSize = true; c.AutoSizeMode = AutoSizeMode.GrowAndShrink; }
        content.Dock = dock == DockStyle.Top ? DockStyle.Top : DockStyle.Fill;
        c.Controls.Add(content);
        return c;
    }

    private static FlowLayoutPanel Stack(params Control[] items)
    {
        var f = new FlowLayoutPanel { AutoSize = true, FlowDirection = FlowDirection.TopDown, WrapContents = false, BackColor = Color.Transparent, Margin = new Padding(0) };
        f.Controls.AddRange(items);
        return f;
    }

    private static FlowLayoutPanel Row(params Control[] items)
    {
        var f = new FlowLayoutPanel { AutoSize = true, FlowDirection = FlowDirection.LeftToRight, WrapContents = true, BackColor = Color.Transparent, Margin = new Padding(0) };
        f.Controls.AddRange(items);
        return f;
    }

    private static Panel Gap(int h) => new() { Dock = DockStyle.Top, Height = h, BackColor = Theme.Bg };

    /// <summary>Stacks top-docked children in reading order (WinForms docks the last-added first).</summary>
    private static Panel PageOf(Control? fill, params Control[] top)
    {
        var page = new Panel { BackColor = Theme.Bg };
        if (fill != null) page.Controls.Add(fill);
        for (int i = top.Length - 1; i >= 0; i--)
        {
            page.Controls.Add(Gap(12));
            page.Controls.Add(top[i]);
        }
        return page;
    }

    // ---------- sidebar ----------

    private Control BuildSidebar()
    {
        var side = new Panel { Dock = DockStyle.Left, Width = 232, BackColor = Theme.Sidebar };
        var logo = new Panel { Dock = DockStyle.Top, Height = 92, BackColor = Theme.Sidebar };
        logo.Paint += (_, e) =>
        {
            var g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            float k = e.Graphics.DpiX / 96f;
            var r = new RectangleF(22 * k, 26 * k, 40 * k, 40 * k);
            using (var path = Theme.Rounded(r, 11 * k))
            using (var b = new LinearGradientBrush(r, Color.FromArgb(37, 99, 235), Color.FromArgb(13, 148, 136), 45f)) g.FillPath(b, path);
            using (var w = new SolidBrush(Color.FromArgb(235, 255, 255, 255)))
                for (int row = 0; row < 2; row++) for (int c = 0; c < 3; c++) g.FillRectangle(w, (29 + c * 9) * k, (37 + row * 10) * k, 6 * k, 6 * k);
            TextRenderer.DrawText(g, "DeskDeck", Theme.Ui(15f, FontStyle.Bold), new Point((int)(72 * k), (int)(24 * k)), Theme.Text);
            TextRenderer.DrawText(g, "Companion", Theme.Ui(9.5f), new Point((int)(74 * k), (int)(52 * k)), Theme.TextDim);
        };
        var items = new (string glyph, string text)[]
        {
            ("", "Home"), ("", "Shortcuts"), ("", "Pair a phone"), ("", "Paired phones"), ("", "Apps"), ("", "Settings"),
        };
        var list = new FlowLayoutPanel { Dock = DockStyle.Fill, FlowDirection = FlowDirection.TopDown, WrapContents = false, BackColor = Theme.Sidebar, Padding = new Padding(0, 8, 0, 0) };
        for (int i = 0; i < items.Length; i++)
        {
            int idx = i;
            var n = new NavItem { Glyph = items[i].glyph, Text = items[i].text, Width = 228, Margin = new Padding(0, 1, 0, 1) };
            n.Click += (_, _) => SelectTab(idx);
            _nav.Add(n);
            list.Controls.Add(n);
        }
        var exit = new GlowButton { Text = "Exit DeskDeck", Secondary = true, Fill = Theme.Bad, Width = 180, Height = 36, Margin = new Padding(22, 0, 0, 0) };
        exit.Click += (_, _) => _ctx.Exit();
        var foot = new FlowLayoutPanel { Dock = DockStyle.Bottom, AutoSize = true, FlowDirection = FlowDirection.TopDown, BackColor = Theme.Sidebar, Padding = new Padding(0, 0, 0, 14) };
        foot.Controls.Add(exit);
        foot.Controls.Add(new Label { Text = "Local network, USB or Bluetooth · no cloud", AutoSize = true, ForeColor = Theme.TextDim, BackColor = Theme.Sidebar, Font = Theme.Ui(8.5f), Margin = new Padding(22, 8, 0, 0) });
        side.Controls.Add(list);
        side.Controls.Add(foot);
        side.Controls.Add(logo);
        return side;
    }

    // ---------- pages ----------

    private Control BuildHomePage()
    {
        var head = Row(_dot, _status);
        var actions = Row(
            Btn("Edit shortcuts", () => SelectTab(PageShortcuts)),
            Btn("Pair a phone", () => SelectTab(PagePair), secondary: true));
        actions.Margin = new Padding(0, 10, 0, 0);
        var hero = Card(Stack(head, _pcInfo, actions));
        hero.Tint = Theme.Accent2;

        var connTitle = Lbl(10f, FontStyle.Bold, dim: true);
        connTitle.Text = "CONNECTIONS";
        var conn = Card(Stack(connTitle, ConnRow("", "Wi-Fi", _wifiState), ConnRow("", "USB cable", _usbState), ConnRow("", "Bluetooth", _btState)));

        var logTitle = new Label { Text = "ACTIVITY", Dock = DockStyle.Top, AutoSize = true, ForeColor = Theme.TextDim, BackColor = Color.Transparent, Font = Theme.Ui(10f, FontStyle.Bold), Padding = new Padding(0, 0, 0, 6) };
        _log.DrawItem += (_, e) =>
        {
            if (e.Index < 0) return;
            using var b = new SolidBrush(Theme.Card);
            e.Graphics.FillRectangle(b, e.Bounds);
            var text = _log.Items[e.Index]?.ToString() ?? "";
            var col = text.Contains("Rejected") || text.Contains("failed") || text.Contains("error") ? Theme.Bad
                : text.Contains("connected from") || text.Contains("Paired") || text.Contains(": sent") || text.Contains(": started") ? Theme.Ok
                : e.Index == 0 ? Theme.Text : Theme.TextDim;
            TextRenderer.DrawText(e.Graphics, text, _log.Font, e.Bounds, col, TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis);
        };
        var logCard = new CardPanel { Dock = DockStyle.Fill, Padding = new Padding(18, 14, 18, 14) };
        logCard.Controls.Add(_log);
        logCard.Controls.Add(logTitle);
        return PageOf(logCard, hero, conn);
    }

    private static Control ConnRow(string glyph, string name, Label state)
    {
        var icon = new Label { Text = glyph, Font = new Font("Segoe MDL2 Assets", 13f), ForeColor = Theme.Accent, AutoSize = true, BackColor = Color.Transparent, Margin = new Padding(0, 6, 8, 0) };
        var title = Lbl(10.5f, FontStyle.Bold);
        title.Text = name;
        title.Width = 110;
        title.AutoSize = false;
        title.Height = 28;
        title.TextAlign = ContentAlignment.MiddleLeft;
        state.Margin = new Padding(0, 6, 0, 0);
        state.MaximumSize = new Size(560, 0);
        var r = Row(icon, title, state);
        r.WrapContents = false;
        return r;
    }

    private GlowButton Btn(string text, Action click, bool secondary = false, int width = 0)
    {
        var b = new GlowButton { Text = text, Secondary = secondary, Margin = new Padding(0, 0, 10, 0) };
        if (width > 0) b.Width = width;
        b.Click += (_, _) => click();
        return b;
    }

    private Control BuildShortcutsPage()
    {
        _phonePick.SelectedIndexChanged += (_, _) => { _shortcutPage = 0; RefreshShortcuts(); };
        var phoneLbl = Lbl(10.5f, dim: true);
        phoneLbl.Text = "Phone:";
        phoneLbl.Margin = new Padding(0, 6, 8, 0);
        var top = Row(phoneLbl, _phonePick);
        _shortcutsHint.Margin = new Padding(0, 8, 0, 0);
        _editResult.Margin = new Padding(0, 4, 0, 0);
        var head = Card(Stack(top, _pageTabs, _shortcutsHint, _editResult));
        var gridCard = new CardPanel { Dock = DockStyle.Fill, Padding = new Padding(14) };
        gridCard.Controls.Add(_grid);
        return PageOf(gridCard, head);
    }

    private Control BuildPairPage()
    {
        var qrFrame = new Panel { Size = new Size(274, 274), BackColor = Color.White, Padding = new Padding(12), Margin = new Padding(0, 0, 24, 0) };
        qrFrame.Resize += (_, _) => qrFrame.Region = new Region(Theme.Rounded(new RectangleF(0, 0, qrFrame.Width, qrFrame.Height), 18));
        _qr.Dock = DockStyle.Fill;
        qrFrame.Controls.Add(_qr);

        var codeTitle = Lbl(10f, FontStyle.Bold, dim: true);
        codeTitle.Text = "PAIRING CODE";
        _paired.ForeColor = Theme.Ok;
        _pairBtn.Click += (_, _) => { _ctx.Pairing.Start(); RefreshPairing(); };
        _cancelPair.Click += (_, _) => { _ctx.Pairing.Cancel(); RefreshPairing(); };
        var ringRow = Row(_ring, _pairInfo);
        ringRow.WrapContents = false;
        var right = Stack(codeTitle, _code, ringRow, Row(_pairBtn, _cancelPair), _paired);
        var main = Row(qrFrame, right);
        main.WrapContents = false;
        var card = Card(main);
        card.Tint = Theme.Accent2;

        var how = Lbl(10.5f, dim: true, max: 720);
        how.Text = "On the phone: tap the status pill at the top of DeskDeck, then Scan QR code, or type this PC's address and the code. " +
                   "The code works once and expires after 3 minutes. Over a USB cable, use the address 127.0.0.1 (turn on USB in Settings first). " +
                   "If Windows asks about network access, allow Private networks only.";
        return PageOf(null, card, Card(how));
    }

    private Control BuildPhonesPage()
    {
        _phones.Columns.Add("Phone", 240);
        _phones.Columns.Add("Paired", 170);
        _phones.Columns.Add("Status", 300);
        var revoke = Btn("Revoke selected phone", () =>
        {
            if (_phones.SelectedItems.Count == 0) { MessageBox.Show(this, "Select a phone in the list first.", "DeskDeck"); return; }
            var id = (string)_phones.SelectedItems[0].Tag!;
            var name = _phones.SelectedItems[0].Text;
            if (MessageBox.Show(this, $"Revoke {name}? It will be disconnected and must pair again to control this PC.", "Revoke phone", MessageBoxButtons.YesNo, MessageBoxIcon.Warning) != DialogResult.Yes) return;
            _ctx.Store.RemoveDevice(id);
            _ctx.Log.Add($"Revoked {name}");
        });
        revoke.Fill = Theme.Bad;
        revoke.Width = 220;
        var bar = new FlowLayoutPanel { Dock = DockStyle.Bottom, AutoSize = true, BackColor = Theme.Bg, Padding = new Padding(0, 12, 0, 0) };
        bar.Controls.Add(revoke);
        var card = new CardPanel { Dock = DockStyle.Fill, Padding = new Padding(14) };
        card.Controls.Add(_phones);
        var page = PageOf(card);
        page.Controls.Add(bar);
        return page;
    }

    private Control BuildAppsPage()
    {
        _apps.Columns.Add("Name", 220);
        _apps.Columns.Add("Path", 460);
        var add = Btn("Add app…", AddApp, width: 140);
        var remove = Btn("Remove", () => { if (_apps.SelectedItems.Count > 0) _ctx.Store.RemoveApp((string)_apps.SelectedItems[0].Tag!); }, secondary: true, width: 120);
        var bar = new FlowLayoutPanel { Dock = DockStyle.Bottom, AutoSize = true, BackColor = Theme.Bg, Padding = new Padding(0, 12, 0, 0) };
        bar.Controls.AddRange([add, remove]);
        var card = new CardPanel { Dock = DockStyle.Fill, Padding = new Padding(14) };
        card.Controls.Add(_apps);
        var page = PageOf(card);
        page.Controls.Add(bar);
        return page;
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

    private Control BuildSettingsPage()
    {
        _startup.Checked = IsStartupEnabled();
        _startup.CheckedChanged += (_, _) => SetStartup(_startup.Checked);
        var closeToTray = _ctx.Store.GetFlag("closeToTray", true);
        _closeTray.Checked = closeToTray;
        _closeExit.Checked = !closeToTray;
        _closeTray.CheckedChanged += (_, _) => _ctx.Store.SetFlag("closeToTray", _closeTray.Checked);
        _usbOn.Checked = _ctx.Store.GetFlag("usb", false);
        _usbOn.CheckedChanged += (_, _) => { _ctx.Store.SetFlag("usb", _usbOn.Checked); _ctx.Usb?.SetEnabled(_usbOn.Checked); RefreshAll(); };
        _btOn.Checked = _ctx.Store.GetFlag("bluetooth", false);
        _btOn.CheckedChanged += (_, _) => { _ctx.Store.SetFlag("bluetooth", _btOn.Checked); _ctx.Bluetooth?.SetEnabled(_btOn.Checked); RefreshAll(); };

        Label T(string s) { var l = Lbl(10f, FontStyle.Bold, dim: true); l.Text = s; return l; }
        Label H(string s) { var l = Lbl(9.5f, dim: true, max: 700); l.Text = s; l.Margin = new Padding(22, 0, 0, 6); return l; }
        var general = Card(Stack(T("WINDOW"), _closeTray, _closeExit, _startup));
        var conn = Card(Stack(T("CONNECTIONS"),
            _usbOn, H("Phone: turn on Developer options → USB debugging, plug in the cable and allow this PC. PC: install Android SDK Platform-Tools (adb)."),
            _btOn, H("Pair the phone with this PC in Windows Settings → Bluetooth & devices, then in the phone app choose this PC under Bluetooth.")));
        return PageOf(null, general, conn);
    }

    // ---------- navigation ----------

    private static readonly string[] Titles = ["Home", "Shortcuts", "Pair a phone", "Paired phones", "Apps your phone can start", "Settings"];
    private static readonly string[] Subs =
    [
        "Connection status and recent activity.",
        "Add or change the phone's tiles from here. Changes appear on the phone straight away.",
        "Scan the QR code with DeskDeck on your phone, or type the code.",
        "Phones that can control this PC. Revoke one to lock it out at once.",
        "Only apps in this list can be started from the phone. Websites open in your default browser.",
        "Window behaviour and connection options.",
    ];

    public void SelectTab(int i)
    {
        i = Math.Clamp(i, 0, _pages.Count - 1);
        if (i == _current) return;
        SuspendLayout();
        for (int k = 0; k < _pages.Count; k++) { _pages[k].Visible = k == i; _nav[k].Selected = k == i; }
        _current = i;
        _pageTitle.Text = Titles[i];
        _pageSub.Text = Subs[i];
        ResumeLayout(true);
        if (i == PageShortcuts) RefreshShortcuts();
    }

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        if (e.CloseReason == CloseReason.UserClosing)
        {
            if (_ctx.Store.GetFlag("closeToTray", true))
            {
                e.Cancel = true;
                Hide();
                if (!_toldAboutTray)
                {
                    _toldAboutTray = true;
                    _ctx.Tray.ShowBalloonTip(4000, "DeskDeck is still running", "Your phone stays connected. Right-click the tray icon and choose Exit to quit.", ToolTipIcon.Info);
                }
                return;
            }
            e.Cancel = true;
            BeginInvoke(_ctx.Exit);
            return;
        }
        base.OnFormClosing(e);
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing)
        {
            _ctx.Log.Changed -= OnLogChanged;
            _ctx.Store.Changed -= OnStoreChanged;
            _ctx.Pairing.Changed -= OnStoreChanged;
            if (_ctx.Server != null) _ctx.Server.ConnectionsChanged -= OnStoreChanged;
            _timer.Dispose();
        }
        base.Dispose(disposing);
    }

    private void OnLogChanged() => _ctx.Post(RefreshLog);
    private void OnStoreChanged() => _ctx.Post(RefreshAll);

    // ---------- refresh ----------

    public void RefreshAll()
    {
        if (IsDisposed) return;
        _status.Text = _ctx.StatusText();
        _dot.DotColor = _ctx.ServerError != null ? Theme.Bad : _ctx.IsConnected ? Theme.Ok : Theme.Warn;
        var ips = TrayContext.LocalAddresses();
        _pcInfo.Text = $"This PC: {_ctx.Store.PcName}   ·   Address: {(ips.Count == 0 ? "no network found" : string.Join(", ", ips))}   ·   Port: {_ctx.Store.Port}";
        var conns = _ctx.Server?.Connections ?? [];
        string Via(string t) => conns.Any(c => TrayContext.TransportOf(c.Remote) == t) ? "Connected now. " : "";
        _wifiState.Text = _ctx.ServerError ?? Via("Wi-Fi") + (ips.Count > 0 ? $"Listening on {string.Join(", ", ips)}" : "No network");
        _usbState.Text = Via("USB cable") + (_ctx.Usb?.Status ?? "Off") + (_ctx.Usb?.Enabled == true ? "" : " (turn on in Settings)");
        _btState.Text = Via("Bluetooth") + (_ctx.Bluetooth?.Status ?? "Off") + (_ctx.Bluetooth?.Enabled == true ? "" : " (turn on in Settings)");

        _phones.BeginUpdate();
        _phones.Items.Clear();
        foreach (var d in _ctx.Store.Devices)
        {
            var c = conns.FirstOrDefault(x => x.DeviceId == d.Id);
            _phones.Items.Add(new ListViewItem([d.Name, d.PairedAt.ToLocalTime().ToString("g"), c != null ? $"Connected by {TrayContext.TransportOf(c.Remote)} ({c.Remote})" : "Not connected"]) { Tag = d.Id });
        }
        _phones.EndUpdate();

        _apps.BeginUpdate();
        _apps.Items.Clear();
        foreach (var a in _ctx.Store.Apps) _apps.Items.Add(new ListViewItem([a.Name, a.Path]) { Tag = a.Id });
        _apps.EndUpdate();

        RefreshPhonePicker();
        RefreshPairing();
        RefreshLog();
    }

    private void RefreshPhonePicker()
    {
        var conns = _ctx.Server?.Connections ?? [];
        var selected = (_phonePick.SelectedItem as PhoneChoice)?.Id;
        var items = conns.Select(c => new PhoneChoice(c.DeviceId, c.DeviceName)).ToList();
        if (items.Select(i => i.Id).SequenceEqual(_phonePick.Items.Cast<PhoneChoice>().Select(i => i.Id))) { RefreshShortcuts(); return; }
        _phonePick.Items.Clear();
        foreach (var i in items) _phonePick.Items.Add(i);
        var idx = items.FindIndex(i => i.Id == selected);
        if (items.Count > 0) _phonePick.SelectedIndex = idx >= 0 ? idx : 0;
        RefreshShortcuts();
    }

    private sealed record PhoneChoice(string Id, string Name) { public override string ToString() => Name; }

    public void RefreshShortcuts()
    {
        if (IsDisposed || _ctx.Server == null) return;
        var phone = _phonePick.SelectedItem as PhoneChoice;
        var layout = phone == null ? null : LayoutInfo.From(_ctx.Server.GetLayout(phone.Id));
        _grid.SuspendLayout();
        foreach (Control c in _grid.Controls) c.Dispose();
        _grid.Controls.Clear();
        _grid.ColumnStyles.Clear();
        _grid.RowStyles.Clear();
        _pageTabs.Controls.Clear();
        if (phone == null || layout == null || layout.Pages.Count == 0)
        {
            _shortcutsHint.Text = phone == null
                ? "Open DeskDeck on your phone and connect it to this PC. Its tiles will show up here for editing."
                : "Waiting for the phone to send its tiles… (update the phone app if this doesn't change)";
            _grid.ResumeLayout();
            return;
        }
        _shortcutPage = Math.Clamp(_shortcutPage, 0, layout.Pages.Count - 1);
        for (int p = 0; p < layout.Pages.Count; p++)
        {
            int idx = p;
            var b = new GlowButton { Text = layout.Pages[p].Name, Secondary = p != _shortcutPage, Width = 130, Height = 34, Margin = new Padding(0, 0, 8, 0) };
            b.Click += (_, _) => { _shortcutPage = idx; RefreshShortcuts(); };
            _pageTabs.Controls.Add(b);
        }
        _shortcutsHint.Text = $"{phone.Name}: {layout.Columns}×{layout.Rows} grid, {layout.Pages.Count} page{(layout.Pages.Count > 1 ? "s" : "")}. Click a tile to change it. Grid size and pages are set on the phone (Edit mode).";
        var tiles = layout.Pages[_shortcutPage].Tiles;
        _grid.ColumnCount = layout.Columns;
        _grid.RowCount = layout.Rows;
        for (int c = 0; c < layout.Columns; c++) _grid.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100f / layout.Columns));
        for (int r = 0; r < layout.Rows; r++) _grid.RowStyles.Add(new RowStyle(SizeType.Percent, 100f / layout.Rows));
        for (int i = 0; i < layout.Columns * layout.Rows; i++)
        {
            var tile = i < tiles.Count ? tiles[i] : null;
            var tb = new TileButton { Tile = tile, Dock = DockStyle.Fill, Margin = new Padding(6) };
            int index = i, page = _shortcutPage;
            tb.Click += (_, _) => EditTile(phone.Id, page, index, tile);
            _grid.Controls.Add(tb, i % layout.Columns, i / layout.Columns);
        }
        _grid.ResumeLayout();
    }

    private void EditTile(string deviceId, int page, int index, TileInfo? tile)
    {
        using var f = new TileEditForm(tile ?? new TileInfo(Guid.NewGuid().ToString("N")[..8], "", "apps", "BLUE", null), _ctx, this);
        if (f.ShowDialog(this) != DialogResult.OK || f.Result == null) return;
        _editResult.ForeColor = Theme.TextDim;
        _editResult.Text = "Sending to the phone…";
        _ = _ctx.Server!.SendTileEditAsync(deviceId, page, index, f.Result);
    }

    public void ShowEditResult(bool ok, string? error)
    {
        if (IsDisposed) return;
        _editResult.ForeColor = ok ? Theme.Ok : Theme.Bad;
        _editResult.Text = ok ? "✓  Saved on the phone." : "The phone refused the change: " + (error ?? "unknown reason");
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
            var png = new PngByteQRCode(data).GetGraphic(10);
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
