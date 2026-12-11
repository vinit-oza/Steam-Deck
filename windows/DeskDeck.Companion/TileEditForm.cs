using System.Text.Json.Nodes;
using DeskDeck.Core.Actions;

namespace DeskDeck.Companion;

/// <summary>
/// Dialog for changing one phone tile from the PC. Produces tile JSON in the phone's own format;
/// the phone validates it again before saving it.
/// </summary>
internal sealed class TileEditForm : Form
{
    private sealed record Kind(string Key, string Label) { public override string ToString() => Label; }
    private sealed record Choice(string Key, string Label) { public override string ToString() => Label; }

    private static readonly Kind[] Kinds =
    [
        new("", "Nothing (empty tile)"),
        new("pc_hotkey", "PC keyboard shortcut"),
        new("pc_url", "Open a website on the PC"),
        new("pc_launch", "Start a PC app"),
        new("pc_media", "PC media key"),
        new("pc_mic", "Mute / unmute PC microphone"),
        new("phone_link", "Open a link on the phone"),
    ];

    private static readonly Choice[] MediaKeys =
    [
        new("PLAY_PAUSE", "Play / Pause"), new("NEXT", "Next track"), new("PREVIOUS", "Previous track"),
        new("STOP", "Stop"), new("VOLUME_UP", "Volume up"), new("VOLUME_DOWN", "Volume down"), new("MUTE", "Mute"),
    ];

    private readonly TileInfo _tile;
    private readonly TrayContext _ctx;
    private readonly MainForm _owner;

    private readonly ComboBox _kind = DarkCombo();
    private readonly TextBox _name = DarkText();
    private readonly ComboBox _icon = DarkCombo();
    private readonly FlowLayoutPanel _colors = new() { AutoSize = true, WrapContents = false, BackColor = Theme.Bg, Margin = new Padding(0, 4, 0, 4) };
    private readonly Panel _detail = new() { Dock = DockStyle.Fill, BackColor = Theme.Bg, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink };
    private readonly Label _error = new() { AutoSize = true, ForeColor = Theme.Bad, Font = Theme.Ui(9.5f), MaximumSize = new Size(460, 0) };
    private readonly TileButton _preview = new() { Size = new Size(150, 110), Margin = new Padding(0, 4, 0, 0) };

    // Per-kind inputs.
    private readonly TextBox _combo = DarkText();
    private readonly CheckBox _win = new() { Text = "Add Windows key", AutoSize = true, ForeColor = Theme.Text };
    private readonly TextBox _url = DarkText();
    private readonly ComboBox _app = DarkCombo();
    private readonly ComboBox _media = DarkCombo();
    private readonly TextBox _link = DarkText();
    private string _recorded = "";
    private string _color;

    public JsonObject? Result { get; private set; }

    public TileEditForm(TileInfo tile, TrayContext ctx, MainForm owner)
    {
        _tile = tile; _ctx = ctx; _owner = owner; _color = tile.ColorName;
        Text = tile.IsEmpty ? "Add shortcut" : "Edit shortcut";
        AutoScaleMode = AutoScaleMode.Dpi;
        BackColor = Theme.Bg; ForeColor = Theme.Text; Font = Theme.Ui(10f);
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false; MinimizeBox = false; ShowInTaskbar = false;
        StartPosition = FormStartPosition.CenterParent;
        AutoSize = true; AutoSizeMode = AutoSizeMode.GrowAndShrink;
        KeyPreview = true;
        HandleCreated += (_, _) => Theme.DarkTitleBar(this);

        var root = new TableLayoutPanel { AutoSize = true, ColumnCount = 2, Padding = new Padding(20), BackColor = Theme.Bg };
        root.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        root.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));

        var form = new TableLayoutPanel { AutoSize = true, ColumnCount = 1, BackColor = Theme.Bg, Margin = new Padding(0, 0, 20, 0) };
        void Row(string label, Control c)
        {
            form.Controls.Add(new Label { Text = label, AutoSize = true, ForeColor = Theme.TextDim, Font = Theme.Ui(9f, FontStyle.Bold), Margin = new Padding(0, 10, 0, 2) });
            form.Controls.Add(c);
        }

        _kind.Items.AddRange(Kinds);
        if (tile.Kind == "phone_app")
            _kind.Items.Add(new Kind("phone_app", "Open a phone app (" + (tile.Action?["appLabel"]?.GetValue<string>() ?? "app") + ")"));
        Row("WHAT IT DOES", _kind);
        Row("NAME", _name);
        Row("", _detail);
        foreach (var (key, glyph) in IconGlyphs.All) _icon.Items.Add(new Choice(key, glyph + "   " + key.Replace('_', ' ')));
        _icon.Font = new Font("Segoe MDL2 Assets", 10f);
        _icon.DrawMode = DrawMode.OwnerDrawFixed;
        _icon.DrawItem += DrawIconItem;
        Row("ICON", _icon);
        Row("COLOUR", _colors);
        form.Controls.Add(_error);

        var buttons = new FlowLayoutPanel { AutoSize = true, BackColor = Theme.Bg, Margin = new Padding(0, 16, 0, 0) };
        var save = new GlowButton { Text = "Save to phone", Width = 150 };
        var cancel = new GlowButton { Text = "Cancel", Secondary = true, Width = 110 };
        save.Click += (_, _) => Save();
        cancel.Click += (_, _) => { DialogResult = DialogResult.Cancel; Close(); };
        buttons.Controls.Add(save);
        buttons.Controls.Add(cancel);
        form.Controls.Add(buttons);

        var side = new FlowLayoutPanel { AutoSize = true, FlowDirection = FlowDirection.TopDown, BackColor = Theme.Bg };
        side.Controls.Add(new Label { Text = "PREVIEW", AutoSize = true, ForeColor = Theme.TextDim, Font = Theme.Ui(9f, FontStyle.Bold), Margin = new Padding(0, 10, 0, 2) });
        side.Controls.Add(_preview);
        side.Controls.Add(new Label
        {
            AutoSize = true, MaximumSize = new Size(170, 0), ForeColor = Theme.TextDim, Font = Theme.Ui(8.5f), Margin = new Padding(0, 12, 0, 0),
            Text = "The phone checks the change before saving it. Phone apps can only be picked on the phone.",
        });

        root.Controls.Add(form, 0, 0);
        root.Controls.Add(side, 1, 0);
        Controls.Add(root);

        foreach (var (cname, col) in TileColors.All)
        {
            var sw = new Swatch { Fill = col, Name = cname, Selected = cname == _color };
            sw.Click += (_, _) =>
            {
                _color = cname;
                foreach (Swatch s in _colors.Controls) { s.Selected = s.Name == cname; s.Invalidate(); }
                UpdatePreview();
            };
            _colors.Controls.Add(sw);
        }

        _media.Items.AddRange(MediaKeys);
        _media.SelectedIndex = 0;
        LoadApps();

        // Load the existing tile.
        _name.Text = tile.Label;
        var a = tile.Action;
        string Get(string k) => (a?[k] as JsonValue)?.TryGetValue<string>(out var v) == true ? v : "";
        switch (tile.Kind)
        {
            case "pc_hotkey":
                var c = Get("combo");
                _win.Checked = c.Split('+').Any(p => p.Equals("Win", StringComparison.OrdinalIgnoreCase));
                _recorded = string.Join("+", c.Split('+').Where(p => !p.Equals("Win", StringComparison.OrdinalIgnoreCase)));
                break;
            case "pc_url": _url.Text = Get("url"); break;
            case "pc_media": _media.SelectedItem = MediaKeys.FirstOrDefault(m => m.Key == Get("key")) ?? MediaKeys[0]; break;
            case "phone_link": _link.Text = Get("uri"); break;
            case "pc_launch":
                foreach (Choice ch in _app.Items) if (ch.Key == Get("appId")) _app.SelectedItem = ch;
                break;
        }
        _kind.SelectedItem = _kind.Items.Cast<Kind>().FirstOrDefault(k => k.Key == tile.Kind) ?? Kinds[0];
        _icon.SelectedItem = _icon.Items.Cast<Choice>().FirstOrDefault(i => i.Key == tile.Icon) ?? _icon.Items[0];

        _kind.SelectedIndexChanged += (_, _) => { BuildDetail(); SuggestDefaults(); UpdatePreview(); };
        _name.TextChanged += (_, _) => UpdatePreview();
        _icon.SelectedIndexChanged += (_, _) => UpdatePreview();
        _win.CheckedChanged += (_, _) => ShowCombo();
        BuildDetail();
        UpdatePreview();
        AcceptButton = null;
    }

    private Kind CurrentKind => _kind.SelectedItem as Kind ?? Kinds[0];

    private void LoadApps()
    {
        var keep = (_app.SelectedItem as Choice)?.Key;
        _app.Items.Clear();
        foreach (var app in _ctx.Store.Apps) _app.Items.Add(new Choice(app.Id, app.Name));
        if (_app.Items.Count > 0)
            _app.SelectedItem = _app.Items.Cast<Choice>().FirstOrDefault(c => c.Key == keep) ?? _app.Items[0];
    }

    private void BuildDetail()
    {
        _detail.SuspendLayout();
        _detail.Controls.Clear();
        var box = new FlowLayoutPanel { AutoSize = true, FlowDirection = FlowDirection.TopDown, WrapContents = false, BackColor = Theme.Bg, Dock = DockStyle.Top };
        Label Caption(string t) => new() { Text = t, AutoSize = true, ForeColor = Theme.TextDim, Font = Theme.Ui(9f, FontStyle.Bold), Margin = new Padding(0, 6, 0, 2) };
        Label Hint(string t) => new() { Text = t, AutoSize = true, MaximumSize = new Size(440, 0), ForeColor = Theme.TextDim, Font = Theme.Ui(8.5f), Margin = new Padding(0, 2, 0, 0) };
        switch (CurrentKind.Key)
        {
            case "pc_hotkey":
                box.Controls.Add(Caption("SHORTCUT"));
                _combo.ReadOnly = true;
                _combo.Cursor = Cursors.Hand;
                box.Controls.Add(_combo);
                box.Controls.Add(_win);
                box.Controls.Add(Hint("Click the box and press the keys, for example Ctrl+Shift+M. Windows keeps the Win key for itself, so tick the box to add it. The shortcut goes to whichever app is active."));
                ShowCombo();
                break;
            case "pc_url":
                box.Controls.Add(Caption("WEB ADDRESS"));
                box.Controls.Add(_url);
                box.Controls.Add(Hint("For example www.youtube.com. It opens in the PC's default browser."));
                break;
            case "pc_launch":
                box.Controls.Add(Caption("APP"));
                var row = new FlowLayoutPanel { AutoSize = true, BackColor = Theme.Bg, Margin = Padding.Empty };
                _app.Width = 300;
                row.Controls.Add(_app);
                var add = new GlowButton { Text = "Add app…", Secondary = true, Width = 120, Height = 32 };
                add.Click += (_, _) => { _owner.AddApp(); LoadApps(); if (_app.Items.Count > 0) _app.SelectedIndex = _app.Items.Count - 1; UpdatePreview(); };
                row.Controls.Add(add);
                box.Controls.Add(row);
                box.Controls.Add(Hint(_app.Items.Count == 0 ? "No apps are allowed yet. Click Add app to pick one." : "Only apps on this allowed list can be started from the phone."));
                break;
            case "pc_media":
                box.Controls.Add(Caption("KEY"));
                box.Controls.Add(_media);
                break;
            case "pc_mic":
                box.Controls.Add(Hint("Mutes or unmutes the PC's default microphone. The phone shows whether it ended up muted."));
                break;
            case "phone_link":
                box.Controls.Add(Caption("LINK"));
                box.Controls.Add(_link);
                box.Controls.Add(Hint("A web address or app link that opens on the phone. Works without the PC."));
                break;
            case "phone_app":
                box.Controls.Add(Hint("This tile opens an app on the phone. To pick a different phone app, use Edit mode on the phone."));
                break;
            case "":
                box.Controls.Add(Hint("The tile will be cleared."));
                break;
        }
        _detail.Controls.Add(box);
        _detail.ResumeLayout(true);
        _error.Text = "";
    }

    private void SuggestDefaults()
    {
        // Only fill the name and icon if the user hasn't chosen them.
        var (name, icon) = CurrentKind.Key switch
        {
            "pc_hotkey" => ("Shortcut", "keyboard"),
            "pc_url" => ("Website", "web"),
            "pc_launch" => ("App", "desktop"),
            "pc_media" => ("Play / Pause", "play_pause"),
            "pc_mic" => ("Mute PC mic", "mic_off"),
            "phone_link" => ("Link", "web"),
            _ => ("", "apps"),
        };
        if (string.IsNullOrWhiteSpace(_name.Text)) _name.Text = name;
        if ((_icon.SelectedItem as Choice)?.Key is null or "apps")
            _icon.SelectedItem = _icon.Items.Cast<Choice>().FirstOrDefault(i => i.Key == icon) ?? _icon.Items[0];
    }

    private void ShowCombo()
    {
        var full = Compose();
        _combo.Text = full.Length == 0 ? "Click here, then press keys" : full;
        _combo.ForeColor = full.Length == 0 ? Theme.TextDim : Theme.Text;
        UpdatePreview();
    }

    private string Compose()
    {
        if (_recorded.Length == 0) return "";
        var parts = _recorded.Split('+').ToList();
        if (_win.Checked) parts.Insert(parts.Count - 1, "Win");
        return string.Join("+", parts);
    }

    protected override bool ProcessCmdKey(ref Message msg, Keys keyData)
    {
        if (CurrentKind.Key == "pc_hotkey" && _combo.Focused)
        {
            var key = keyData & Keys.KeyCode;
            if (key is Keys.ControlKey or Keys.ShiftKey or Keys.Menu or Keys.LWin or Keys.RWin) return true;
            var name = KeyName(key);
            if (name == null) { _error.Text = $"The {key} key can't be used in a shortcut."; return true; }
            var parts = new List<string>();
            if (keyData.HasFlag(Keys.Control)) parts.Add("Ctrl");
            if (keyData.HasFlag(Keys.Alt)) parts.Add("Alt");
            if (keyData.HasFlag(Keys.Shift)) parts.Add("Shift");
            parts.Add(name);
            _recorded = string.Join("+", parts);
            _error.Text = "";
            ShowCombo();
            return true;
        }
        if (keyData == Keys.Escape) { DialogResult = DialogResult.Cancel; Close(); return true; }
        return base.ProcessCmdKey(ref msg, keyData);
    }

    private static string? KeyName(Keys k)
    {
        if (k is >= Keys.A and <= Keys.Z) return k.ToString();
        if (k is >= Keys.D0 and <= Keys.D9) return ((int)(k - Keys.D0)).ToString();
        if (k is >= Keys.F1 and <= Keys.F24) return k.ToString();
        if (k is >= Keys.NumPad0 and <= Keys.NumPad9) return "Num" + (int)(k - Keys.NumPad0);
        return k switch
        {
            Keys.Enter => "Enter", Keys.Escape => "Esc", Keys.Tab => "Tab", Keys.Space => "Space", Keys.Back => "Backspace",
            Keys.Delete => "Delete", Keys.Insert => "Insert", Keys.Home => "Home", Keys.End => "End",
            Keys.PageUp => "PageUp", Keys.PageDown => "PageDown", Keys.Left => "Left", Keys.Up => "Up",
            Keys.Right => "Right", Keys.Down => "Down", Keys.PrintScreen => "PrintScreen", Keys.Pause => "Pause",
            Keys.OemSemicolon => ";", Keys.Oemplus => "=", Keys.Oemcomma => ",", Keys.OemMinus => "-",
            Keys.OemPeriod => ".", Keys.OemQuestion => "/", Keys.Oemtilde => "`", Keys.OemOpenBrackets => "[",
            Keys.OemPipe => "\\", Keys.OemCloseBrackets => "]", Keys.OemQuotes => "'",
            _ => null,
        };
    }

    private JsonObject? BuildAction(out string error)
    {
        error = "";
        switch (CurrentKind.Key)
        {
            case "": return null;
            case "pc_hotkey":
                var combo = Compose();
                if (combo.Length == 0) { error = "Press the keys for the shortcut first."; return null; }
                if (!KeyCombo.TryParse(combo, out var kc, out var e)) { error = e; return null; }
                return new JsonObject { ["type"] = "pc_hotkey", ["combo"] = kc!.ToString() };
            case "pc_url":
                if (!UrlRules.TryNormalize(_url.Text, out var uri, out var ue)) { error = ue; return null; }
                return new JsonObject { ["type"] = "pc_url", ["url"] = uri!.ToString() };
            case "pc_launch":
                if (_app.SelectedItem is not Choice app) { error = "Add an app to the allowed list first."; return null; }
                return new JsonObject { ["type"] = "pc_launch", ["appId"] = app.Key, ["appName"] = app.Label };
            case "pc_media":
                return new JsonObject { ["type"] = "pc_media", ["key"] = (_media.SelectedItem as Choice ?? MediaKeys[0]).Key };
            case "pc_mic":
                return new JsonObject { ["type"] = "pc_mic", ["mode"] = "toggle" };
            case "phone_link":
                var l = _link.Text.Trim();
                if (l.Length == 0) { error = "Type a link."; return null; }
                if (!l.Contains(':')) l = "https://" + l;
                return new JsonObject { ["type"] = "phone_link", ["uri"] = l };
            case "phone_app":
                return _tile.Action?.DeepClone() as JsonObject;
        }
        error = "Unknown action.";
        return null;
    }

    private TileInfo Current()
    {
        var action = BuildAction(out _);
        var icon = (_icon.SelectedItem as Choice)?.Key ?? "apps";
        return new TileInfo(_tile.Id, _name.Text.Trim(), icon, _color, action);
    }

    private void UpdatePreview()
    {
        var t = Current();
        // Show the preview even before the action is complete.
        _preview.Tile = CurrentKind.Key == "" ? null : t with { Action = t.Action ?? new JsonObject { ["type"] = CurrentKind.Key } };
        _preview.Invalidate();
    }

    private void Save()
    {
        var action = BuildAction(out var error);
        if (CurrentKind.Key != "" && action == null) { _error.Text = error; return; }
        var name = _name.Text.Trim();
        if (name.Length > 40) { _error.Text = "Keep the name to 40 characters or fewer."; return; }
        if (CurrentKind.Key == "") { Result = new TileInfo(_tile.Id, "", "apps", "BLUE", null).ToJson(); }
        else Result = new TileInfo(_tile.Id, name, (_icon.SelectedItem as Choice)?.Key ?? "apps", _color, action).ToJson();
        DialogResult = DialogResult.OK;
        Close();
    }

    private void DrawIconItem(object? sender, DrawItemEventArgs e)
    {
        e.DrawBackground();
        if (e.Index < 0) return;
        if (_icon.Items[e.Index] is not Choice ch) return;
        var sel = e.State.HasFlag(DrawItemState.Selected);
        using (var b = new SolidBrush(sel ? Theme.Lerp(Theme.Card, Theme.Accent, 0.3f) : Theme.Card)) e.Graphics.FillRectangle(b, e.Bounds);
        using var glyphFont = new Font("Segoe MDL2 Assets", 11f);
        TextRenderer.DrawText(e.Graphics, IconGlyphs.For(ch.Key), glyphFont, new Rectangle(e.Bounds.X + 6, e.Bounds.Y, 28, e.Bounds.Height), Theme.Text, TextFormatFlags.VerticalCenter);
        using var textFont = Theme.Ui(10f);
        TextRenderer.DrawText(e.Graphics, ch.Key.Replace('_', ' '), textFont, new Rectangle(e.Bounds.X + 38, e.Bounds.Y, e.Bounds.Width - 40, e.Bounds.Height), Theme.Text, TextFormatFlags.VerticalCenter);
    }

    private static ComboBox DarkCombo() => new()
    {
        DropDownStyle = ComboBoxStyle.DropDownList, FlatStyle = FlatStyle.Flat, Width = 440,
        BackColor = Theme.Card, ForeColor = Theme.Text, ItemHeight = 22, Margin = new Padding(0, 0, 8, 0),
    };

    private static TextBox DarkText() => new()
    {
        Width = 440, BorderStyle = BorderStyle.FixedSingle, BackColor = Theme.Card, ForeColor = Theme.Text, Font = Theme.Ui(11f),
    };

    private sealed class Swatch : Control
    {
        public Color Fill { get; set; }
        public bool Selected { get; set; }

        public Swatch()
        {
            Size = new Size(34, 34);
            Margin = new Padding(0, 0, 8, 0);
            Cursor = Cursors.Hand;
            DoubleBuffered = true;
            BackColor = Theme.Bg;
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            var g = e.Graphics;
            g.SmoothingMode = System.Drawing.Drawing2D.SmoothingMode.AntiAlias;
            var r = new RectangleF(4, 4, Width - 9, Height - 9);
            using var b = new SolidBrush(Fill);
            g.FillEllipse(b, r);
            if (Selected)
            {
                using var p = new Pen(Theme.Text, 2.5f);
                g.DrawEllipse(p, 1.5f, 1.5f, Width - 4, Height - 4);
            }
        }
    }
}
