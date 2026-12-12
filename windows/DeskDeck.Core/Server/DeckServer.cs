using System.Collections.Concurrent;
using System.Net;
using System.Net.Sockets;
using System.Text.Json.Nodes;
using DeskDeck.Core.Actions;
using DeskDeck.Core.Pairing;
using DeskDeck.Core.Protocol;
using DeskDeck.Core.Storage;

namespace DeskDeck.Core.Server;

public sealed record ConnectionInfo(string DeviceId, string DeviceName, string Remote, DateTimeOffset Since);

/// <summary>
/// LAN listener for paired phones. Every connection must either complete a pairing handshake while a
/// pairing code is open, or authenticate as an already-paired device. Nothing is executed before that.
/// </summary>
public sealed class DeckServer : IAsyncDisposable
{
    public static readonly TimeSpan HandshakeTimeout = TimeSpan.FromSeconds(10);
    public static readonly TimeSpan IdleTimeout = TimeSpan.FromSeconds(30);

    private readonly IDeckStore _store;
    private readonly IActionExecutor _exec;
    private readonly PairingManager _pairing;
    private readonly Action<string> _log;
    private readonly IPAddress _bind;
    private readonly int _port;
    private readonly CancellationTokenSource _stop = new();
    private readonly ConcurrentDictionary<string, Conn> _conns = new();
    private readonly ConcurrentDictionary<string, RecentIds> _recent = new();
    private readonly ConcurrentDictionary<IPAddress, Queue<DateTimeOffset>> _failures = new();
    private readonly object _execLock = new();
    private readonly IStatusSource? _status;
    private TcpListener? _listener;
    private Task? _acceptLoop;

    private sealed class Conn(string deviceId, string name, string remote, Stream stream, SecureChannel chan, CancellationTokenSource cts)
    {
        public string DeviceId { get; } = deviceId;
        public string Name { get; } = name;
        public string Remote { get; } = remote;
        public Stream Stream { get; } = stream;
        public SecureChannel Chan { get; } = chan;
        public CancellationTokenSource Cts { get; } = cts;
        public DateTimeOffset Since { get; } = DateTimeOffset.Now;
        public SemaphoreSlim WriteLock { get; } = new(1, 1);
        public JsonObject? Layout { get; set; }
        public string? SentArtId { get; set; }
    }

    private sealed class RecentIds
    {
        private readonly HashSet<string> _set = [];
        private readonly Queue<string> _order = new();
        public bool Add(string id)
        {
            lock (this)
            {
                if (!_set.Add(id)) return false;
                _order.Enqueue(id);
                if (_order.Count > 512) _set.Remove(_order.Dequeue());
                return true;
            }
        }
    }

    public DeckServer(IDeckStore store, IActionExecutor exec, PairingManager pairing, Action<string>? log = null, IPAddress? bind = null, int? port = null, IStatusSource? status = null)
    {
        _status = status;
        if (_status != null) _status.Changed += () => _ = BroadcastStatusAsync();
        _store = store;
        _exec = exec;
        _pairing = pairing;
        _log = log ?? (_ => { });
        _bind = bind ?? IPAddress.Any;
        _port = port ?? store.Port;
        _store.Changed += OnStoreChanged;
    }

    public event Action? ConnectionsChanged;
    public event Action<string, string>? DevicePaired;
    /// <summary>A connected phone sent its tile layout (deviceId).</summary>
    public event Action<string>? LayoutChanged;
    /// <summary>Reply to an edit sent from the PC: (deviceId, ok, error).</summary>
    public event Action<string, bool, string?>? EditResult;

    /// <summary>The latest tile layout the phone reported, or null if not connected / not reported yet.</summary>
    public JsonObject? GetLayout(string deviceId) =>
        _conns.TryGetValue(deviceId, out var c) ? c.Layout?.DeepClone() as JsonObject : null;

    /// <summary>Asks a connected phone to replace one tile. The phone validates it and answers with its new layout.</summary>
    public async Task<bool> SendTileEditAsync(string deviceId, int page, int index, JsonObject tile)
    {
        if (!_conns.TryGetValue(deviceId, out var c)) return false;
        await SendAsync(c, new JsonObject { ["t"] = "set_tile", ["page"] = page, ["index"] = index, ["tile"] = tile.DeepClone() }).ConfigureAwait(false);
        return true;
    }

    public int BoundPort => (_listener?.LocalEndpoint as IPEndPoint)?.Port ?? _port;

    public IReadOnlyList<ConnectionInfo> Connections =>
        _conns.Values.Select(c => new ConnectionInfo(c.DeviceId, c.Name, c.Remote, c.Since)).ToList();

    public void Start()
    {
        _listener = new TcpListener(_bind, _port);
        _listener.Start();
        _log($"Listening on port {BoundPort}");
        _acceptLoop = Task.Run(AcceptLoopAsync);
    }

    private async Task AcceptLoopAsync()
    {
        while (!_stop.IsCancellationRequested)
        {
            TcpClient client;
            try { client = await _listener!.AcceptTcpClientAsync(_stop.Token).ConfigureAwait(false); }
            catch (OperationCanceledException) { break; }
            catch (ObjectDisposedException) { break; }
            catch (SocketException) { continue; }
            _ = Task.Run(async () =>
            {
                using var c = client;
                c.NoDelay = true;
                var ep = c.Client.RemoteEndPoint as IPEndPoint;
                await HandleStreamAsync(c.GetStream(), ep?.ToString() ?? "?", ep?.Address).ConfigureAwait(false);
            });
        }
    }

    public void Disconnect(string deviceId)
    {
        if (_conns.TryGetValue(deviceId, out var c)) c.Cts.Cancel();
    }

    private void OnStoreChanged()
    {
        foreach (var c in _conns.Values)
        {
            if (_store.FindDevice(c.DeviceId) == null)
            {
                _log($"Pairing for {c.Name} revoked; closing its connection");
                c.Cts.Cancel();
            }
            else
            {
                _ = SendAsync(c, AppsMessage("apps"));
            }
        }
    }

    private JsonObject AppsMessage(string t)
    {
        var arr = new JsonArray();
        foreach (var a in _store.Apps) arr.Add(new JsonObject { ["id"] = a.Id, ["name"] = a.Name });
        return new JsonObject { ["t"] = t, ["pcName"] = _store.PcName, ["apps"] = arr };
    }

    private bool IsThrottled(IPAddress ip)
    {
        if (!_failures.TryGetValue(ip, out var q)) return false;
        lock (q)
        {
            while (q.Count > 0 && q.Peek() < DateTimeOffset.UtcNow.AddMinutes(-1)) q.Dequeue();
            return q.Count >= 10;
        }
    }

    private void RecordFailure(IPAddress ip)
    {
        var q = _failures.GetOrAdd(ip, _ => new Queue<DateTimeOffset>());
        lock (q) q.Enqueue(DateTimeOffset.UtcNow);
    }

    /// <summary>
    /// Runs the same authenticated protocol over any byte stream, e.g. a Bluetooth RFCOMM connection.
    /// The caller owns and disposes the stream.
    /// </summary>
    public Task AcceptStreamAsync(Stream stream, string remote) => HandleStreamAsync(stream, remote, null);

    private async Task HandleStreamAsync(Stream stream, string remote, IPAddress? ip)
    {
        if (ip != null && IsThrottled(ip)) return;
        using var hs = CancellationTokenSource.CreateLinkedTokenSource(_stop.Token);
        hs.CancelAfter(HandshakeTimeout);
        try
        {
            var first = await Framing.ReadAsync(stream, hs.Token).ConfigureAwait(false);
            var hello = Msg.Parse(first);
            var v = (hello["v"] as JsonValue)?.TryGetValue<int>(out var vi) == true ? vi : 0;
            if (v != Msg.Version) throw new ProtocolException("version", "Protocol version mismatch. Update the app and the PC companion.");
            switch (Msg.Str(hello, "t"))
            {
                case "pair_hello": await PairAsync(stream, first, hello, remote, hs.Token).ConfigureAwait(false); break;
                case "hello": await SessionAsync(stream, first, hello, remote, hs).ConfigureAwait(false); break;
                default: throw new ProtocolException("bad_msg", "Unexpected first message");
            }
        }
        catch (ProtocolException e)
        {
            _log($"Rejected {remote}: {e.Message}");
            if (ip != null) RecordFailure(ip);
            try { await Framing.WriteAsync(stream, Msg.Bytes(Msg.Error(e.Code, e.Message)), CancellationToken.None).WaitAsync(TimeSpan.FromSeconds(2)); } catch { }
        }
        catch (Exception e) when (e is IOException or OperationCanceledException or SocketException or EndOfStreamException or TimeoutException or ObjectDisposedException)
        {
            // client went away or timed out
        }
    }

    private async Task PairAsync(Stream stream, byte[] first, JsonObject hello, string remote, CancellationToken ct)
    {
        var code = _pairing.CurrentCode() ?? throw new ProtocolException("pairing_closed", "Pairing isn't open on this PC. Choose 'Pair a phone' in the tray app and try again.");
        var name = (Msg.OptStr(hello, "name") ?? "Phone").Trim();
        if (name.Length == 0) name = "Phone";
        if (name.Length > 60) name = name[..60];
        var peerEpk = Msg.B64(hello, "epk");
        if (Msg.B64(hello, "n").Length != 16) throw new ProtocolException("bad_msg", "Bad nonce");

        using var eph = DdCrypto.NewEphemeral();
        var reply = Msg.Bytes(new JsonObject
        {
            ["t"] = "pair_reply", ["v"] = Msg.Version, ["pcId"] = _store.PcId, ["pcName"] = _store.PcName,
            ["epk"] = Convert.ToBase64String(DdCrypto.PublicSpki(eph)), ["n"] = Convert.ToBase64String(DdCrypto.Random(16)),
        });
        await Framing.WriteAsync(stream, reply, ct).ConfigureAwait(false);
        var z = DdCrypto.Agree(eph, peerEpk);
        var th = DdCrypto.Sha256(first, reply);
        var okm = DdCrypto.Hkdf(z, DdCrypto.Utf8(code), DdCrypto.Concat(DdCrypto.Utf8("deskdeck-pair-v1"), th), 96);
        byte[] kc = okm[..32], ks = okm[32..64], psk = okm[64..96];

        var confirm = Msg.Parse(await Framing.ReadAsync(stream, ct).ConfigureAwait(false));
        if (Msg.Str(confirm, "t") != "pair_confirm") throw new ProtocolException("bad_msg", "Expected pair_confirm");
        if (!DdCrypto.Equal(Msg.B64(confirm, "mac"), DdCrypto.Hmac(kc, th)))
        {
            bool closed = _pairing.Failed();
            throw new ProtocolException("bad_code", closed ? "Wrong pairing code too many times. Start pairing again on the PC." : "Wrong pairing code.");
        }
        if (_pairing.CurrentCode() != code) throw new ProtocolException("pairing_closed", "The pairing code expired. Start pairing again on the PC.");
        _pairing.Succeeded();
        var deviceId = Guid.NewGuid().ToString("N");
        _store.AddDevice(new PairedDevice(deviceId, name, psk, DateTimeOffset.Now));
        await Framing.WriteAsync(stream, Msg.Bytes(new JsonObject
        {
            ["t"] = "pair_ok", ["deviceId"] = deviceId, ["mac"] = Convert.ToBase64String(DdCrypto.Hmac(ks, th)),
        }), ct).ConfigureAwait(false);
        _log($"Paired new phone '{name}' from {remote}");
        DevicePaired?.Invoke(deviceId, name);
    }

    private async Task SessionAsync(Stream stream, byte[] first, JsonObject hello, string remote, CancellationTokenSource hs)
    {
        var deviceId = Msg.Str(hello, "deviceId");
        var peerEpk = Msg.B64(hello, "epk");
        if (Msg.B64(hello, "n").Length != 16) throw new ProtocolException("bad_msg", "Bad nonce");
        var dev = _store.FindDevice(deviceId) ?? throw new ProtocolException("unknown_device", "This phone isn't paired with this PC anymore. Pair it again.");

        using var eph = DdCrypto.NewEphemeral();
        var reply = Msg.Bytes(new JsonObject
        {
            ["t"] = "hello_reply", ["v"] = Msg.Version, ["pcId"] = _store.PcId,
            ["epk"] = Convert.ToBase64String(DdCrypto.PublicSpki(eph)), ["n"] = Convert.ToBase64String(DdCrypto.Random(16)),
        });
        await Framing.WriteAsync(stream, reply, hs.Token).ConfigureAwait(false);
        var z = DdCrypto.Agree(eph, peerEpk);
        var th = DdCrypto.Sha256(first, reply);
        await Framing.WriteAsync(stream, Msg.Bytes(new JsonObject
        {
            ["t"] = "server_auth", ["mac"] = Convert.ToBase64String(DdCrypto.Hmac(dev.Psk, DdCrypto.Utf8("S"), th)),
        }), hs.Token).ConfigureAwait(false);
        var auth = Msg.Parse(await Framing.ReadAsync(stream, hs.Token).ConfigureAwait(false));
        if (Msg.Str(auth, "t") != "auth" || !DdCrypto.Equal(Msg.B64(auth, "mac"), DdCrypto.Hmac(dev.Psk, DdCrypto.Utf8("C"), th)))
            throw new ProtocolException("auth_failed", "Authentication failed. Forget this PC on the phone and pair again.");

        var keys = DdCrypto.Hkdf(z, dev.Psk, DdCrypto.Concat(DdCrypto.Utf8("deskdeck-session-v1"), th), 64);
        var (chan, _, _) = SecureChannel.ForServer(keys);
        using var connCts = CancellationTokenSource.CreateLinkedTokenSource(_stop.Token);
        var conn = new Conn(deviceId, dev.Name, remote, stream, chan, connCts);
        if (_conns.TryGetValue(deviceId, out var old)) old.Cts.Cancel();
        _conns[deviceId] = conn;
        if (_store.FindDevice(deviceId) == null) { _conns.TryRemove(deviceId, out _); return; }
        _log($"{dev.Name} connected from {remote}");
        ConnectionsChanged?.Invoke();
        try
        {
            await SendAsync(conn, AppsMessage("ready")).ConfigureAwait(false);
            await SendStatusAsync(conn).ConfigureAwait(false);
            await ReadLoopAsync(conn).ConfigureAwait(false);
        }
        finally
        {
            _conns.TryRemove(new KeyValuePair<string, Conn>(deviceId, conn));
            chan.Dispose();
            _log($"{dev.Name} disconnected");
            ConnectionsChanged?.Invoke();
        }
    }

    private async Task ReadLoopAsync(Conn c)
    {
        while (!c.Cts.IsCancellationRequested)
        {
            byte[] frame;
            using (var idle = CancellationTokenSource.CreateLinkedTokenSource(c.Cts.Token))
            {
                idle.CancelAfter(IdleTimeout);
                frame = await Framing.ReadAsync(c.Stream, idle.Token).ConfigureAwait(false);
            }
            var m = Msg.Parse(c.Chan.Open(frame));
            switch (Msg.OptStr(m, "t"))
            {
                case "ping":
                    await SendAsync(c, new JsonObject { ["t"] = "pong" }).ConfigureAwait(false);
                    break;
                case "list_apps":
                    await SendAsync(c, AppsMessage("apps")).ConfigureAwait(false);
                    break;
                case "cmd":
                    await HandleCommandAsync(c, m).ConfigureAwait(false);
                    break;
                case "unpair":
                    _log($"{c.Name} asked to forget this PC");
                    await SendAsync(c, new JsonObject { ["t"] = "unpaired" }).ConfigureAwait(false);
                    _store.RemoveDevice(c.DeviceId);
                    return;
                case "layout":
                    if (m["layout"] is JsonObject lay) { c.Layout = lay; LayoutChanged?.Invoke(c.DeviceId); }
                    break;
                case "set_tile_result":
                    var ok = (m["ok"] as JsonValue)?.TryGetValue<bool>(out var b) == true && b;
                    EditResult?.Invoke(c.DeviceId, ok, Msg.OptStr(m, "error"));
                    break;
                case "bye":
                    return;
                default:
                    break; // ignore unknown messages from newer phones
            }
        }
    }

    /// <summary>Sends live PC status (media, volume, brightness) to every connected phone.</summary>
    private async Task BroadcastStatusAsync()
    {
        foreach (var c in _conns.Values)
        {
            try { await SendStatusAsync(c).ConfigureAwait(false); }
            catch (Exception) { /* that connection is closing */ }
        }
    }

    private async Task SendStatusAsync(Conn c)
    {
        if (_status == null) return;
        var snap = _status.Snapshot();
        var art = _status.Artwork();
        // Artwork is sent once per track, separately, so frequent status updates stay small.
        if (art is { } a && a.Id != c.SentArtId)
        {
            await SendAsync(c, new JsonObject { ["t"] = "art", ["id"] = a.Id, ["jpeg"] = Convert.ToBase64String(a.Jpeg) }).ConfigureAwait(false);
            c.SentArtId = a.Id;
        }
        snap["t"] = "status";
        await SendAsync(c, snap).ConfigureAwait(false);
    }

    private async Task HandleCommandAsync(Conn c, JsonObject m)
    {
        var id = Msg.Str(m, "id");
        if (id.Length is 0 or > 64) throw new ProtocolException("bad_msg", "Bad command id");
        ActionResult res;
        if (!_recent.GetOrAdd(c.DeviceId, _ => new RecentIds()).Add(id))
        {
            res = new ActionResult("duplicate", "Already handled; not repeated");
        }
        else
        {
            try
            {
                var action = ActionParser.Parse(m["action"] as JsonObject ?? throw new ProtocolException("bad_msg", "Missing action"));
                lock (_execLock) res = _exec.Execute(action);
            }
            catch (ProtocolException e) { res = ActionResult.Failed(e.Message); }
            catch (Exception e) { res = ActionResult.Failed("PC error: " + e.Message); }
        }
        _log($"{c.Name}: {res.Status} - {res.Detail}");
        await SendAsync(c, new JsonObject { ["t"] = "result", ["id"] = id, ["status"] = res.Status, ["detail"] = res.Detail }).ConfigureAwait(false);
    }

    private async Task SendAsync(Conn c, JsonObject msg)
    {
        try
        {
            await c.WriteLock.WaitAsync(c.Cts.Token).ConfigureAwait(false);
            try { await Framing.WriteAsync(c.Stream, c.Chan.Seal(Msg.Bytes(msg)), c.Cts.Token).ConfigureAwait(false); }
            finally { c.WriteLock.Release(); }
        }
        catch (Exception e) when (e is IOException or OperationCanceledException or ObjectDisposedException)
        {
            c.Cts.Cancel();
        }
    }

    public async ValueTask DisposeAsync()
    {
        _store.Changed -= OnStoreChanged;
        _stop.Cancel();
        _listener?.Stop();
        if (_acceptLoop != null) await _acceptLoop.ConfigureAwait(false);
        foreach (var c in _conns.Values) c.Cts.Cancel();
    }
}
