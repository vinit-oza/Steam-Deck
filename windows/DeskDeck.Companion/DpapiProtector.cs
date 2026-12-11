using System.Security.Cryptography;
using DeskDeck.Core.Storage;

namespace DeskDeck.Companion;

/// <summary>Encrypts pairing secrets with Windows DPAPI, readable only by the current Windows user.</summary>
internal sealed class DpapiProtector : ISecretProtector
{
    private static readonly byte[] Entropy = "DeskDeck.Companion.v1"u8.ToArray();
    public byte[] Protect(byte[] data) => ProtectedData.Protect(data, Entropy, DataProtectionScope.CurrentUser);
    public byte[] Unprotect(byte[] data) => ProtectedData.Unprotect(data, Entropy, DataProtectionScope.CurrentUser);
}
