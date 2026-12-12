using System.Text.Json.Nodes;
using DeskDeck.Core.Protocol;

namespace DeskDeck.Core.Actions;

public enum MediaKey { PlayPause, Next, Previous, Stop, VolumeUp, VolumeDown, Mute }

public abstract record DeckAction;
public sealed record HotkeyAction(KeyCombo Combo) : DeckAction;
public sealed record LaunchAction(string AppId) : DeckAction;
public sealed record MediaAction(MediaKey Key) : DeckAction;
/// <summary>Opens an http(s) web address in the PC's default browser. Nothing else is accepted.</summary>
public sealed record OpenUrlAction(Uri Url) : DeckAction;
/// <summary>Toggles the Windows default microphone's mute (system-wide, not one app's hotkey).</summary>
public sealed record MicToggleAction : DeckAction;
/// <summary>Sets the PC's master (speaker) volume, 0.0–1.0.</summary>
public sealed record VolumeSetAction(float Level) : DeckAction;
/// <summary>Sets the screen brightness of the PC's displays that allow it, 0–100.</summary>
public sealed record BrightnessSetAction(int Percent) : DeckAction;
/// <summary>Jumps the current media to a position (seconds).</summary>
public sealed record SeekAction(double Seconds) : DeckAction;

/// <summary>
/// Outcome reported back to the phone. "sent" means Windows accepted the input; it does not mean the
/// target app acted on it. "started" means Windows started the process.
/// </summary>
public sealed record ActionResult(string Status, string Detail)
{
    public static ActionResult Sent(string d) => new("sent", d);
    public static ActionResult Started(string d) => new("started", d);
    public static ActionResult Blocked(string d) => new("blocked", d);
    public static ActionResult Failed(string d) => new("failed", d);
}

public interface IActionExecutor
{
    ActionResult Execute(DeckAction action);
}

public static class ActionParser
{
    public static readonly IReadOnlyDictionary<string, MediaKey> MediaNames = new Dictionary<string, MediaKey>
    {
        ["play_pause"] = MediaKey.PlayPause, ["next"] = MediaKey.Next, ["previous"] = MediaKey.Previous,
        ["stop"] = MediaKey.Stop, ["volume_up"] = MediaKey.VolumeUp, ["volume_down"] = MediaKey.VolumeDown, ["mute"] = MediaKey.Mute,
    };

    public static ushort MediaVk(MediaKey k) => k switch
    {
        MediaKey.PlayPause => 0xB3, MediaKey.Next => 0xB0, MediaKey.Previous => 0xB1, MediaKey.Stop => 0xB2,
        MediaKey.VolumeUp => 0xAF, MediaKey.VolumeDown => 0xAE, MediaKey.Mute => 0xAD, _ => 0,
    };

    private static double Num(JsonObject a, string k)
    {
        if (a[k] is JsonValue v && v.GetValueKind() == System.Text.Json.JsonValueKind.Number
            && double.TryParse(v.ToJsonString(), System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out var d)
            && double.IsFinite(d)) return d;
        throw new ProtocolException("bad_action", $"Missing number '{k}'");
    }

    public static DeckAction Parse(JsonObject a)
    {
        var kind = Msg.Str(a, "kind");
        switch (kind)
        {
            case "hotkey":
                if (!KeyCombo.TryParse(Msg.Str(a, "combo"), out var combo, out var err)) throw new ProtocolException("bad_action", err);
                return new HotkeyAction(combo!);
            case "launch":
                return new LaunchAction(Msg.Str(a, "appId"));
            case "media":
                var key = Msg.Str(a, "key");
                if (!MediaNames.TryGetValue(key, out var mk)) throw new ProtocolException("bad_action", $"Unknown media key '{key}'");
                return new MediaAction(mk);
            case "open_url":
                if (!UrlRules.TryNormalize(Msg.Str(a, "url"), out var uri, out var uerr)) throw new ProtocolException("bad_action", uerr);
                return new OpenUrlAction(uri!);
            case "mic":
                var mode = Msg.OptStr(a, "mode") ?? "toggle";
                if (mode != "toggle") throw new ProtocolException("bad_action", $"Unknown mic mode '{mode}'");
                return new MicToggleAction();
            case "volume":
                var level = Num(a, "level");
                if (level is < 0 or > 1) throw new ProtocolException("bad_action", "Volume must be between 0 and 1");
                return new VolumeSetAction((float)level);
            case "brightness":
                var pct = Num(a, "level");
                if (pct is < 0 or > 100) throw new ProtocolException("bad_action", "Brightness must be between 0 and 100");
                return new BrightnessSetAction((int)Math.Round(pct));
            case "seek":
                var pos = Num(a, "position");
                if (pos is < 0 or > 86_400) throw new ProtocolException("bad_action", "Bad position");
                return new SeekAction(pos);
            default:
                throw new ProtocolException("unsupported", $"This PC companion doesn't support '{kind}' actions");
        }
    }
}

/// <summary>Records actions instead of performing them. Used by tests and the Linux interop test host only.</summary>
public sealed class RecordingExecutor : IActionExecutor
{
    private readonly List<DeckAction> _log = [];
    public IReadOnlyList<DeckAction> Log { get { lock (_log) return _log.ToList(); } }
    public ActionResult Execute(DeckAction action)
    {
        lock (_log) _log.Add(action);
        return action switch
        {
            HotkeyAction h => ActionResult.Sent($"(test host) recorded {h.Combo}"),
            _ => ActionResult.Sent($"(test host) recorded {action}"),
        };
    }
}

public static class UrlRules
{
    /// <summary>Accepts "www.youtube.com" or "https://…"; only http and https, no credentials, max 2048 chars.</summary>
    public static bool TryNormalize(string? input, out Uri? uri, out string error)
    {
        uri = null; error = "";
        var raw = (input ?? "").Trim();
        if (raw.Length == 0) { error = "Web address is empty"; return false; }
        if (raw.Length > 2048) { error = "Web address is too long"; return false; }
        if (raw.Any(char.IsWhiteSpace) || raw.Any(char.IsControl)) { error = "Web addresses can't contain spaces"; return false; }
        if (!raw.Contains("://")) raw = "https://" + raw;
        if (!Uri.TryCreate(raw, UriKind.Absolute, out var u) || (u.Scheme != Uri.UriSchemeHttp && u.Scheme != Uri.UriSchemeHttps))
        { error = "Only http:// and https:// web addresses can be opened on the PC"; return false; }
        if (!string.IsNullOrEmpty(u.UserInfo)) { error = "Web addresses with a user name or password aren't allowed"; return false; }
        if (!u.Host.Contains('.') && u.Host != "localhost") { error = "That doesn't look like a web address"; return false; }
        uri = u;
        return true;
    }
}
