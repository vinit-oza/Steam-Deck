using System.Buffers.Binary;

namespace DeskDeck.Core.Protocol;

/// <summary>Length-prefixed frames: [4-byte big-endian length][payload]. Max 64 KiB.</summary>
public static class Framing
{
    public const int MaxFrame = 64 * 1024;

    public static async Task WriteAsync(Stream s, byte[] payload, CancellationToken ct)
    {
        if (payload.Length > MaxFrame) throw new ProtocolException("too_big", "Frame too large");
        var buf = new byte[4 + payload.Length];
        BinaryPrimitives.WriteInt32BigEndian(buf, payload.Length);
        Buffer.BlockCopy(payload, 0, buf, 4, payload.Length);
        await s.WriteAsync(buf, ct).ConfigureAwait(false);
        await s.FlushAsync(ct).ConfigureAwait(false);
    }

    public static async Task<byte[]> ReadAsync(Stream s, CancellationToken ct)
    {
        var hdr = new byte[4];
        await s.ReadExactlyAsync(hdr, ct).ConfigureAwait(false);
        int len = BinaryPrimitives.ReadInt32BigEndian(hdr);
        if (len < 0 || len > MaxFrame) throw new ProtocolException("too_big", "Frame length out of range");
        var payload = new byte[len];
        await s.ReadExactlyAsync(payload, ct).ConfigureAwait(false);
        return payload;
    }
}
