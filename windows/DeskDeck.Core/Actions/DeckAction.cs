using System.Text.Json.Nodes;
using DeskDeck.Core.Protocol;

namespace DeskDeck.Core.Actions;

public enum MediaKey { PlayPause, Next, Previous, Stop, VolumeUp, VolumeDown, Mute }

public abstract record DeckAction;
public sealed record HotkeyAction(KeyCombo Combo) : DeckAction;
public sealed record LaunchAction(string AppId) : DeckAction;
public sealed record MediaAction(MediaKey Key) : DeckAction;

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
