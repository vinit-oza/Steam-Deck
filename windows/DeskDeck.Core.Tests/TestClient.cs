using System.Net.Sockets;
using DeskDeck.Core.Server;
using System.Text.Json.Nodes;
using DeskDeck.Core.Pairing;
using DeskDeck.Core.Protocol;

namespace DeskDeck.Core.Tests;

/// <summary>Reference client used to exercise the server the same way the Android app does.</summary>
public sealed class TestClient : IDisposable
{
    private readonly TcpClient _tcp = new();
    private NetworkStream _s = null!;
    private SecureChannel? _chan;
    private static readonly CancellationToken Ct = new CancellationTokenSource(TimeSpan.FromSeconds(20)).Token;

    public static async Task<TestClient> ConnectAsync(int port)
    {
        var c = new TestClient();
        await c._tcp.ConnectAsync("127.0.0.1", port);
        c._s = c._tcp.GetStream();
        return c;
    }

    public async Task<JsonObject> ReadPlainAsync() => Msg.Parse(await Framing.ReadAsync(_s, Ct));

    public async Task<(string? deviceId, byte[]? psk, JsonObject last)> PairAsync(string code, string name = "Test phone")
    {
        using var eph = DdCrypto.NewEphemeral();
        var hello = Msg.Bytes(new JsonObject { ["t"] = "pair_hello", ["v"] = 1, ["name"] = name, ["epk"] = Convert.ToBase64String(DdCrypto.PublicSpki(eph)), ["n"] = Convert.ToBase64String(DdCrypto.Random(16)) });
        await Framing.WriteAsync(_s, hello, Ct);
        var replyBytes = await Framing.ReadAsync(_s, Ct);
        var reply = Msg.Parse(replyBytes);
        if (Msg.Str(reply, "t") != "pair_reply") return (null, null, reply);
        var z = DdCrypto.Agree(eph, Msg.B64(reply, "epk"));
        var th = DdCrypto.Sha256(hello, replyBytes);
        var okm = DdCrypto.Hkdf(z, DdCrypto.Utf8(PairingManager.Normalize(code)), DdCrypto.Concat(DdCrypto.Utf8("deskdeck-pair-v1"), th), 96);
        await Framing.WriteAsync(_s, Msg.Bytes(new JsonObject { ["t"] = "pair_confirm", ["mac"] = Convert.ToBase64String(DdCrypto.Hmac(okm[..32], th)) }), Ct);
        var ok = Msg.Parse(await Framing.ReadAsync(_s, Ct));
        if (Msg.Str(ok, "t") != "pair_ok") return (null, null, ok);
        if (!DdCrypto.Equal(Msg.B64(ok, "mac"), DdCrypto.Hmac(okm[32..64], th))) throw new Exception("server confirm mismatch");
        return (Msg.Str(ok, "deviceId"), okm[64..96], ok);
    }

    public async Task<JsonObject> SessionAsync(string deviceId, byte[] psk)
    {
        using var eph = DdCrypto.NewEphemeral();
        var hello = Msg.Bytes(new JsonObject { ["t"] = "hello", ["v"] = 1, ["deviceId"] = deviceId, ["epk"] = Convert.ToBase64String(DdCrypto.PublicSpki(eph)), ["n"] = Convert.ToBase64String(DdCrypto.Random(16)) });
        await Framing.WriteAsync(_s, hello, Ct);
        var replyBytes = await Framing.ReadAsync(_s, Ct);
        var reply = Msg.Parse(replyBytes);
        if (Msg.Str(reply, "t") != "hello_reply") return reply;
        var th = DdCrypto.Sha256(hello, replyBytes);
        var sa = Msg.Parse(await Framing.ReadAsync(_s, Ct));
        bool serverOk = DdCrypto.Equal(Msg.B64(sa, "mac"), DdCrypto.Hmac(psk, DdCrypto.Utf8("S"), th));
        await Framing.WriteAsync(_s, Msg.Bytes(new JsonObject { ["t"] = "auth", ["mac"] = Convert.ToBase64String(DdCrypto.Hmac(psk, DdCrypto.Utf8("C"), th)) }), Ct);
        if (!serverOk) return await ReadPlainAsync();
        var z = DdCrypto.Agree(eph, Msg.B64(reply, "epk"));
        var keys = DdCrypto.Hkdf(z, psk, DdCrypto.Concat(DdCrypto.Utf8("deskdeck-session-v1"), th), 64);
        _chan = new SecureChannel(keys[..32], keys[32..64], SecureChannel.DirClientToServer, SecureChannel.DirServerToClient);
        var first = await Framing.ReadAsync(_s, Ct);
        try { return Msg.Parse(_chan.Open(first)); }
        catch (ProtocolException) { return Msg.Parse(first); }
    }

    /// <summary>Opens a file-transfer connection. Returns the lane and the first message (xfer_ready, lane_ready or an error).</summary>
    public async Task<(XferLane? io, JsonObject first)> XferAsync(string deviceId, byte[] psk, string dir, string? offer = null, int lanes = 1, string? xfer = null, int lane = 0, int xv = 2, long size = 0)
    {
        using var eph = DdCrypto.NewEphemeral();
        var helloObj = new JsonObject { ["t"] = "xfer_hello", ["v"] = 1, ["deviceId"] = deviceId, ["dir"] = dir, ["epk"] = Convert.ToBase64String(DdCrypto.PublicSpki(eph)), ["n"] = Convert.ToBase64String(DdCrypto.Random(16)) };
        if (xv > 0) helloObj["xv"] = xv;
        if (offer != null) helloObj["offer"] = offer;
        if (dir != "lane") helloObj["lanes"] = lanes;
        if (xfer != null) { helloObj["xfer"] = xfer; helloObj["lane"] = lane; }
        if (size > 0) helloObj["size"] = size;
        var hello = Msg.Bytes(helloObj);
        await Framing.WriteAsync(_s, hello, Ct);
        var replyBytes = await Framing.ReadAsync(_s, Ct);
        var reply = Msg.Parse(replyBytes);
        if (Msg.Str(reply, "t") != "hello_reply") return (null, reply);
        var th = DdCrypto.Sha256(hello, replyBytes);
        await Framing.ReadAsync(_s, Ct); // server_auth
        await Framing.WriteAsync(_s, Msg.Bytes(new JsonObject { ["t"] = "auth", ["mac"] = Convert.ToBase64String(DdCrypto.Hmac(psk, DdCrypto.Utf8("C"), th)) }), Ct);
        var z = DdCrypto.Agree(eph, Msg.B64(reply, "epk"));
        var keys = DdCrypto.Hkdf(z, psk, DdCrypto.Concat(DdCrypto.Utf8("deskdeck-xfer-v1"), th), 64);
        var chan = new SecureChannel(keys[..32], keys[32..64], SecureChannel.DirClientToServer, SecureChannel.DirServerToClient);
        var io = new XferLane(_s, chan);
        try
        {
            await io.ReadAsync(Ct);
            var first = io.LastJson();
            return (Msg.OptStr(first, "t") == "error" ? null : io, first);
        }
        catch (ProtocolException)
        {
            return (null, new JsonObject { ["t"] = "error", ["code"] = "plain" });
        }
        catch (IOException)
        {
            return (null, new JsonObject { ["t"] = "error", ["code"] = "closed" });
        }
    }

    public static CancellationToken Timeout => Ct;

    public byte[]? LastSentRecord { get; private set; }

    public async Task SendAsync(JsonObject m)
    {
        LastSentRecord = _chan!.Seal(Msg.Bytes(m));
        await Framing.WriteAsync(_s, LastSentRecord, Ct);
    }

    public async Task SendRawAsync(byte[] record) => await Framing.WriteAsync(_s, record, Ct);

    public async Task<JsonObject> ReceiveAsync()
    {
        while (true)
        {
            var m = Msg.Parse(_chan!.Open(await Framing.ReadAsync(_s, Ct)));
            if (Msg.OptStr(m, "t") != "apps") return m;
        }
    }

    public async Task<JsonObject> CommandAsync(string id, JsonObject action)
    {
        await SendAsync(new JsonObject { ["t"] = "cmd", ["id"] = id, ["action"] = action });
        return await ReceiveAsync();
    }

    public void Dispose() { _chan?.Dispose(); _tcp.Dispose(); }
}
