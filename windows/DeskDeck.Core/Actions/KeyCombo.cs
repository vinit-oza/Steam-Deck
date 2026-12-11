namespace DeskDeck.Core.Actions;

[Flags]
public enum Modifiers { None = 0, Ctrl = 1, Alt = 2, Shift = 4, Win = 8 }

/// <summary>A user-defined key combination such as "Ctrl+Shift+M", resolved to a Windows virtual-key code.</summary>
public sealed record KeyCombo(Modifiers Mods, string KeyName, ushort Vk, bool Extended)
{
    public const ushort VK_SHIFT = 0x10, VK_CONTROL = 0x11, VK_MENU = 0x12, VK_LWIN = 0x5B;

    public override string ToString()
    {
        var parts = new List<string>();
        if (Mods.HasFlag(Modifiers.Ctrl)) parts.Add("Ctrl");
        if (Mods.HasFlag(Modifiers.Alt)) parts.Add("Alt");
        if (Mods.HasFlag(Modifiers.Shift)) parts.Add("Shift");
        if (Mods.HasFlag(Modifiers.Win)) parts.Add("Win");
        parts.Add(KeyName);
        return string.Join("+", parts);
    }

    private static readonly Dictionary<string, (string name, ushort vk, bool ext)> Keys = BuildKeys();

    private static Dictionary<string, (string, ushort, bool)> BuildKeys()
    {
        var d = new Dictionary<string, (string, ushort, bool)>(StringComparer.OrdinalIgnoreCase);
        void Add(ushort vk, bool ext, string name, params string[] aliases)
        {
            d[name] = (name, vk, ext);
            foreach (var a in aliases) d[a] = (name, vk, ext);
        }
        for (char c = 'A'; c <= 'Z'; c++) Add(c, false, c.ToString());
        for (char c = '0'; c <= '9'; c++) Add(c, false, c.ToString());
        for (int i = 1; i <= 24; i++) Add((ushort)(0x6F + i), false, "F" + i);
        for (int i = 0; i <= 9; i++) Add((ushort)(0x60 + i), false, "Num" + i, "Numpad" + i);
        Add(0x0D, false, "Enter", "Return");
        Add(0x1B, false, "Esc", "Escape");
        Add(0x09, false, "Tab");
        Add(0x20, false, "Space", "Spacebar");
        Add(0x08, false, "Backspace");
        Add(0x2E, true, "Delete", "Del");
        Add(0x2D, true, "Insert", "Ins");
        Add(0x24, true, "Home");
        Add(0x23, true, "End");
        Add(0x21, true, "PageUp", "PgUp");
        Add(0x22, true, "PageDown", "PgDn");
        Add(0x25, true, "Left", "ArrowLeft");
        Add(0x26, true, "Up", "ArrowUp");
        Add(0x27, true, "Right", "ArrowRight");
        Add(0x28, true, "Down", "ArrowDown");
        Add(0x2C, true, "PrintScreen", "PrtSc", "PrintScr");
        Add(0x13, false, "Pause");
        Add(0xBA, false, ";", "Semicolon");
        Add(0xBB, false, "=", "Equals", "Plus");
        Add(0xBC, false, ",", "Comma");
        Add(0xBD, false, "-", "Minus");
        Add(0xBE, false, ".", "Period", "Dot");
        Add(0xBF, false, "/", "Slash");
        Add(0xC0, false, "`", "Backquote", "Grave");
        Add(0xDB, false, "[", "LeftBracket");
        Add(0xDC, false, "\\", "Backslash");
        Add(0xDD, false, "]", "RightBracket");
        Add(0xDE, false, "'", "Quote");
        return d;
    }

    public static bool TryParse(string? text, out KeyCombo? combo, out string error)
    {
        combo = null;
        error = "";
        if (string.IsNullOrWhiteSpace(text)) { error = "Shortcut is empty"; return false; }
        var raw = text.Trim();
        if (raw.Length > 64) { error = "Shortcut is too long"; return false; }
        var tokens = raw.Split('+').Select(t => t.Trim()).ToList();
        // "Ctrl++" means the plus key: the split leaves two empty tokens at the end.
        if (tokens.Count >= 2 && tokens[^1] == "" && tokens[^2] == "") { tokens.RemoveRange(tokens.Count - 2, 2); tokens.Add("Plus"); }
        if (tokens.Any(t => t == "")) { error = "Shortcut has an empty part"; return false; }

        var mods = Modifiers.None;
        string? keyToken = null;
        foreach (var t in tokens)
        {
            var m = t.ToLowerInvariant() switch
            {
                "ctrl" or "control" => Modifiers.Ctrl,
                "alt" => Modifiers.Alt,
                "shift" => Modifiers.Shift,
                "win" or "windows" or "meta" or "super" => Modifiers.Win,
                _ => Modifiers.None,
            };
            if (m != Modifiers.None)
            {
                if (mods.HasFlag(m)) { error = $"{t} appears twice"; return false; }
                mods |= m;
            }
            else if (keyToken != null) { error = $"Only one main key is allowed (found '{keyToken}' and '{t}')"; return false; }
            else keyToken = t;
        }
        if (keyToken == null) { error = "Add a main key, such as M or F5"; return false; }
        if (!Keys.TryGetValue(keyToken, out var k)) { error = $"Unknown key '{keyToken}'"; return false; }
        if (mods.HasFlag(Modifiers.Ctrl) && mods.HasFlag(Modifiers.Alt) && k.vk == 0x2E)
        { error = "Ctrl+Alt+Delete is reserved by Windows and can't be sent"; return false; }
        if (mods.HasFlag(Modifiers.Win) && k.vk == 'L')
        { error = "Win+L (lock) is reserved by Windows and can't be sent"; return false; }
        combo = new KeyCombo(mods, k.name, k.vk, k.ext);
        return true;
    }
}
