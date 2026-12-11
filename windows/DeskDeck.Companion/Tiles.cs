using System.Text.Json.Nodes;

namespace DeskDeck.Companion;

/// <summary>Read-only view of one phone tile, parsed from the layout JSON the phone sends.</summary>
internal sealed record TileInfo(string Id, string Label, string Icon, string ColorName, JsonObject? Action)
{
    public bool IsEmpty => Action == null;
    public string Kind => Action?["type"]?.GetValue<string>() ?? "";
    public Color Color => TileColors.Get(ColorName);

    public string Summary => Kind switch
    {
        "" => "",
        "pc_hotkey" => "PC · " + (Action?["combo"]?.GetValue<string>() ?? ""),
        "pc_url" => "PC · " + (Action?["url"]?.GetValue<string>() ?? "website"),
        "pc_launch" => "PC · start " + (Action?["appName"]?.GetValue<string>() ?? "app"),
        "pc_media" => "PC · media " + (Action?["key"]?.GetValue<string>() ?? "").ToLowerInvariant().Replace('_', ' '),
        "pc_mic" => "PC · mic mute",
        "phone_app" => "Phone · " + (Action?["appLabel"]?.GetValue<string>() ?? "app"),
        "phone_link" => "Phone · link",
        _ => Kind,
    };

    public static TileInfo From(JsonNode? n)
    {
        var o = n as JsonObject ?? [];
        string S(string k, string d) => (o[k] as JsonValue)?.TryGetValue<string>(out var v) == true ? v : d;
        return new TileInfo(S("id", Guid.NewGuid().ToString("N")[..8]), S("label", ""), S("icon", "apps"), S("color", "BLUE"), o["action"] as JsonObject);
    }

    public JsonObject ToJson() => new()
    {
        ["id"] = Id, ["label"] = Label, ["icon"] = Icon, ["color"] = ColorName,
        ["action"] = Action?.DeepClone(),
    };
}

/// <summary>The phone's layout: grid size and pages of tiles.</summary>
internal sealed record LayoutInfo(int Columns, int Rows, List<(string Name, List<TileInfo> Tiles)> Pages)
{
    public static LayoutInfo? From(JsonObject? o)
    {
        if (o == null) return null;
        int cols = 2, rows = 3;
        if (o["grid"] is JsonObject g)
        {
            cols = (g["columns"] as JsonValue)?.TryGetValue<int>(out var c) == true ? c : 2;
            rows = (g["rows"] as JsonValue)?.TryGetValue<int>(out var r) == true ? r : 3;
        }
        var pages = new List<(string, List<TileInfo>)>();
        if (o["pages"] is JsonArray arr)
        {
            int i = 0;
            foreach (var p in arr)
            {
                i++;
                var po = p as JsonObject;
                var name = (po?["name"] as JsonValue)?.TryGetValue<string>(out var n) == true && n.Length > 0 ? n : $"Page {i}";
                pages.Add((name, (po?["tiles"] as JsonArray ?? []).Select(TileInfo.From).ToList()));
            }
        }
        else if (o["tiles"] is JsonArray tiles)
        {
            pages.Add(("Page 1", tiles.Select(TileInfo.From).ToList()));
        }
        return new LayoutInfo(Math.Clamp(cols, 1, 6), Math.Clamp(rows, 1, 6), pages);
    }
}

internal static class TileColors
{
    public static readonly (string Name, Color Color)[] All =
    [
        ("BLUE", Color.FromArgb(59, 130, 246)), ("TEAL", Color.FromArgb(20, 184, 166)), ("GREEN", Color.FromArgb(34, 197, 94)),
        ("AMBER", Color.FromArgb(245, 158, 11)), ("ORANGE", Color.FromArgb(249, 115, 22)), ("ROSE", Color.FromArgb(244, 63, 94)),
        ("VIOLET", Color.FromArgb(139, 92, 246)), ("SLATE", Color.FromArgb(148, 163, 184)),
    ];

    public static Color Get(string name) => All.FirstOrDefault(c => c.Name == name).Color is { IsEmpty: false } col ? col : All[0].Color;
}

/// <summary>Phone icon keys and the closest Segoe MDL2 glyph for showing them on Windows.</summary>
internal static class IconGlyphs
{
    public static readonly (string Key, string Glyph)[] All =
    [
        ("apps", ""), ("web", ""), ("video", ""), ("tv", ""), ("headset", ""),
        ("play_pause", ""), ("pause", ""), ("skip_next", ""), ("skip_previous", ""), ("stop", ""),
        ("volume_up", ""), ("volume_down", ""), ("volume_off", ""), ("mic", ""), ("mic_off", ""),
        ("videocam", ""), ("videocam_off", ""), ("keyboard", ""), ("desktop", ""), ("computer", ""),
        ("terminal", ""), ("code", ""), ("mail", ""), ("chat", ""), ("call", ""),
        ("music", ""), ("camera", ""), ("photo", ""), ("calendar", ""), ("timer", ""),
        ("alarm", ""), ("cloud", ""), ("map", ""), ("search", ""), ("settings", ""),
        ("lock", ""), ("screenshot", ""), ("copy", ""), ("paste", ""), ("undo", ""),
        ("save", ""), ("light", ""), ("home", ""), ("star", ""), ("bolt", ""),
        ("game", ""), ("notes", ""),
    ];

    public static string For(string key) => All.FirstOrDefault(i => i.Key == key).Glyph ?? "";
}
