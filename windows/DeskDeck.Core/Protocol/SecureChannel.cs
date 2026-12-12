using System.Buffers.Binary;
using System.Security.Cryptography;

namespace DeskDeck.Core.Protocol;

/// <summary>
/// AES-256-GCM record layer. Each record is [8-byte counter][ciphertext][16-byte tag].
/// Counters must arrive strictly in order, so a recorded frame can't be replayed or reordered.
/// Keys are fresh per connection (ephemeral ECDH), so frames from an old session are useless in a new one.
/// </summary>
public sealed class SecureChannel : IDisposable
{
    public const byte DirClientToServer = 1;
    public const byte DirServerToClient = 2;

    private readonly AesGcm _send, _recv;
    private readonly byte _sendDir, _recvDir;
    private ulong _sendCtr, _recvCtr;
    private readonly object _sendLock = new();

    public SecureChannel(byte[] sendKey, byte[] recvKey, byte sendDir, byte recvDir)
    {
        _send = new AesGcm(sendKey, 16);
        _recv = new AesGcm(recvKey, 16);
        _sendDir = sendDir;
        _recvDir = recvDir;
    }

    public static (SecureChannel server, byte[] c2s, byte[] s2c) ForServer(byte[] keys64)
    {
        var c2s = keys64[..32]; var s2c = keys64[32..64];
        return (new SecureChannel(s2c, c2s, DirServerToClient, DirClientToServer), c2s, s2c);
    }

    private static byte[] Nonce(byte dir, ulong ctr)
    {
        var n = new byte[12];
        n[0] = dir;
        BinaryPrimitives.WriteUInt64BigEndian(n.AsSpan(4), ctr);
        return n;
    }

    public byte[] Seal(byte[] plaintext)
    {
        lock (_sendLock)
        {
            ulong ctr = _sendCtr++;
            var outBuf = new byte[8 + plaintext.Length + 16];
            BinaryPrimitives.WriteUInt64BigEndian(outBuf, ctr);
            var aad = outBuf[..8];
            _send.Encrypt(Nonce(_sendDir, ctr), plaintext, outBuf.AsSpan(8, plaintext.Length), outBuf.AsSpan(8 + plaintext.Length, 16), aad);
            return outBuf;
        }
    }

    public byte[] Open(byte[] record)
    {
        if (record.Length < 24) throw new ProtocolException("bad_record", "Record too short");
        ulong ctr = BinaryPrimitives.ReadUInt64BigEndian(record);
        if (ctr != _recvCtr) throw new ProtocolException("replay", "Out-of-order or replayed record");
        var pt = new byte[record.Length - 24];
        try
        {
            _recv.Decrypt(Nonce(_recvDir, ctr), record.AsSpan(8, pt.Length), record.AsSpan(record.Length - 16), pt, record.AsSpan(0, 8));
        }
        catch (CryptographicException)
        {
            throw new ProtocolException("bad_record", "Record failed authentication");
        }
        _recvCtr++;
        return pt;
    }

    /// <summary>Seals into <paramref name="dest"/> (needs plain.Length + 24 bytes). Returns the record length. No allocation.</summary>
    public int Seal(ReadOnlySpan<byte> plain, Span<byte> dest)
    {
        lock (_sendLock)
        {
            ulong ctr = _sendCtr++;
            BinaryPrimitives.WriteUInt64BigEndian(dest, ctr);
            Span<byte> nonce = stackalloc byte[12];
            nonce.Clear();
            nonce[0] = _sendDir;
            BinaryPrimitives.WriteUInt64BigEndian(nonce[4..], ctr);
            _send.Encrypt(nonce, plain, dest.Slice(8, plain.Length), dest.Slice(8 + plain.Length, 16), dest[..8]);
            return 8 + plain.Length + 16;
        }
    }

    /// <summary>Opens a record into <paramref name="dest"/>. Returns the plaintext length. Same ordering rules as <see cref="Open(byte[])"/>.</summary>
    public int Open(ReadOnlySpan<byte> record, Span<byte> dest)
    {
        if (record.Length < 24) throw new ProtocolException("bad_record", "Record too short");
        ulong ctr = BinaryPrimitives.ReadUInt64BigEndian(record);
        if (ctr != _recvCtr) throw new ProtocolException("replay", "Out-of-order or replayed record");
        int n = record.Length - 24;
        Span<byte> nonce = stackalloc byte[12];
        nonce.Clear();
        nonce[0] = _recvDir;
        BinaryPrimitives.WriteUInt64BigEndian(nonce[4..], ctr);
        try { _recv.Decrypt(nonce, record.Slice(8, n), record[^16..], dest[..n], record[..8]); }
        catch (CryptographicException) { throw new ProtocolException("bad_record", "Record failed authentication"); }
        _recvCtr++;
        return n;
    }

    public void Dispose() { _send.Dispose(); _recv.Dispose(); }
}
