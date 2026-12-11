using System.Security.Cryptography;
using System.Text;

namespace DeskDeck.Core.Protocol;

/// <summary>Crypto primitives shared by pairing and session handshakes. P-256 ECDH, HKDF-SHA256, HMAC-SHA256.</summary>
public static class DdCrypto
{
    public static ECDiffieHellman NewEphemeral() => ECDiffieHellman.Create(ECCurve.NamedCurves.nistP256);

    public static byte[] PublicSpki(ECDiffieHellman key) => key.ExportSubjectPublicKeyInfo();

    public static byte[] Agree(ECDiffieHellman mine, byte[] peerSpki)
    {
        using var peer = ECDiffieHellman.Create();
        peer.ImportSubjectPublicKeyInfo(peerSpki, out int read);
        if (read != peerSpki.Length) throw new ProtocolException("bad_key", "Malformed public key");
        if (peer.KeySize != 256) throw new ProtocolException("bad_key", "Unexpected curve");
        try { return mine.DeriveRawSecretAgreement(peer.PublicKey); }
        catch (CryptographicException) { throw new ProtocolException("bad_key", "Key agreement failed"); }
    }

    public static byte[] Hkdf(byte[] ikm, byte[] salt, byte[] info, int length) =>
        HKDF.DeriveKey(HashAlgorithmName.SHA256, ikm, length, salt, info);

    public static byte[] Hmac(byte[] key, params byte[][] parts)
    {
        using var h = IncrementalHash.CreateHMAC(HashAlgorithmName.SHA256, key);
        foreach (var p in parts) h.AppendData(p);
        return h.GetHashAndReset();
    }

    public static byte[] Sha256(params byte[][] parts)
    {
        using var h = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        foreach (var p in parts) h.AppendData(p);
        return h.GetHashAndReset();
    }

    public static bool Equal(byte[] a, byte[] b) => CryptographicOperations.FixedTimeEquals(a, b);

    public static byte[] Utf8(string s) => Encoding.UTF8.GetBytes(s);

    public static byte[] Concat(params byte[][] parts)
    {
        var r = new byte[parts.Sum(p => p.Length)];
        int o = 0;
        foreach (var p in parts) { Buffer.BlockCopy(p, 0, r, o, p.Length); o += p.Length; }
        return r;
    }

    public static byte[] Random(int n) => RandomNumberGenerator.GetBytes(n);
}

public sealed class ProtocolException(string code, string message) : Exception(message)
{
    public string Code { get; } = code;
}
