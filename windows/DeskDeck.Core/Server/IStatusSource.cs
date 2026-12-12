using System.Text.Json.Nodes;

namespace DeskDeck.Core.Server;

/// <summary>Album art for the current media, as a small JPEG (kept well under the 64 KiB frame limit).</summary>
public sealed record Artwork(string Id, byte[] Jpeg);

/// <summary>
/// Live PC status shown on the phone: what's playing, volume, brightness and whether the microphone is muted.
/// Snapshot shape: {"media":{...}|null, "volume":{"level":0.4,"muted":false}|null, "brightness":{"level":70}|null,
/// "mic":{"muted":true}|null}.
/// </summary>
public interface IStatusSource
{
    event Action? Changed;
    JsonObject Snapshot();
    Artwork? Artwork();
}

/// <summary>A status source whose values are set directly. Used by tests and the interop host.</summary>
public sealed class ManualStatusSource : IStatusSource
{
    private readonly object _lock = new();
    private JsonObject _snap = new() { ["media"] = null, ["volume"] = null, ["brightness"] = null };
    private Artwork? _art;

    public event Action? Changed;

    public JsonObject Snapshot() { lock (_lock) return (JsonObject)_snap.DeepClone(); }
    public Artwork? Artwork() { lock (_lock) return _art; }

    public void Set(string key, JsonNode? value, Artwork? art = null)
    {
        lock (_lock)
        {
            _snap[key] = value?.DeepClone();
            if (art != null) _art = art;
        }
        Changed?.Invoke();
    }
}

/// <summary>
/// PC performance numbers for the phone's stats page. Only called while a phone shows that page.
/// Shape: {"cpu":{"name","load","threads","mhz"}, "ram":{"used","total"}, "gpus":[{"name","load","memUsed","memTotal"}],
/// "disks":[{"name","used","total"}], "net":{"down","up"} (bytes/s), "uptime" (s)}. Missing parts are left out.
/// </summary>
public interface IStatsSource
{
    JsonObject Snapshot();
}

/// <summary>Returns a fixed snapshot. Used by tests and the interop host.</summary>
public sealed class ManualStatsSource : IStatsSource
{
    private int _calls;
    public JsonObject Value { get; set; } = new();
    public int Calls => Volatile.Read(ref _calls);
    public JsonObject Snapshot() { Interlocked.Increment(ref _calls); return (JsonObject)Value.DeepClone(); }
}
