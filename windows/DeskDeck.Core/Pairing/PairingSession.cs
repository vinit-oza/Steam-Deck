using System.Security.Cryptography;
using System.Text;

namespace DeskDeck.Core.Pairing;

/// <summary>
/// One-time pairing code shown in the tray app. 10 Crockford base32 characters (50 bits),
/// expires after a few minutes, is consumed on first success and invalidated after 3 wrong attempts.
/// </summary>
public sealed class PairingManager
{
    public const string Alphabet = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    public const int MaxFailures = 3;
    private readonly object _lock = new();
    private readonly TimeProvider _time;
    private string? _code;
    private DateTimeOffset _expires;
    private int _failures;

    public PairingManager(TimeProvider? time = null) { _time = time ?? TimeProvider.System; }

    public TimeSpan Lifetime { get; set; } = TimeSpan.FromMinutes(3);

    public event Action? Changed;

    /// <summary>Starts a new pairing window and returns the display code (XXXXX-XXXXX).</summary>
    public string Start()
    {
        var sb = new StringBuilder(10);
        for (int i = 0; i < 10; i++) sb.Append(Alphabet[RandomNumberGenerator.GetInt32(Alphabet.Length)]);
        lock (_lock)
        {
            _code = sb.ToString();
            _expires = _time.GetUtcNow() + Lifetime;
            _failures = 0;
        }
        Changed?.Invoke();
        return Display(sb.ToString());
    }

    public void Cancel()
    {
        lock (_lock) _code = null;
        Changed?.Invoke();
    }

    public bool IsActive { get { lock (_lock) return ActiveCodeLocked() != null; } }

    public DateTimeOffset? ExpiresAt { get { lock (_lock) return ActiveCodeLocked() != null ? _expires : null; } }

    public string? DisplayCode { get { lock (_lock) { var c = ActiveCodeLocked(); return c == null ? null : Display(c); } } }

    private string? ActiveCodeLocked() => _code != null && _time.GetUtcNow() < _expires ? _code : null;

    /// <summary>Returns the normalized code if pairing is open, so the handshake can derive keys from it.</summary>
    public string? CurrentCode() { lock (_lock) return ActiveCodeLocked(); }

    public void Succeeded()
    {
        lock (_lock) _code = null;
        Changed?.Invoke();
    }

    /// <returns>true if the window is now closed because of too many failures.</returns>
    public bool Failed()
    {
        bool closed;
        lock (_lock)
        {
            _failures++;
            closed = _failures >= MaxFailures;
            if (closed) _code = null;
        }
        if (closed) Changed?.Invoke();
        return closed;
    }

    public static string Display(string code) => code.Length == 10 ? code[..5] + "-" + code[5..] : code;

    public static string Normalize(string input)
    {
        var sb = new StringBuilder();
        foreach (var ch in input.ToUpperInvariant())
        {
            char c = ch switch { 'O' => '0', 'I' or 'L' => '1', _ => ch };
            if (Alphabet.Contains(c)) sb.Append(c);
        }
        return sb.ToString();
    }
}
