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
    private readonly IStatsSource? _stats;
    private readonly TransferOptions _xfer;
    private readonly ConcurrentDictionary<string, Offer> _offers = new();
    private readonly ConcurrentDictionary<string, FileTransferSession> _sessions = new();
    private Task? _statsLoop;
    public static readonly TimeSpan StatsInterval = TimeSpan.FromSeconds(1.5);
    public static readonly TimeSpan OfferLifetime = TimeSpan.FromMinutes(2);
    /// <summary>Clipboard text larger than this (UTF-8) isn't synced; it wouldn't fit one control frame.</summary>
    public const int MaxClipboardBytes = 48 * 1024;

    private sealed record Offer(string DeviceId, string[] Paths, DateTimeOffset Expires);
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
        public volatile bool StatsOn;
        public volatile bool ClipOn;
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

    public DeckServer(IDeckStore store, IActionExecutor exec, PairingManager pairing, Action<string>? log = null, IPAddress? bind = null, int? port = null,
        IStatusSource? status = null, IStatsSource? stats = null, TransferOptions? transfers = null)
    {
        _stats = stats;
        _xfer = transfers ?? new TransferOptions();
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
    public event Action<string, bool, string?, string?>? EditResult;
    /// <summary>A phone with clipboard sync on sent its clipboard text: (deviceId, deviceName, text).</summary>
    public event Action<string, string, string>? ClipboardReceived;
    /// <summary>File transfer progress, both directions.</summary>
    public event Action<TransferUpdate>? TransferChanged;
    /// <summary>The last running transfer (or speed test) has ended: a good moment to give memory back.</summary>
    public event Action? TransfersIdle;
    /// <summary>True while any transfer or speed test is running.</summary>
    public bool TransfersRunning => !_sessions.IsEmpty;

    /// <summary>True when this connected phone has clipboard sync turned on.</summary>
    public bool ClipboardOn(string deviceId) => _conns.TryGetValue(deviceId, out var c) && c.ClipOn;

    /// <summary>True when at least one connected phone has clipboard sync turned on.</summary>
    public bool AnyClipboardSubscribers => _conns.Values.Any(c => c.ClipOn);

    /// <summary>Sends PC clipboard text to every connected phone that turned clipboard sync on. Returns how many got it.</summary>
    public async Task<int> SendClipboardAsync(string text)
    {
        if (string.IsNullOrEmpty(text) || System.Text.Encoding.UTF8.GetByteCount(text) > MaxClipboardBytes) return 0;
        int n = 0;
        foreach (var c in _conns.Values.Where(c => c.ClipOn))
        {
            await SendAsync(c, new JsonObject { ["t"] = "clip", ["text"] = text }).ConfigureAwait(false);
            n++;
        }
        return n;
    }

    /// <summary>
    /// Offers files to a connected phone. The phone fetches them over its own authenticated connection
    /// (the phone never listens for connections). Returns the transfer id, or null with a reason.
    /// </summary>
    public string? OfferFiles(string deviceId, IReadOnlyList<string> paths, out string? error)
    {
        error = null;
        if (!_conns.TryGetValue(deviceId, out var c)) { error = "That phone isn't connected."; return null; }
        var files = paths.Where(File.Exists).Select(p => new FileInfo(p)).ToList();
        if (files.Count == 0) { error = "No files to send (folders aren't supported yet)."; return null; }
        var id = Guid.NewGuid().ToString("N")[..12];
        foreach (var o in _offers.Where(o => o.Value.Expires < DateTimeOffset.UtcNow).ToList()) _offers.TryRemove(o.Key, out _);
        _offers[id] = new Offer(deviceId, files.Select(f => f.FullName).ToArray(), DateTimeOffset.UtcNow + OfferLifetime);
        var arr = new JsonArray();
        foreach (var f in files) arr.Add(new JsonObject { ["name"] = f.Name, ["size"] = f.Length });
        _ = SendAsync(c, new JsonObject { ["t"] = "file_offer", ["id"] = id, ["files"] = arr, ["total"] = files.Sum(f => f.Length) });
        TransferChanged?.Invoke(new TransferUpdate(deviceId, c.Name, id, false, files[0].Name, 0, files.Count, 0, files.Sum(f => f.Length), 0, "running", "Waiting for the phone…", null));
        return id;
    }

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

    /// <summary>
    /// Asks a connected phone to swap two tiles (drag and drop in the window). The ids are what the window showed;
    /// the phone refuses the move if its tiles changed in the meantime. It answers like a tile edit.
    /// </summary>
    public async Task<bool> SendTileMoveAsync(string deviceId, int fromPage, int fromIndex, string? fromId, int toPage, int toIndex, string? toId)
    {
        if (!_conns.TryGetValue(deviceId, out var c)) return false;
        await SendAsync(c, new JsonObject
        {
            ["t"] = "move_tile",
            ["from"] = new JsonObject { ["page"] = fromPage, ["index"] = fromIndex, ["id"] = fromId },
            ["to"] = new JsonObject { ["page"] = toPage, ["index"] = toIndex, ["id"] = toId },
        }).ConfigureAwait(false);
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
        if (_stats != null) _statsLoop = Task.Run(StatsLoopAsync);
    }

    /// <summary>PC stats are only measured while a phone shows its stats page.</summary>
    private async Task StatsLoopAsync()
    {
        using var timer = new PeriodicTimer(StatsInterval);
        try
        {
            while (await timer.WaitForNextTickAsync(_stop.Token).ConfigureAwait(false))
            {
                var subs = _conns.Values.Where(c => c.StatsOn).ToList();
                if (subs.Count == 0) continue;
                JsonObject snap;
                try { snap = _stats!.Snapshot(); } catch (Exception e) { _log("Stats failed: " + e.Message); continue; }
                snap["t"] = "stats";
                foreach (var c in subs) await SendAsync(c, (JsonObject)snap.DeepClone()).ConfigureAwait(false);
            }
        }
        catch (OperationCanceledException) { }
    }

    private static bool Bool(JsonObject m, string key) => (m[key] as JsonValue)?.TryGetValue<bool>(out var b) == true && b;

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
                case "xfer_hello": await XferAsync(stream, first, hello, remote, hs).ConfigureAwait(false); break;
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

    /// <summary>Proves both sides know the pairing secret and returns the device plus fresh 64-byte session keys for <paramref name="info"/>.</summary>
    private async Task<(PairedDevice dev, byte[] keys)> AuthenticateAsync(Stream stream, byte[] first, JsonObject hello, CancellationTokenSource hs, string info)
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

        return (dev, DdCrypto.Hkdf(z, dev.Psk, DdCrypto.Concat(DdCrypto.Utf8(info), th), 64));
    }

    /// <summary>
    /// File-transfer connections. Each one authenticates exactly like a session and is only accepted while the
    /// same phone also has its normal connection open, so revoking the phone stops transfers. A transfer can use
    /// several of them ("lanes"): the first gets an id, the others join it with that id and the same pairing.
    /// </summary>
    private async Task XferAsync(Stream stream, byte[] first, JsonObject hello, string remote, CancellationTokenSource hs)
    {
        var (dev, keys) = await AuthenticateAsync(stream, first, hello, hs, "deskdeck-xfer-v1").ConfigureAwait(false);
        var (chan, _, _) = SecureChannel.ForServer(keys);
        using var _c = chan;
        using var lane = new XferLane(stream, chan);
        try
        {
            if (!_conns.TryGetValue(dev.Id, out var ctl)) throw new ProtocolException("not_connected", "Connect the phone to this PC first.");
            if (Int(hello, "xv") < 2) throw new ProtocolException("update", "Update DeskDeck on the phone to 1.6 or newer to transfer files with this PC.");
            using var life = CancellationTokenSource.CreateLinkedTokenSource(_stop.Token, ctl.Cts.Token);
            var dir = Msg.OptStr(hello, "dir");
            int lanes = Math.Clamp(Int(hello, "lanes"), 1, FileTransferSession.MaxLanes);
            switch (dir)
            {
                case "lane":
                {
                    var sid = Msg.OptStr(hello, "xfer") ?? "";
                    if (!_sessions.TryGetValue(sid, out var s) || s.DeviceId != dev.Id || !s.TryAddLane(Int(hello, "lane"), lane))
                        throw new ProtocolException("no_xfer", "That transfer isn't waiting for more connections.");
                    await lane.WriteJsonAsync(new JsonObject { ["t"] = "lane_ready" }, life.Token).ConfigureAwait(false);
                    await s.Finished.WaitAsync(life.Token).ConfigureAwait(false);
                    break;
                }
                case "up":
                {
                    var into = _xfer.IncomingDir ?? throw new ProtocolException("no_receive", "This PC isn't set up to receive files.");
                    var id = Guid.NewGuid().ToString("N")[..12];
                    var s = new FileTransferSession(id, true, dev.Id, dev.Name, lanes, lane, Report, life.Token);
                    _sessions[id] = s;
                    try
                    {
                        await lane.WriteJsonAsync(new JsonObject { ["t"] = "xfer_ready", ["id"] = id, ["xv"] = 2, ["lanes"] = s.LaneCount }, life.Token).ConfigureAwait(false);
                        var saved = await s.ReceiveAsync(new DirectorySink(into, _xfer.MinFreeBytes)).ConfigureAwait(false);
                        _log($"Received {saved.Count} file(s) from {dev.Name}");
                    }
                    finally { EndSession(id); }
                    break;
                }
                case "down":
                {
                    var offerId = Msg.OptStr(hello, "offer") ?? "";
                    if (!_offers.TryRemove(offerId, out var offer) || offer.DeviceId != dev.Id || offer.Expires < DateTimeOffset.UtcNow)
                        throw new ProtocolException("no_offer", "Those files are no longer offered. Send them again from the PC.");
                    var s = new FileTransferSession(offerId, false, dev.Id, dev.Name, lanes, lane, Report, life.Token);
                    _sessions[offerId] = s;
                    try
                    {
                        List<OutgoingFile> files;
                        try
                        {
                            files = offer.Paths.Select(p => new FileInfo(p)).Select(f => new OutgoingFile(f.Name, f.Length,
                                () => new FileStream(f.FullName, FileMode.Open, FileAccess.Read, FileShare.Read, 0, FileOptions.SequentialScan | FileOptions.Asynchronous))).ToList();
                        }
                        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
                        {
                            Report(new TransferUpdate(dev.Id, dev.Name, offerId, false, "", 0, offer.Paths.Length, 0, 0, 0, "failed", "A file was moved or deleted before sending.", null));
                            throw new ProtocolException("file_missing", "A file was moved or deleted on the PC.");
                        }
                        await lane.WriteJsonAsync(new JsonObject { ["t"] = "xfer_ready", ["id"] = offerId, ["xv"] = 2, ["lanes"] = s.LaneCount }, life.Token).ConfigureAwait(false);
                        // The phone opens its other lanes, then says which ones are up.
                        JsonObject start;
                        try
                        {
                            if (await lane.ReadIdleAsync(life.Token).ConfigureAwait(false) != XferLane.KindJson) throw new ProtocolException("bad_msg", "Expected start");
                            start = lane.LastJson();
                            if (Msg.OptStr(start, "t") != "start") throw new ProtocolException("bad_msg", "Expected start");
                        }
                        catch (Exception e)
                        {
                            Report(new TransferUpdate(dev.Id, dev.Name, offerId, false, files[0].Name, 0, files.Count, 0, files.Sum(f => f.Size), 0, "failed", "The phone didn't start the transfer.", null));
                            if (e is ProtocolException) throw;
                            return;
                        }
                        var want = (start["lanes"] as JsonArray)?.Select(n => (n as JsonValue)?.TryGetValue<int>(out var i) == true ? i : -1).ToArray() ?? [0];
                        await s.SendAsync(files, want).ConfigureAwait(false);
                    }
                    finally { EndSession(offerId); }
                    break;
                }
                case "test_up":
                case "test_down":
                {
                    // Speed test: generated data that nobody saves, so it measures only the network and encryption.
                    // It isn't listed as a transfer; the phone stops it after a few seconds.
                    var id = Guid.NewGuid().ToString("N")[..12];
                    var up = dir == "test_up";
                    var s = new FileTransferSession(id, up, dev.Id, dev.Name, lanes, lane, _ => { }, life.Token);
                    _sessions[id] = s;
                    try
                    {
                        await lane.WriteJsonAsync(new JsonObject { ["t"] = "xfer_ready", ["id"] = id, ["xv"] = 2, ["lanes"] = s.LaneCount, ["test"] = true }, life.Token).ConfigureAwait(false);
                        if (up) { await s.ReceiveAsync(new DiscardSink()).ConfigureAwait(false); break; }
                        long size = Math.Clamp(Long(hello, "size"), 1, MaxSpeedTestBytes);
                        var kind = await lane.ReadIdleAsync(life.Token).ConfigureAwait(false);
                        var start = kind == XferLane.KindJson ? lane.LastJson() : null;
                        if (start == null || Msg.OptStr(start, "t") != "start") throw new ProtocolException("bad_msg", "Expected start");
                        var want = (start["lanes"] as JsonArray)?.Select(n => (n as JsonValue)?.TryGetValue<int>(out var i) == true ? i : -1).ToArray() ?? [0];
                        await s.SendAsync([new OutgoingFile("speed-test", size, () => new PatternStream(size))], want).ConfigureAwait(false);
                    }
                    finally { EndSession(id); }
                    break;
                }
                default: throw new ProtocolException("bad_msg", "Unknown transfer direction");
            }
        }
        catch (ProtocolException e)
        {
            _log($"File transfer with {dev.Name} refused: {e.Message}");
            try { await lane.WriteJsonAsync(Msg.Error(e.Code, e.Message), CancellationToken.None).WaitAsync(TimeSpan.FromSeconds(2)).ConfigureAwait(false); } catch { }
        }
    }

    private void Report(TransferUpdate u) => TransferChanged?.Invoke(u);

    private void EndSession(string id)
    {
        _sessions.TryRemove(id, out _);
        if (_sessions.IsEmpty) TransfersIdle?.Invoke();
    }

    private static int Int(JsonObject m, string key) => (m[key] as JsonValue)?.TryGetValue<int>(out var i) == true ? i : 0;
    private static long Long(JsonObject m, string key) => (m[key] as JsonValue)?.TryGetValue<long>(out var i) == true ? i : 0;

    /// <summary>Most a phone may ask for in one speed test run (it normally stops after a few seconds).</summary>
    public const long MaxSpeedTestBytes = 4L << 30;

    /// <summary>Pause, resume or cancel a transfer shown in the PC app. <paramref name="op"/>: "pause", "resume" or "cancel".</summary>
    public bool ControlTransfer(string id, string op)
    {
        if (op == "cancel" && _offers.TryRemove(id, out var offer))
        {
            var name = _conns.TryGetValue(offer.DeviceId, out var c) ? c.Name : "Phone";
            Report(new TransferUpdate(offer.DeviceId, name, id, false, Path.GetFileName(offer.Paths[0]), 0, offer.Paths.Length, 0, 0, 0, "cancelled", "Cancelled on the PC", null));
            return true;
        }
        if (!_sessions.TryGetValue(id, out var s)) return false;
        return op switch { "pause" => s.Pause(), "resume" => s.Resume(), "cancel" => s.Cancel(), _ => false };
    }

    private async Task SessionAsync(Stream stream, byte[] first, JsonObject hello, string remote, CancellationTokenSource hs)
    {
        var (dev, keys) = await AuthenticateAsync(stream, first, hello, hs, "deskdeck-session-v1").ConfigureAwait(false);
        var deviceId = dev.Id;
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
                    EditResult?.Invoke(c.DeviceId, ok, Msg.OptStr(m, "error"), Msg.OptStr(m, "op"));
                    break;
                case "stats_sub":
                    c.StatsOn = Bool(m, "on") && _stats != null;
                    if (c.StatsOn)
                    {
                        try
                        {
                            var snap = _stats!.Snapshot(); snap["t"] = "stats";
                            await SendAsync(c, snap).ConfigureAwait(false);
                        }
                        catch (Exception e) when (e is not OperationCanceledException) { _log("Stats failed: " + e.Message); }
                    }
                    break;
                case "clip_sync":
                    c.ClipOn = Bool(m, "on");
                    _log($"{c.Name}: clipboard sync {(c.ClipOn ? "on" : "off")}");
                    break;
                case "clip":
                    var text = Msg.OptStr(m, "text");
                    if (c.ClipOn && !string.IsNullOrEmpty(text) && System.Text.Encoding.UTF8.GetByteCount(text) <= MaxClipboardBytes)
                        ClipboardReceived?.Invoke(c.DeviceId, c.Name, text);
                    break;
                case "clip_once":
                    // Text the user explicitly shared from the phone's share menu: one-off, sync doesn't need to be on.
                    var shared = Msg.OptStr(m, "text");
                    if (!string.IsNullOrEmpty(shared) && System.Text.Encoding.UTF8.GetByteCount(shared) <= MaxClipboardBytes)
                        ClipboardReceived?.Invoke(c.DeviceId, c.Name, shared);
                    break;
                case "file_offer_declined":
                    var oid = Msg.OptStr(m, "id");
                    if (oid != null && _offers.TryRemove(oid, out _))
                        TransferChanged?.Invoke(new TransferUpdate(c.DeviceId, c.Name, oid, false, "", 0, 0, 0, 0, 0, "failed", Msg.OptStr(m, "reason") ?? "The phone declined the files.", null));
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
        bool quiet = false;
        if (!_recent.GetOrAdd(c.DeviceId, _ => new RecentIds()).Add(id))
        {
            res = new ActionResult("duplicate", "Already handled; not repeated");
        }
        else
        {
            try
            {
                var action = ActionParser.Parse(m["action"] as JsonObject ?? throw new ProtocolException("bad_msg", "Missing action"));
                // Sliders send many small steps; logging each one would flood the activity list.
                quiet = action is VolumeSetAction or BrightnessSetAction or SeekAction;
                lock (_execLock) res = _exec.Execute(action);
            }
            catch (ProtocolException e) { res = ActionResult.Failed(e.Message); }
            catch (Exception e) { res = ActionResult.Failed("PC error: " + e.Message); }
        }
        if (!quiet || res.Status != "sent") _log($"{c.Name}: {res.Status} - {res.Detail}");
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
