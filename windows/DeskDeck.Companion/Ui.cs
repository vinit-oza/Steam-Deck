using System.Drawing.Drawing2D;
using System.Drawing.Text;
using System.Runtime.InteropServices;

namespace DeskDeck.Companion;

/// <summary>Dark glass-inspired palette and a few small owner-drawn controls for the companion window.</summary>
internal static class Theme
{
    public static readonly Color Bg = Color.FromArgb(11, 16, 34);
    public static readonly Color Sidebar = Color.FromArgb(15, 23, 45);
    public static readonly Color Card = Color.FromArgb(22, 32, 58);
    public static readonly Color CardBorder = Color.FromArgb(48, 64, 100);
    public static readonly Color Text = Color.FromArgb(240, 245, 255);
    public static readonly Color TextDim = Color.FromArgb(160, 175, 205);
    public static readonly Color Accent = Color.FromArgb(125, 211, 252);
    public static readonly Color Accent2 = Color.FromArgb(94, 234, 212);
    public static readonly Color Ok = Color.FromArgb(52, 211, 153);
    public static readonly Color Warn = Color.FromArgb(251, 191, 36);
    public static readonly Color Bad = Color.FromArgb(248, 113, 113);

    public static Font Ui(float size, FontStyle style = FontStyle.Regular) => new("Segoe UI", size, style);

    public static GraphicsPath Rounded(RectangleF r, float radius)
    {
        var p = new GraphicsPath();
        float d = Math.Min(radius * 2, Math.Min(r.Width, r.Height));
        if (d <= 0) { p.AddRectangle(r); return p; }
        p.AddArc(r.X, r.Y, d, d, 180, 90);
        p.AddArc(r.Right - d, r.Y, d, d, 270, 90);
        p.AddArc(r.Right - d, r.Bottom - d, d, d, 0, 90);
        p.AddArc(r.X, r.Bottom - d, d, d, 90, 90);
        p.CloseFigure();
        return p;
    }

    public static Color Lerp(Color a, Color b, float t) => Color.FromArgb(
        (int)(a.A + (b.A - a.A) * t), (int)(a.R + (b.R - a.R) * t), (int)(a.G + (b.G - a.G) * t), (int)(a.B + (b.B - a.B) * t));

    [DllImport("dwmapi.dll")] private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int value, int size);

    /// <summary>Dark title bar on Windows 10 20H1+ and Windows 11. Ignored where unsupported.</summary>
    public static void DarkTitleBar(Form f)
    {
        int on = 1;
        try { DwmSetWindowAttribute(f.Handle, 20, ref on, 4); } catch { }
    }
}

/// <summary>Rounded translucent-looking card with a soft top highlight.</summary>
internal class CardPanel : Panel
{
    public CardPanel()
    {
        DoubleBuffered = true;
        BackColor = Theme.Bg;
        Padding = new Padding(18);
        SetStyle(ControlStyles.ResizeRedraw | ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint, true);
    }

    protected override void OnPaint(PaintEventArgs e) { }

    public Color Tint { get; set; } = Theme.Accent;

    // Painted as the background so transparent child controls show the card, not a dark box.
    protected override void OnPaintBackground(PaintEventArgs e)
    {
        var g = e.Graphics;
        using (var bg = new SolidBrush(Parent?.BackColor ?? Theme.Bg)) g.FillRectangle(bg, ClientRectangle);
        g.SmoothingMode = SmoothingMode.AntiAlias;
        var r = new RectangleF(0.5f, 0.5f, Width - 1.5f, Height - 1.5f);
        using var path = Theme.Rounded(r, 16);
        using var fill = new LinearGradientBrush(r, Theme.Lerp(Theme.Card, Tint, 0.10f), Theme.Card, 90f);
        g.FillPath(fill, path);
        using var rim = new LinearGradientBrush(r, Color.FromArgb(110, 255, 255, 255), Color.FromArgb(20, 255, 255, 255), 90f);
        using var pen = new Pen(rim, 1f);
        g.DrawPath(pen, path);
    }
}

/// <summary>Flat rounded button with an animated hover glow.</summary>
internal sealed class GlowButton : Control
{
    private float _hover;
    private bool _inside, _down;
    private readonly System.Windows.Forms.Timer _anim = new() { Interval = 15 };

    public GlowButton()
    {
        DoubleBuffered = true;
        SetStyle(ControlStyles.SupportsTransparentBackColor | ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer, true);
        BackColor = Color.Transparent;
        ForeColor = Theme.Bg;
        Font = Theme.Ui(10.5f, FontStyle.Bold);
        Cursor = Cursors.Hand;
        Size = new Size(160, 40);
        _anim.Tick += (_, _) =>
        {
            float target = _inside ? 1f : 0f;
            _hover += (target - _hover) * 0.25f;
            if (Math.Abs(target - _hover) < 0.01f) { _hover = target; _anim.Stop(); }
            Invalidate();
        };
    }

    public Color Fill { get; set; } = Theme.Accent;
    public bool Secondary { get; set; }

    protected override void OnMouseEnter(EventArgs e) { _inside = true; _anim.Start(); base.OnMouseEnter(e); }
    protected override void OnMouseLeave(EventArgs e) { _inside = false; _down = false; _anim.Start(); base.OnMouseLeave(e); }
    protected override void OnMouseDown(MouseEventArgs e) { _down = true; Invalidate(); base.OnMouseDown(e); }
    protected override void OnMouseUp(MouseEventArgs e) { _down = false; Invalidate(); base.OnMouseUp(e); }
    protected override void OnEnabledChanged(EventArgs e) { Invalidate(); base.OnEnabledChanged(e); }
    protected override void OnTextChanged(EventArgs e) { Invalidate(); base.OnTextChanged(e); }

    protected override void OnPaint(PaintEventArgs e)
    {
        var g = e.Graphics;
        g.SmoothingMode = SmoothingMode.AntiAlias;
        g.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;
        float inset = _down ? 2f : 1f;
        var r = new RectangleF(inset, inset, Width - inset * 2 - 1, Height - inset * 2 - 1);
        using var path = Theme.Rounded(r, r.Height / 2);
        Color baseCol = !Enabled ? Color.FromArgb(60, 70, 95) : Secondary ? Theme.Card : Fill;
        Color top = Theme.Lerp(baseCol, Color.White, 0.10f + 0.18f * _hover);
        using (var b = new LinearGradientBrush(r, top, baseCol, 90f)) g.FillPath(b, path);
        if (Secondary || !Enabled)
        {
            using var pen = new Pen(Color.FromArgb((int)(90 + 120 * _hover), Fill), 1.2f);
            g.DrawPath(pen, path);
        }
        var fg = !Enabled ? Theme.TextDim : Secondary ? Theme.Text : Theme.Bg;
        TextRenderer.DrawText(g, Text, Font, Rectangle.Round(r), fg, TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis);
    }

    protected override void Dispose(bool disposing) { if (disposing) _anim.Dispose(); base.Dispose(disposing); }
}

/// <summary>Sidebar navigation item with an animated selection pill.</summary>
internal sealed class NavItem : Control
{
    private float _sel;
    private bool _hover;
    private readonly System.Windows.Forms.Timer _anim = new() { Interval = 15 };
    public string Glyph { get; set; } = "";
    private static readonly Font GlyphFont = new("Segoe MDL2 Assets", 12f);
    private bool _selected;
    public bool Selected { get => _selected; set { _selected = value; _anim.Start(); } }

    public NavItem()
    {
        DoubleBuffered = true;
        SetStyle(ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer, true);
        BackColor = Theme.Sidebar;
        Font = Theme.Ui(10.5f, FontStyle.Bold);
        Cursor = Cursors.Hand;
        Height = 46;
        _anim.Tick += (_, _) =>
        {
            float target = _selected ? 1f : 0f;
            _sel += (target - _sel) * 0.22f;
            if (Math.Abs(target - _sel) < 0.01f) { _sel = target; _anim.Stop(); }
            Invalidate();
        };
    }

    protected override void OnMouseEnter(EventArgs e) { _hover = true; Invalidate(); base.OnMouseEnter(e); }
    protected override void OnMouseLeave(EventArgs e) { _hover = false; Invalidate(); base.OnMouseLeave(e); }

    protected override void OnPaint(PaintEventArgs e)
    {
        var g = e.Graphics;
        g.SmoothingMode = SmoothingMode.AntiAlias;
        g.Clear(BackColor);
        var r = new RectangleF(10, 4, Width - 20, Height - 8);
        if (_sel > 0.01f || _hover)
        {
            using var path = Theme.Rounded(r, 12);
            int alpha = (int)(Math.Max(_sel * 70, _hover ? 25 : 0));
            using var b = new SolidBrush(Color.FromArgb(alpha, Theme.Accent));
            g.FillPath(b, path);
            if (_sel > 0.01f)
            {
                using var bar = new SolidBrush(Color.FromArgb((int)(255 * _sel), Theme.Accent));
                g.FillPath(bar, Theme.Rounded(new RectangleF(r.X, r.Y + 8, 4, r.Height - 16), 2));
            }
        }
        var color = Theme.Lerp(Theme.TextDim, Theme.Text, _sel);
        TextRenderer.DrawText(g, Glyph, GlyphFont, new Rectangle(22, 0, 28, Height), color, TextFormatFlags.VerticalCenter);
        TextRenderer.DrawText(g, Text, Font, new Rectangle(54, 0, Width - 60, Height), color, TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis);
    }

    protected override void Dispose(bool disposing) { if (disposing) _anim.Dispose(); base.Dispose(disposing); }
}

/// <summary>Breathing status dot (green when connected, amber while waiting, red on error).</summary>
internal sealed class PulseDot : Control
{
    private readonly System.Windows.Forms.Timer _t = new() { Interval = 33 };
    private float _phase;
    public Color DotColor { get; set; } = Theme.Warn;

    public PulseDot()
    {
        DoubleBuffered = true;
        SetStyle(ControlStyles.SupportsTransparentBackColor | ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer, true);
        BackColor = Color.Transparent;
        Size = new Size(28, 28);
        _t.Tick += (_, _) => { _phase = (_phase + 0.05f) % 1f; Invalidate(); };
        _t.Start();
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        var g = e.Graphics;
        g.SmoothingMode = SmoothingMode.AntiAlias;
        float c = Width / 2f;
        float ring = 5 + 8 * _phase;
        using (var b = new SolidBrush(Color.FromArgb((int)(120 * (1 - _phase)), DotColor))) g.FillEllipse(b, c - ring, c - ring, ring * 2, ring * 2);
        using (var b = new SolidBrush(DotColor)) g.FillEllipse(b, c - 5, c - 5, 10, 10);
    }

    protected override void Dispose(bool disposing) { if (disposing) _t.Dispose(); base.Dispose(disposing); }
}

/// <summary>Circular countdown for the pairing code's remaining time.</summary>
internal sealed class CountdownRing : Control
{
    public float Fraction { get; set; }
    public string Label { get; set; } = "";

    public CountdownRing()
    {
        DoubleBuffered = true;
        SetStyle(ControlStyles.SupportsTransparentBackColor | ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer, true);
        BackColor = Color.Transparent;
        Size = new Size(84, 84);
        Font = Theme.Ui(11f, FontStyle.Bold);
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        var g = e.Graphics;
        g.SmoothingMode = SmoothingMode.AntiAlias;
        var r = new RectangleF(5, 5, Width - 10, Height - 10);
        using (var bg = new Pen(Color.FromArgb(50, 255, 255, 255), 6)) g.DrawEllipse(bg, r);
        var col = Fraction > 0.33f ? Theme.Accent2 : Theme.Warn;
        using (var fg = new Pen(col, 6) { StartCap = LineCap.Round, EndCap = LineCap.Round })
            if (Fraction > 0) g.DrawArc(fg, r, -90, 360 * Fraction);
        TextRenderer.DrawText(g, Label, Font, ClientRectangle, Theme.Text, TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
    }
}

/// <summary>A phone tile preview on the Shortcuts page. Rounded, tinted, with an icon glyph, name and where it runs.</summary>
internal sealed class TileButton : Control
{
    private float _hover;
    private bool _inside;
    private readonly System.Windows.Forms.Timer _anim = new() { Interval = 15 };
    private static readonly Font GlyphFont = new("Segoe MDL2 Assets", 18f);
    private static readonly Font NameFont = Theme.Ui(10.5f, FontStyle.Bold);
    private static readonly Font SmallFont = Theme.Ui(8.5f, FontStyle.Bold);

    public TileButton()
    {
        DoubleBuffered = true;
        SetStyle(ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.ResizeRedraw, true);
        Cursor = Cursors.Hand;
        _anim.Tick += (_, _) =>
        {
            float target = _inside ? 1f : 0f;
            _hover += (target - _hover) * 0.25f;
            if (Math.Abs(target - _hover) < 0.01f) { _hover = target; _anim.Stop(); }
            Invalidate();
        };
    }

    public TileInfo? Tile { get; set; }

    protected override void OnMouseEnter(EventArgs e) { _inside = true; _anim.Start(); base.OnMouseEnter(e); }
    protected override void OnMouseLeave(EventArgs e) { _inside = false; _anim.Start(); base.OnMouseLeave(e); }

    protected override void OnPaint(PaintEventArgs e)
    {
        var g = e.Graphics;
        g.SmoothingMode = SmoothingMode.AntiAlias;
        g.Clear(Parent?.BackColor ?? Theme.Card);
        var t = Tile;
        var tint = t == null || t.IsEmpty ? Color.FromArgb(120, 130, 150) : t.Color;
        float lift = 2f * _hover;
        var r = new RectangleF(3, 3 - lift, Width - 7, Height - 7);
        using var path = Theme.Rounded(r, 18);
        using (var b = new LinearGradientBrush(r, Theme.Lerp(Theme.Card, tint, t == null || t.IsEmpty ? 0.12f : 0.45f + 0.1f * _hover), Theme.Lerp(Theme.Card, tint, 0.18f), 90f))
            g.FillPath(b, path);
        using (var rim = new Pen(Color.FromArgb((int)(70 + 120 * _hover), 255, 255, 255), 1.2f)) g.DrawPath(rim, path);
        if (t == null) return;
        var circle = new RectangleF(r.X + 14, r.Y + 14, 40, 40);
        using (var cb = new SolidBrush(Color.FromArgb(t.IsEmpty ? 40 : 110, tint))) g.FillEllipse(cb, circle);
        TextRenderer.DrawText(g, t.IsEmpty ? "\uE710" : IconGlyphs.For(t.Icon), GlyphFont, Rectangle.Round(circle), Theme.Text, TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
        var nameRect = new Rectangle((int)r.X + 14, (int)r.Bottom - 56, (int)r.Width - 24, 24);
        TextRenderer.DrawText(g, t.IsEmpty ? "Empty: click to add" : t.Label, NameFont, nameRect, t.IsEmpty ? Theme.TextDim : Theme.Text, TextFormatFlags.EndEllipsis | TextFormatFlags.VerticalCenter);
        TextRenderer.DrawText(g, t.Summary.ToUpperInvariant(), SmallFont, new Rectangle((int)r.X + 14, (int)r.Bottom - 30, (int)r.Width - 24, 20), Theme.TextDim, TextFormatFlags.EndEllipsis | TextFormatFlags.VerticalCenter);
    }

    protected override void Dispose(bool disposing) { if (disposing) _anim.Dispose(); base.Dispose(disposing); }
}
