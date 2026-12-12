using System.Net;
using System.Text.Json.Nodes;
using DeskDeck.Core.Actions;
using DeskDeck.Core.Pairing;
using DeskDeck.Core.Protocol;
using DeskDeck.Core.Server;
using DeskDeck.Core.Storage;

namespace DeskDeck.Core.Tests;

public class KeyComboTests
{
    [Theory]
    [InlineData("Ctrl+Shift+M", "Ctrl+Shift+M", 0x4D)]
    [InlineData("shift + ctrl + m", "Ctrl+Shift+M", 0x4D)]
    [InlineData("Win+D", "Win+D", 0x44)]
    [InlineData("Ctrl++", "Ctrl+=", 0xBB)]
    [InlineData("Ctrl+Plus", "Ctrl+=", 0xBB)]
    [InlineData("Alt+F4", "Alt+F4", 0x73)]
    [InlineData("F13", "F13", 0x7C)]
    [InlineData("Ctrl+Alt+Left", "Ctrl+Alt+Left", 0x25)]
    public void ParsesUserCombos(string input, string canonical, int vk)
    {
        Assert.True(KeyCombo.TryParse(input, out var c, out var err), err);
        Assert.Equal(canonical, c!.ToString());
        Assert.Equal(vk, c.Vk);
    }

    [Theory]
    [InlineData("")]
    [InlineData("Ctrl+Shift")]
    [InlineData("Ctrl+A+B")]
    [InlineData("Ctrl+Ctrl+A")]
    [InlineData("Ctrl+Banana")]
    [InlineData("Ctrl+Alt+Delete")]
    [InlineData("Win+L")]
    public void RejectsInvalidCombos(string input) => Assert.False(KeyCombo.TryParse(input, out _, out _));
}

public class SecureChannelTests
{
    [Fact]
    public void RejectsReplayAndTamper()
    {
        var keys = DdCrypto.Random(64);
        var (server, _, _) = SecureChannel.ForServer(keys);
        var client = new SecureChannel(keys[..32], keys[32..64], SecureChannel.DirClientToServer, SecureChannel.DirServerToClient);
        var r1 = client.Seal("hello"u8.ToArray());
        Assert.Equal("hello"u8.ToArray(), server.Open(r1));
        Assert.Throws<ProtocolException>(() => server.Open(r1)); // replay
        var r2 = client.Seal("x"u8.ToArray());
        r2[^1] ^= 1;
        Assert.Throws<ProtocolException>(() => server.Open(r2)); // tamper
    }
}

sealed class ManualTime : TimeProvider
{
    public DateTimeOffset Now = DateTimeOffset.UtcNow;
    public override DateTimeOffset GetUtcNow() => Now;
}

public class ServerTests : IAsyncLifetime
{
    private string _dir = null!;
    private JsonDeckStore _store = null!;
    private RecordingExecutor _exec = null!;
    private PairingManager _pairing = null!;
    private ManualTime _time = null!;
    private DeckServer _server = null!;
    private int Port => _server.BoundPort;

    public Task InitializeAsync()
    {
        _dir = Directory.CreateTempSubdirectory("dd").FullName;
        _store = new JsonDeckStore(Path.Combine(_dir, "config.json"), new PlainProtector(), "TEST-PC");
        _exec = new RecordingExecutor();
        _time = new ManualTime();
        _pairing = new PairingManager(_time);
        _server = new DeckServer(_store, _exec, _pairing, bind: IPAddress.Loopback, port: 0);
        _server.Start();
        return Task.CompletedTask;
    }

    public async Task DisposeAsync() { await _server.DisposeAsync(); Directory.Delete(_dir, true); }

    private async Task<(string id, byte[] psk)> PairAsync()
    {
        var code = _pairing.Start();
        using var c = await TestClient.ConnectAsync(Port);
        var (id, psk, last) = await c.PairAsync(code);
        Assert.True(id != null, last.ToJsonString());
        return (id!, psk!);
    }

    [Fact]
    public async Task PairThenSendHotkey_ExecutesOnce()
    {
        var (id, psk) = await PairAsync();
        Assert.False(_pairing.IsActive); // code consumed
        using var c = await TestClient.ConnectAsync(Port);
        var ready = await c.SessionAsync(id, psk);
        Assert.Equal("ready", Msg.Str(ready, "t"));
        var res = await c.CommandAsync("tap-1", new JsonObject { ["kind"] = "hotkey", ["combo"] = "Ctrl+Shift+M" });
        Assert.Equal("sent", Msg.Str(res, "status"));
        var dup = await c.CommandAsync("tap-1", new JsonObject { ["kind"] = "hotkey", ["combo"] = "Ctrl+Shift+M" });
        Assert.Equal("duplicate", Msg.Str(dup, "status"));
        var h = Assert.Single(_exec.Log);
        Assert.Equal("Ctrl+Shift+M", ((HotkeyAction)h).Combo.ToString());
    }

    [Fact]
    public async Task CommandIdsAreRememberedAcrossReconnects()
    {
        var (id, psk) = await PairAsync();
        using (var c = await TestClient.ConnectAsync(Port))
        {
            await c.SessionAsync(id, psk);
            await c.CommandAsync("tap-A", new JsonObject { ["kind"] = "media", ["key"] = "play_pause" });
        }
        using var c2 = await TestClient.ConnectAsync(Port);
        await c2.SessionAsync(id, psk);
        var again = await c2.CommandAsync("tap-A", new JsonObject { ["kind"] = "media", ["key"] = "play_pause" });
        Assert.Equal("duplicate", Msg.Str(again, "status"));
        Assert.Single(_exec.Log);
    }

    [Fact]
    public async Task ReplayedRecordClosesConnectionWithoutExecuting()
    {
        var (id, psk) = await PairAsync();
        using var c = await TestClient.ConnectAsync(Port);
        await c.SessionAsync(id, psk);
        await c.CommandAsync("t1", new JsonObject { ["kind"] = "media", ["key"] = "next" });
        var rec = c.LastSentRecord!;
        await c.SendRawAsync(rec);
        await Assert.ThrowsAnyAsync<Exception>(async () => await c.ReceiveAsync());
        Assert.Single(_exec.Log);
    }

    [Fact]
    public async Task WrongCodeFailsAndClosesAfterThreeAttempts()
    {
        _pairing.Start();
        for (int i = 0; i < 3; i++)
        {
            using var c = await TestClient.ConnectAsync(Port);
            var (id, _, last) = await c.PairAsync("AAAAA-AAAAA");
            Assert.Null(id);
            Assert.Equal("bad_code", Msg.Str(last, "code"));
        }
        Assert.False(_pairing.IsActive);
        Assert.Empty(_store.Devices);
    }

    [Fact]
    public async Task PairingRejectedWhenClosedOrExpired()
    {
        using (var c = await TestClient.ConnectAsync(Port))
        {
            var (_, _, last) = await c.PairAsync("AAAAA-AAAAA");
            Assert.Equal("pairing_closed", Msg.Str(last, "code"));
        }
        var code = _pairing.Start();
        _time.Now += TimeSpan.FromMinutes(4);
        using (var c = await TestClient.ConnectAsync(Port))
        {
            var (_, _, last) = await c.PairAsync(code);
            Assert.Equal("pairing_closed", Msg.Str(last, "code"));
        }
    }

    [Fact]
    public async Task UnknownDeviceAndWrongKeyAreRejected()
    {
        var (id, _) = await PairAsync();
        using (var c = await TestClient.ConnectAsync(Port))
            Assert.Equal("unknown_device", Msg.Str(await c.SessionAsync("nope", new byte[32]), "code"));
        using (var c = await TestClient.ConnectAsync(Port))
            Assert.Equal("auth_failed", Msg.Str(await c.SessionAsync(id, new byte[32]), "code"));
        Assert.Empty(_exec.Log);
    }

    [Fact]
    public async Task RevokeOnPcClosesLiveConnectionAndBlocksReconnect()
    {
        var (id, psk) = await PairAsync();
        using var c = await TestClient.ConnectAsync(Port);
        await c.SessionAsync(id, psk);
        _store.RemoveDevice(id);
        await Assert.ThrowsAnyAsync<Exception>(async () => { while (true) await c.ReceiveAsync(); });
        using var c2 = await TestClient.ConnectAsync(Port);
        Assert.Equal("unknown_device", Msg.Str(await c2.SessionAsync(id, psk), "code"));
    }

    [Fact]
    public async Task ForgetFromPhoneRemovesPairing()
    {
        var (id, psk) = await PairAsync();
        using var c = await TestClient.ConnectAsync(Port);
        await c.SessionAsync(id, psk);
        await c.SendAsync(new JsonObject { ["t"] = "unpair" });
        Assert.Equal("unpaired", Msg.Str(await c.ReceiveAsync(), "t"));
        for (int i = 0; i < 40 && _store.FindDevice(id) != null; i++) await Task.Delay(50);
        Assert.Null(_store.FindDevice(id));
    }

    [Fact]
    public async Task LaunchUnknownAppAndUnsupportedActionFailCleanly()
    {
        var (id, psk) = await PairAsync();
        using var c = await TestClient.ConnectAsync(Port);
        await c.SessionAsync(id, psk);
        var r = await c.CommandAsync("x1", new JsonObject { ["kind"] = "shell", ["cmd"] = "calc" });
        Assert.Equal("failed", Msg.Str(r, "status"));
        var r2 = await c.CommandAsync("x2", new JsonObject { ["kind"] = "hotkey", ["combo"] = "Ctrl+Banana" });
        Assert.Equal("failed", Msg.Str(r2, "status"));
        Assert.Empty(_exec.Log);
    }

    [Fact]
    public async Task PairingSurvivesStoreReload()
    {
        var (id, psk) = await PairAsync();
        var reloaded = new JsonDeckStore(Path.Combine(_dir, "config.json"), new PlainProtector(), "TEST-PC");
        Assert.Equal(psk, reloaded.FindDevice(id)!.Psk);
        Assert.Equal(_store.PcId, reloaded.PcId);
        Assert.Equal("TEST-PC", reloaded.PcName);
    }
}

public class UrlRulesTests
{
    [Theory]
    [InlineData("www.youtube.com", "https://www.youtube.com/")]
    [InlineData("https://music.youtube.com/watch?v=1", "https://music.youtube.com/watch?v=1")]
    [InlineData("http://example.com", "http://example.com/")]
    public void Accepts(string input, string expected)
    {
        Assert.True(UrlRules.TryNormalize(input, out var u, out var e), e);
        Assert.Equal(expected, u!.AbsoluteUri);
    }

    [Theory]
    [InlineData("")]
    [InlineData("file:///C:/Windows/System32/calc.exe")]
    [InlineData("ms-settings:privacy")]
    [InlineData("javascript:alert(1)")]
    [InlineData("https://user:pw@example.com")]
    [InlineData("calc")]
    [InlineData("https://exa mple.com")]
    public void Rejects(string input) => Assert.False(UrlRules.TryNormalize(input, out _, out _));

    [Fact]
    public void ParsesNewActionKinds()
    {
        Assert.IsType<OpenUrlAction>(ActionParser.Parse(new JsonObject { ["kind"] = "open_url", ["url"] = "www.youtube.com" }));
        Assert.IsType<MicToggleAction>(ActionParser.Parse(new JsonObject { ["kind"] = "mic", ["mode"] = "toggle" }));
        Assert.Throws<ProtocolException>(() => ActionParser.Parse(new JsonObject { ["kind"] = "open_url", ["url"] = "file:///c:/x" }));
    }
}

public class LiveStatusTests
{
    [Fact]
    public void ParsesVolumeBrightnessAndSeekWithinLimits()
    {
        Assert.Equal(new VolumeSetAction(0.5f), ActionParser.Parse(new JsonObject { ["kind"] = "volume", ["level"] = 0.5 }));
        Assert.Equal(new BrightnessSetAction(70), ActionParser.Parse(new JsonObject { ["kind"] = "brightness", ["level"] = 70 }));
        Assert.Equal(new SeekAction(30), ActionParser.Parse(new JsonObject { ["kind"] = "seek", ["position"] = 30 }));
        Assert.Throws<ProtocolException>(() => ActionParser.Parse(new JsonObject { ["kind"] = "volume", ["level"] = 1.5 }));
        Assert.Throws<ProtocolException>(() => ActionParser.Parse(new JsonObject { ["kind"] = "brightness", ["level"] = -1 }));
        Assert.Throws<ProtocolException>(() => ActionParser.Parse(new JsonObject { ["kind"] = "volume" }));
        Assert.Throws<ProtocolException>(() => ActionParser.Parse(new JsonObject { ["kind"] = "seek", ["position"] = "x" }));
    }

    [Fact]
    public async Task ConnectedPhoneGetsStatusAndArtworkOnce()
    {
        var store = new JsonDeckStore(Path.Combine(Path.GetTempPath(), Guid.NewGuid() + ".json"), new PlainProtector(), "PC");
        var pairing = new PairingManager();
        var status = new ManualStatusSource();
        await using var server = new DeckServer(store, new RecordingExecutor(), pairing, null, System.Net.IPAddress.Loopback, 0, status);
        server.Start();
        string deviceId; byte[] psk;
        using (var p = await TestClient.ConnectAsync(server.BoundPort))
        {
            var (id, key, _) = await p.PairAsync(pairing.Start());
            deviceId = id!; psk = key!;
        }
        using var c = await TestClient.ConnectAsync(server.BoundPort);
        await c.SessionAsync(deviceId, psk);
        var first = await c.ReceiveAsync();
        Assert.Equal("status", Msg.Str(first, "t"));
        status.Set("media", new JsonObject { ["title"] = "Song", ["artId"] = "a1" }, new Artwork("a1", [1, 2, 3]));
        var art = await c.ReceiveAsync();
        Assert.Equal("art", Msg.Str(art, "t"));
        Assert.Equal("a1", Msg.Str(art, "id"));
        var st = await c.ReceiveAsync();
        Assert.Equal("Song", st["media"]!["title"]!.GetValue<string>());
        status.Set("volume", new JsonObject { ["level"] = 0.3 });
        var st2 = await c.ReceiveAsync();
        Assert.Equal("status", Msg.Str(st2, "t")); // no second art message for the same track
        Assert.Equal(0.3, st2["volume"]!["level"]!.GetValue<double>(), 3);
    }
}


public class FeatureTests : IAsyncLifetime
{
    private string _dir = null!;
    private JsonDeckStore _store = null!;
    private PairingManager _pairing = null!;
    private ManualStatsSource _stats = null!;
    private DeckServer _server = null!;
    private string _incoming = null!;
    private readonly List<string> _clips = [];
    private readonly List<TransferUpdate> _updates = [];

    public Task InitializeAsync()
    {
        _dir = Directory.CreateTempSubdirectory("ddf").FullName;
        _incoming = Path.Combine(_dir, "in");
        _store = new JsonDeckStore(Path.Combine(_dir, "config.json"), new PlainProtector(), "PC");
        _pairing = new PairingManager();
        _stats = new ManualStatsSource { Value = new JsonObject { ["cpu"] = new JsonObject { ["load"] = 12.5 } } };
        _server = new DeckServer(_store, new RecordingExecutor(), _pairing, null, IPAddress.Loopback, 0, null, _stats, new TransferOptions { IncomingDir = _incoming, MinFreeBytes = 0 });
        _server.ClipboardReceived += (_, _, t) => { lock (_clips) _clips.Add(t); };
        _server.TransferChanged += u => { lock (_updates) _updates.Add(u); };
        _server.Start();
        return Task.CompletedTask;
    }

    public async Task DisposeAsync() { await _server.DisposeAsync(); try { Directory.Delete(_dir, true); } catch (IOException) { } }

    private async Task<(string id, byte[] psk)> PairAsync()
    {
        using var p = await TestClient.ConnectAsync(_server.BoundPort);
        var (id, key, _) = await p.PairAsync(_pairing.Start());
        return (id!, key!);
    }

    private async Task<TestClient> SessionAsync(string id, byte[] psk)
    {
        var c = await TestClient.ConnectAsync(_server.BoundPort);
        Assert.Equal("ready", Msg.Str(await c.SessionAsync(id, psk), "t"));
        return c;
    }

    private static async Task<JsonObject> Next(TestClient c, string type)
    {
        while (true) { var m = await c.ReceiveAsync(); if (Msg.OptStr(m, "t") == type) return m; }
    }

    [Fact]
    public async Task StatsAreOnlyMeasuredWhileAPhoneShowsThem()
    {
        var (id, psk) = await PairAsync();
        using var c = await SessionAsync(id, psk);
        await Task.Delay(DeckServer.StatsInterval * 2);
        Assert.Equal(0, _stats.Calls);
        await c.SendAsync(new JsonObject { ["t"] = "stats_sub", ["on"] = true });
        var s1 = await Next(c, "stats");
        Assert.Equal(12.5, s1["cpu"]!["load"]!.GetValue<double>());
        await Next(c, "stats"); // and again on the timer
        await c.SendAsync(new JsonObject { ["t"] = "stats_sub", ["on"] = false });
        await Task.Delay(300);
        var calls = _stats.Calls;
        await Task.Delay(DeckServer.StatsInterval * 2);
        Assert.Equal(calls, _stats.Calls);
    }

    [Fact]
    public async Task ClipboardOnlySyncsWithPhonesThatTurnedItOn()
    {
        var (id, psk) = await PairAsync();
        using var c = await SessionAsync(id, psk);
        await c.SendAsync(new JsonObject { ["t"] = "clip", ["text"] = "ignored" });
        Assert.Equal(0, await _server.SendClipboardAsync("pc text"));
        await c.SendAsync(new JsonObject { ["t"] = "clip_sync", ["on"] = true });
        await Task.Delay(200);
        Assert.True(_server.AnyClipboardSubscribers);
        Assert.Equal(1, await _server.SendClipboardAsync("pc text ✓"));
        Assert.Equal("pc text ✓", Msg.Str(await Next(c, "clip"), "text"));
        await c.SendAsync(new JsonObject { ["t"] = "clip", ["text"] = "from phone" });
        await Task.Delay(300);
        lock (_clips) Assert.Equal(["from phone"], _clips);
        Assert.Equal(0, await _server.SendClipboardAsync(new string('x', DeckServer.MaxClipboardBytes + 1)));
    }

    private static async Task UploadAsync(XferStream io, params (string name, byte[] data)[] files)
    {
        var ct = TestClient.Timeout;
        long total = files.Sum(f => (long)f.data.Length);
        for (int i = 0; i < files.Length; i++)
        {
            await io.WriteJsonAsync(new JsonObject { ["t"] = "file", ["name"] = files[i].name, ["size"] = files[i].data.Length, ["index"] = i, ["count"] = files.Length, ["total"] = total }, ct);
            for (int off = 0; off < files[i].data.Length; off += XferStream.Chunk)
            {
                int n = Math.Min(XferStream.Chunk, files[i].data.Length - off);
                files[i].data.AsSpan(off, n).CopyTo(io.DataBuffer.Span);
                await io.WriteDataAsync(n, ct);
            }
        }
        await io.WriteJsonAsync(new JsonObject { ["t"] = "end" }, ct);
    }

    [Fact]
    public async Task UploadedFilesAreSavedWithSafeNames()
    {
        var (id, psk) = await PairAsync();
        using var ctl = await SessionAsync(id, psk);
        var big = new byte[3 * 1024 * 1024 + 17];
        Random.Shared.NextBytes(big);
        using (var c = await TestClient.ConnectAsync(_server.BoundPort))
        {
            var (io, first) = await c.XferAsync(id, psk, "up");
            Assert.Equal("xfer_ready", Msg.Str(first, "t"));
            await UploadAsync(io!, ("../../evil.txt", "hi"u8.ToArray()), ("photo.jpg", big), ("empty.bin", []));
            await io!.ReadAsync(TestClient.Timeout);
            var done = io.LastJson();
            Assert.Equal("done", Msg.Str(done, "t"));
            Assert.Equal(["evil.txt", "photo.jpg", "empty.bin"], done["saved"]!.AsArray().Select(n => n!.GetValue<string>()));
            io.Dispose();
        }
        Assert.Equal("hi"u8.ToArray(), File.ReadAllBytes(Path.Combine(_incoming, "evil.txt")));
        Assert.Equal(big, File.ReadAllBytes(Path.Combine(_incoming, "photo.jpg")));
        Assert.Empty(Directory.GetFiles(_dir, "*.txt", SearchOption.TopDirectoryOnly));
        using (var c = await TestClient.ConnectAsync(_server.BoundPort))
        {
            var (io, _) = await c.XferAsync(id, psk, "up");
            await UploadAsync(io!, ("evil.txt", "again"u8.ToArray()));
            await io!.ReadAsync(TestClient.Timeout);
            Assert.Equal("evil (2).txt", io.LastJson()["saved"]![0]!.GetValue<string>());
            io.Dispose();
        }
        Assert.Empty(Directory.GetFiles(_incoming, "*.ddpart", SearchOption.AllDirectories));
        lock (_updates) Assert.Contains(_updates, u => u.Incoming && u.State == "done");
    }

    [Fact]
    public async Task TransfersNeedTheNormalConnectionToo()
    {
        var (id, psk) = await PairAsync();
        using var c = await TestClient.ConnectAsync(_server.BoundPort);
        var (io, first) = await c.XferAsync(id, psk, "up");
        Assert.Null(io);
    }

    [Fact]
    public async Task PhoneFetchesOfferedFilesOnce()
    {
        var (id, psk) = await PairAsync();
        using var ctl = await SessionAsync(id, psk);
        var src = Path.Combine(_dir, "report.pdf");
        var data = new byte[1_300_000];
        Random.Shared.NextBytes(data);
        File.WriteAllBytes(src, data);
        Assert.Null(_server.OfferFiles("nope", [src], out var err));
        Assert.NotNull(err);
        var offerId = _server.OfferFiles(id, [src], out _)!;
        var offer = await Next(ctl, "file_offer");
        Assert.Equal(offerId, Msg.Str(offer, "id"));
        Assert.Equal("report.pdf", offer["files"]![0]!["name"]!.GetValue<string>());
        using (var c = await TestClient.ConnectAsync(_server.BoundPort))
        {
            var (io, first) = await c.XferAsync(id, psk, "down", offerId);
            Assert.Equal("xfer_ready", Msg.Str(first, "t"));
            await io!.ReadAsync(TestClient.Timeout);
            var hdr = io.LastJson();
            Assert.Equal(data.Length, hdr["size"]!.GetValue<long>());
            var got = new MemoryStream();
            while (got.Length < data.Length) { Assert.Equal(XferStream.KindData, await io.ReadAsync(TestClient.Timeout)); got.Write(io.Last.Span); }
            Assert.Equal(data, got.ToArray());
            await io.ReadAsync(TestClient.Timeout);
            Assert.Equal("end", Msg.Str(io.LastJson(), "t"));
            await io.WriteJsonAsync(new JsonObject { ["t"] = "done" }, TestClient.Timeout);
            await Task.Delay(300);
            io.Dispose();
        }
        lock (_updates) Assert.Contains(_updates, u => !u.Incoming && u.State == "done");
        using (var c = await TestClient.ConnectAsync(_server.BoundPort))
        {
            var (io, first) = await c.XferAsync(id, psk, "down", offerId);
            Assert.Equal("error", Msg.Str(first, "t"));
            Assert.Equal("no_offer", Msg.Str(first, "code"));
        }
    }

    [Theory]
    [InlineData("..\\..\\a.txt", "a.txt")]
    [InlineData("CON.txt", "_CON.txt")]
    [InlineData("we<ird>:name?.pdf", "we_ird__name_.pdf")]
    [InlineData("   ", "file")]
    [InlineData(".hidden", "hidden")]
    [InlineData("trailing. . ", "trailing")]
    public void FileNamesFromThePhoneAreCleaned(string raw, string clean) => Assert.Equal(clean, SafeNames.Clean(raw));
}
