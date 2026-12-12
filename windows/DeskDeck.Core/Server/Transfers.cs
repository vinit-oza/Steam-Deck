using System.Buffers;
using System.Buffers.Binary;
using System.Text;
using System.Text.Json.Nodes;
using DeskDeck.Core.Protocol;

namespace DeskDeck.Core.Server;

/// <summary>Progress of one batch of files between the PC and a phone.</summary>
/// <param name="State">"running", "done" or "failed".</param>
public sealed record TransferUpdate(
    string DeviceId, string DeviceName, string Id, bool Incoming, string Name, int Index, int Count,
    long Bytes, long Total, double BytesPerSecond, string State, string? Detail, string? SavedPath);

public sealed class TransferOptions
{
    /// <summary>Where files from phones are saved. Null turns receiving off.</summary>
    public string? IncomingDir { get; init; }
    /// <summary>Refuse a file if it would leave less free space than this.</summary>
    public long MinFreeBytes { get; init; } = 200L * 1024 * 1024;
}

/// <summary>
/// Record stream used by the separate file-transfer connection. Same AES-GCM records as the control
/// channel, but up to 512 KiB of file data per record and pooled buffers, so a transfer of any size
/// uses about 2 MiB of memory. First plaintext byte: 1 = JSON message, 2 = file data.
/// </summary>
public sealed class XferStream : IDisposable
{
    public const int Chunk = 512 * 1024;
    public const int MaxRecord = Chunk + 1 + 24;
    public const byte KindJson = 1, KindData = 2;

    private readonly Stream _s;
    private readonly SecureChannel _chan;
    private readonly byte[] _in = ArrayPool<byte>.Shared.Rent(MaxRecord);
    private readonly byte[] _plainIn = ArrayPool<byte>.Shared.Rent(MaxRecord);
    private readonly byte[] _plainOut = ArrayPool<byte>.Shared.Rent(MaxRecord);
    private readonly byte[] _out = ArrayPool<byte>.Shared.Rent(MaxRecord + 4);

    public XferStream(Stream s, SecureChannel chan) { _s = s; _chan = chan; }

    /// <summary>Where to put file bytes before <see cref="WriteDataAsync"/>.</summary>
    public Memory<byte> DataBuffer => _plainOut.AsMemory(1, Chunk);

    /// <summary>Plaintext of the last record read (after the kind byte).</summary>
    public ReadOnlyMemory<byte> Last { get; private set; }

    public async Task<byte> ReadAsync(CancellationToken ct)
    {
        await _s.ReadExactlyAsync(_in.AsMemory(0, 4), ct).ConfigureAwait(false);
        int len = BinaryPrimitives.ReadInt32BigEndian(_in);
        if (len < 25 || len > MaxRecord) throw new ProtocolException("too_big", "Record length out of range");
        await _s.ReadExactlyAsync(_in.AsMemory(0, len), ct).ConfigureAwait(false);
        int n = _chan.Open(_in.AsSpan(0, len), _plainIn);
        Last = _plainIn.AsMemory(1, n - 1);
        return _plainIn[0];
    }

    public JsonObject LastJson() => Msg.Parse(Last.ToArray());

    public Task WriteJsonAsync(JsonObject o, CancellationToken ct)
    {
        var b = Msg.Bytes(o);
        if (b.Length > Chunk) throw new ProtocolException("too_big", "Message too large");
        _plainOut[0] = KindJson;
        b.CopyTo(_plainOut, 1);
        return SendAsync(1 + b.Length, ct);
    }

    /// <summary>Sends the first <paramref name="n"/> bytes of <see cref="DataBuffer"/>.</summary>
    public Task WriteDataAsync(int n, CancellationToken ct)
    {
        _plainOut[0] = KindData;
        return SendAsync(1 + n, ct);
    }

    private async Task SendAsync(int plainLen, CancellationToken ct)
    {
        int len = _chan.Seal(_plainOut.AsSpan(0, plainLen), _out.AsSpan(4));
        BinaryPrimitives.WriteInt32BigEndian(_out, len);
        await _s.WriteAsync(_out.AsMemory(0, 4 + len), ct).ConfigureAwait(false);
    }

    public Task FlushAsync(CancellationToken ct) => _s.FlushAsync(ct);

    public void Dispose()
    {
        ArrayPool<byte>.Shared.Return(_in);
        ArrayPool<byte>.Shared.Return(_plainIn);
        ArrayPool<byte>.Shared.Return(_plainOut);
        ArrayPool<byte>.Shared.Return(_out);
    }
}

public static class SafeNames
{
    private static readonly HashSet<string> Reserved = new(StringComparer.OrdinalIgnoreCase)
    {
        "CON", "PRN", "AUX", "NUL", "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
    };
    private static readonly char[] Bad = ['<', '>', ':', '"', '/', '\\', '|', '?', '*'];

    /// <summary>Turns a name sent by the phone into a plain file name: no folders, no device names, no odd characters.</summary>
    public static string Clean(string? name)
    {
        var raw = (name ?? "").Replace('\\', '/');
        raw = raw[(raw.LastIndexOf('/') + 1)..];
        var sb = new StringBuilder(raw.Length);
        foreach (var ch in raw) sb.Append(ch < 32 || Array.IndexOf(Bad, ch) >= 0 ? '_' : ch);
        var s = sb.ToString().Trim().TrimEnd('.', ' ').TrimStart('.');
        if (s.Length == 0) s = "file";
        var stem = Path.GetFileNameWithoutExtension(s);
        var ext = Path.GetExtension(s);
        if (Reserved.Contains(stem)) stem = "_" + stem;
        if (ext.Length > 20) ext = ext[..20];
        if (stem.Length > 120) stem = stem[..120];
        return stem + ext;
    }

    /// <summary>"name.ext", or "name (2).ext" etc. if that already exists.</summary>
    public static string Unique(string dir, string name)
    {
        var path = Path.Combine(dir, name);
        if (!File.Exists(path)) return path;
        var stem = Path.GetFileNameWithoutExtension(name);
        var ext = Path.GetExtension(name);
        for (int i = 2; i < 10_000; i++)
        {
            path = Path.Combine(dir, $"{stem} ({i}){ext}");
            if (!File.Exists(path)) return path;
        }
        return Path.Combine(dir, $"{stem} ({Guid.NewGuid():N}){ext}");
    }
}
