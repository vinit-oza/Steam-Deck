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

    private sealed record PhoneXfer(FileTransferSession S, List<TestClient> Conns, List<TransferUpdate> Updates, int[] Lanes) : IDisposable
    {
        public void Dispose() { foreach (var c in Conns) c.Dispose(); }
        public TransferUpdate Last() { lock (Updates) return Updates[^1]; }
    }

    /// <summary>Opens a transfer the way the phone does: lane 0, then the other lanes joining it.</summary>
    private async Task<PhoneXfer> OpenAsync(string id, byte[] psk, string dir, int lanes, string? offer = null, long size = 0)
    {
        var conns = new List<TestClient>();
        var c0 = await TestClient.ConnectAsync(_server.BoundPort);
        conns.Add(c0);
        var (main, first) = await c0.XferAsync(id, psk, dir, offer, lanes, size: size);
        Assert.Equal("xfer_ready", Msg.Str(first, "t"));
        Assert.Equal(2, first["xv"]!.GetValue<int>());
        var xid = Msg.Str(first, "id");
        int n = first["lanes"]!.GetValue<int>();
        var ups = new List<TransferUpdate>();
        var s = new FileTransferSession(xid, dir is "down" or "test_down", id, "Test phone", n, main!, u => { lock (ups) ups.Add(u); }, CancellationToken.None, "on the phone", "on the PC");
        for (int k = 1; k < n; k++)
        {
            var ck = await TestClient.ConnectAsync(_server.BoundPort);
            conns.Add(ck);
            var (lk, f) = await ck.XferAsync(id, psk, "lane", xfer: xid, lane: k);
            Assert.Equal("lane_ready", Msg.Str(f, "t"));
            Assert.True(s.TryAddLane(k, lk!));
        }
        return new PhoneXfer(s, conns, ups, Enumerable.Range(0, n).ToArray());
    }

    private static OutgoingFile Mem(string name, byte[] data) => new(name, data.Length, () => new MemoryStream(data, false));

    private static async Task WaitFor(Func<bool> cond, int ms = 10_000)
    {
        var sw = System.Diagnostics.Stopwatch.StartNew();
        while (!cond()) { if (sw.ElapsedMilliseconds > ms) throw new TimeoutException("condition not met"); await Task.Delay(20); }
    }

    /// <summary>Gives out <paramref name="free"/> bytes, then waits for <paramref name="release"/>.</summary>
    private sealed class GatedStream(byte[] data, int free, Task release) : Stream
    {
        private int _pos;
        public override async ValueTask<int> ReadAsync(Memory<byte> buffer, CancellationToken ct = default)
        {
            if (_pos >= free) await release.WaitAsync(ct);
            int n = Math.Min(buffer.Length, data.Length - _pos);
            data.AsMemory(_pos, n).CopyTo(buffer);
            _pos += n;
            return n;
        }
        public override int Read(byte[] buffer, int offset, int count) => ReadAsync(buffer.AsMemory(offset, count)).AsTask().GetAwaiter().GetResult();
        public override bool CanRead => true; public override bool CanSeek => false; public override bool CanWrite => false;
        public override long Length => data.Length; public override long Position { get => _pos; set => throw new NotSupportedException(); }
        public override void Flush() { } public override long Seek(long o, SeekOrigin s) => throw new NotSupportedException();
        public override void SetLength(long v) => throw new NotSupportedException(); public override void Write(byte[] b, int o, int c) => throw new NotSupportedException();
    }

    private sealed class MemorySink : IFileSink
    {
        public readonly System.Collections.Concurrent.ConcurrentDictionary<string, byte[]> Files = new();
        public readonly ManualResetEventSlim Gate = new(true);
        public readonly ManualResetEventSlim FirstWrite = new(false);
        public int Aborted;
        public void Prepare(IReadOnlyList<(string Name, long Size)> files, long total) { }
        public IIncomingFile Begin(int index, string name, long size) => new Part(this, name, new byte[size]);
        private sealed class Part(MemorySink s, string name, byte[] b) : IIncomingFile
        {
            public void Write(long offset, ReadOnlySpan<byte> data) { s.FirstWrite.Set(); s.Gate.Wait(TimeSpan.FromSeconds(10)); data.CopyTo(b.AsSpan((int)offset)); }
            public string Commit() { s.Files[name] = b; return name; }
            public void Abort() => Interlocked.Increment(ref s.Aborted);
        }
    }

    [Theory]
    [InlineData(1)]
    [InlineData(3)]
    public async Task UploadedFilesAreSavedWithSafeNames(int lanes)
    {
        var (id, psk) = await PairAsync();
        using var ctl = await SessionAsync(id, psk);
        var big = new byte[3 * 1024 * 1024 + 17];
        Random.Shared.NextBytes(big);
        using (var x = await OpenAsync(id, psk, "up", lanes))
        {
            Assert.Equal(lanes, x.Lanes.Length);
            var saved = await x.S.SendAsync([Mem("../../evil.txt", "hi"u8.ToArray()), Mem("photo.jpg", big), Mem("empty.bin", [])], x.Lanes);
            Assert.Equal(["evil.txt", "photo.jpg", "empty.bin"], saved!.Select(n => n!.GetValue<string>()));
            Assert.Equal("done", x.Last().State);
        }
        Assert.Equal("hi"u8.ToArray(), File.ReadAllBytes(Path.Combine(_incoming, "evil.txt")));
        Assert.Equal(big, File.ReadAllBytes(Path.Combine(_incoming, "photo.jpg")));
        Assert.Empty(File.ReadAllBytes(Path.Combine(_incoming, "empty.bin")));
        Assert.Empty(Directory.GetFiles(_dir, "*.txt", SearchOption.TopDirectoryOnly));
        using (var x = await OpenAsync(id, psk, "up", lanes))
        {
            var saved = await x.S.SendAsync([Mem("evil.txt", "again"u8.ToArray())], x.Lanes);
            Assert.Equal("evil (2).txt", saved![0]!.GetValue<string>());
        }
        Assert.Empty(Directory.GetFiles(_incoming, "*.ddpart", SearchOption.AllDirectories));
        await WaitFor(() => { lock (_updates) return _updates.Count(u => u.Incoming && u.State == "done") == 2; });
    }

    [Fact]
    public async Task SpeedTestUploadIsNeitherSavedNorListed()
    {
        var (id, psk) = await PairAsync();
        using var ctl = await SessionAsync(id, psk);
        using (var x = await OpenAsync(id, psk, "test_up", 4))
        {
            Assert.Equal(4, x.Lanes.Length);
            var saved = await x.S.SendAsync([new OutgoingFile("speed-test", 20_000_000, () => new PatternStream(20_000_000))], x.Lanes);
            Assert.Equal(["speed-test"], saved!.Select(n => n!.GetValue<string>()));
        }
        Assert.True(!Directory.Exists(_incoming) || Directory.GetFiles(_incoming, "*", SearchOption.AllDirectories).Length == 0);
        await Task.Delay(200);
        lock (_updates) Assert.Empty(_updates);
    }

    [Fact]
    public async Task SpeedTestDownloadSendsGeneratedDataAndCanBeStopped()
    {
        var (id, psk) = await PairAsync();
        using var ctl = await SessionAsync(id, psk);
        using (var x = await OpenAsync(id, psk, "test_down", 2, size: 3_000_000))
        {
            await x.S.SendStartAsync(x.Lanes);
            var sink = new MemorySink();
            Assert.Equal(["speed-test"], await x.S.ReceiveAsync(sink, x.Lanes));
            Assert.Equal(3_000_000, sink.Files["speed-test"].Length);
        }
        // A long run the phone stops after a moment, as the real speed test does.
        using (var x = await OpenAsync(id, psk, "test_down", 4, size: DeckServer.MaxSpeedTestBytes))
        {
            await x.S.SendStartAsync(x.Lanes);
            var recv = x.S.ReceiveAsync(new DiscardSink(), x.Lanes);
            await WaitFor(() => { lock (x.Updates) return x.Updates.Count > 0 && x.Updates[^1].Bytes > 20_000_000; });
            Assert.True(x.S.Cancel());
            await recv.WaitAsync(TimeSpan.FromSeconds(10));
            Assert.Equal("cancelled", x.Last().State);
        }
        lock (_updates) Assert.Empty(_updates);
    }

    [Fact]
    public async Task TransfersNeedTheNormalConnectionToo()
    {
        var (id, psk) = await PairAsync();
        using var c = await TestClient.ConnectAsync(_server.BoundPort);
        var (io, first) = await c.XferAsync(id, psk, "up");
        Assert.Null(io);
        Assert.Equal("not_connected", Msg.Str(first, "code"));
    }

    [Fact]
    public async Task OldPhoneAppsAreAskedToUpdate()
    {
        var (id, psk) = await PairAsync();
        using var ctl = await SessionAsync(id, psk);
        using var c = await TestClient.ConnectAsync(_server.BoundPort);
        var (io, first) = await c.XferAsync(id, psk, "up", xv: 0);
        Assert.Null(io);
        Assert.Equal("update", Msg.Str(first, "code"));
    }

    [Fact]
    public async Task OnlyTheSamePhoneCanJoinATransfer()
    {
        var (a, pa) = await PairAsync();
        var (b, pb) = await PairAsync();
        using var ca = await SessionAsync(a, pa);
        using var cb = await SessionAsync(b, pb);
        using var c0 = await TestClient.ConnectAsync(_server.BoundPort);
        var (main, first) = await c0.XferAsync(a, pa, "up", lanes: 2);
        var xid = Msg.Str(first, "id");
        using var other = await TestClient.ConnectAsync(_server.BoundPort);
        var (io, f) = await other.XferAsync(b, pb, "lane", xfer: xid, lane: 1);
        Assert.Null(io);
        Assert.Equal("no_xfer", Msg.Str(f, "code"));
        using var bad = await TestClient.ConnectAsync(_server.BoundPort);
        (io, f) = await bad.XferAsync(a, pa, "lane", xfer: xid, lane: 5);
        Assert.Equal("no_xfer", Msg.Str(f, "code"));
        using var ok = await TestClient.ConnectAsync(_server.BoundPort);
        (io, f) = await ok.XferAsync(a, pa, "lane", xfer: xid, lane: 1);
        Assert.Equal("lane_ready", Msg.Str(f, "t"));
        using var twice = await TestClient.ConnectAsync(_server.BoundPort);
        (io, f) = await twice.XferAsync(a, pa, "lane", xfer: xid, lane: 1);
        Assert.Equal("no_xfer", Msg.Str(f, "code"));
        main!.Dispose();
    }

    [Fact]
    public async Task PhoneFetchesOfferedFilesOnce()
    {
        var (id, psk) = await PairAsync();
        using var ctl = await SessionAsync(id, psk);
        var src = Path.Combine(_dir, "report.pdf");
        var data = new byte[3_300_000];
        Random.Shared.NextBytes(data);
        File.WriteAllBytes(src, data);
        var empty = Path.Combine(_dir, "empty.txt");
        File.WriteAllBytes(empty, []);
        Assert.Null(_server.OfferFiles("nope", [src], out var err));
        Assert.NotNull(err);
        var offerId = _server.OfferFiles(id, [src, empty], out _)!;
        var offer = await Next(ctl, "file_offer");
        Assert.Equal(offerId, Msg.Str(offer, "id"));
        Assert.Equal("report.pdf", offer["files"]![0]!["name"]!.GetValue<string>());
        using (var x = await OpenAsync(id, psk, "down", 3, offerId))
        {
            await x.S.SendStartAsync(x.Lanes);
            var sink = new MemorySink();
            var saved = await x.S.ReceiveAsync(sink, x.Lanes);
            Assert.Equal(["report.pdf", "empty.txt"], saved);
            Assert.Equal(data, sink.Files["report.pdf"]);
            Assert.Empty(sink.Files["empty.txt"]);
        }
        await WaitFor(() => { lock (_updates) return _updates.Any(u => !u.Incoming && u.State == "done" && u.Lanes == 3); });
        using (var c = await TestClient.ConnectAsync(_server.BoundPort))
        {
            var (io, first) = await c.XferAsync(id, psk, "down", offerId);
            Assert.Equal("error", Msg.Str(first, "t"));
            Assert.Equal("no_offer", Msg.Str(first, "code"));
        }
    }

    [Fact]
    public async Task PcCanPauseAndResumeAnUpload()
    {
        var (id, psk) = await PairAsync();
        using var ctl = await SessionAsync(id, psk);
        var data = new byte[8 * 1024 * 1024 + 5];
        Random.Shared.NextBytes(data);
        var release = new TaskCompletionSource();
        using var x = await OpenAsync(id, psk, "up", 2);
        var send = x.S.SendAsync([new OutgoingFile("big.bin", data.Length, () => new GatedStream(data, 2 * XferLane.Chunk, release.Task))], x.Lanes);
        await WaitFor(() => { lock (_updates) return _updates.Any(u => u.Incoming && u.Bytes > 0); });
        string sid; lock (_updates) sid = _updates.First(u => u.Incoming).Id;
        Assert.True(_server.ControlTransfer(sid, "pause"));
        Assert.False(_server.ControlTransfer(sid, "pause"));
        await WaitFor(() => x.S.IsPaused);
        release.SetResult();
        await Task.Delay(500);
        long b1; lock (_updates) b1 = _updates.Last(u => u.Id == sid).Bytes;
        await Task.Delay(1500);
        long b2; lock (_updates) b2 = _updates.Last(u => u.Id == sid).Bytes;
        Assert.Equal(b1, b2);
        Assert.True(b2 < data.Length);
        lock (x.Updates) Assert.Contains(x.Updates, u => u.State == "paused" && u.Detail == "Paused on the PC");
        Assert.True(_server.ControlTransfer(sid, "resume"));
        var saved = await send.WaitAsync(TimeSpan.FromSeconds(20));
        Assert.Equal("big.bin", saved![0]!.GetValue<string>());
        Assert.Equal(data, File.ReadAllBytes(Path.Combine(_incoming, "big.bin")));
    }

    [Fact]
    public async Task CancellingOnThePcStopsTheUploadAndRemovesThePartialFile()
    {
        var (id, psk) = await PairAsync();
        using var ctl = await SessionAsync(id, psk);
        var data = new byte[6 * 1024 * 1024];
        using var x = await OpenAsync(id, psk, "up", 2);
        var send = x.S.SendAsync([Mem("first.txt", "done"u8.ToArray()), new OutgoingFile("big.bin", data.Length, () => new GatedStream(data, 2 * XferLane.Chunk, new TaskCompletionSource().Task))], x.Lanes);
        await WaitFor(() => { lock (_updates) return _updates.Any(u => u.Incoming && u.Bytes > XferLane.Chunk); });
        string sid; lock (_updates) sid = _updates.First(u => u.Incoming).Id;
        Assert.True(_server.ControlTransfer(sid, "cancel"));
        Assert.Null(await send.WaitAsync(TimeSpan.FromSeconds(10)));
        Assert.Equal("cancelled", x.Last().State);
        Assert.StartsWith("Cancelled on the PC", x.Last().Detail);
        x.Dispose();
        await WaitFor(() => { lock (_updates) return _updates.Any(u => u.Id == sid && u.State == "cancelled"); });
        string? detail; lock (_updates) detail = _updates.Last(u => u.Id == sid).Detail;
        Assert.Equal("Cancelled on the PC · 1 of 2 saved", detail);
        Assert.Equal(["first.txt"], Directory.GetFiles(_incoming).Select(Path.GetFileName));
    }

    [Fact]
    public async Task CancellingOnThePhoneStopsADownload()
    {
        var (id, psk) = await PairAsync();
        using var ctl = await SessionAsync(id, psk);
        var src = Path.Combine(_dir, "movie.mp4");
        File.WriteAllBytes(src, new byte[12 * 1024 * 1024]);
        var offerId = _server.OfferFiles(id, [src], out _)!;
        using var x = await OpenAsync(id, psk, "down", 2, offerId);
        await x.S.SendStartAsync(x.Lanes);
        var sink = new MemorySink();
        sink.Gate.Reset();
        var recv = x.S.ReceiveAsync(sink, x.Lanes);
        Assert.True(sink.FirstWrite.Wait(TimeSpan.FromSeconds(10)));
        Assert.True(x.S.Cancel());
        await Task.Delay(200);
        sink.Gate.Set();
        Assert.Empty(await recv.WaitAsync(TimeSpan.FromSeconds(10)));
        Assert.Equal("cancelled", x.Last().State);
        Assert.Equal(1, sink.Aborted);
        await WaitFor(() => { lock (_updates) return _updates.Any(u => u.Id == offerId && u.State == "cancelled" && u.Detail == "Cancelled on the phone"); });
    }

    [Fact]
    public async Task OfferedFilesCanBeCancelledBeforeThePhoneFetchesThem()
    {
        var (id, psk) = await PairAsync();
        using var ctl = await SessionAsync(id, psk);
        var src = Path.Combine(_dir, "a.txt");
        File.WriteAllText(src, "x");
        var offerId = _server.OfferFiles(id, [src], out _)!;
        Assert.False(_server.ControlTransfer("nothing", "cancel"));
        Assert.True(_server.ControlTransfer(offerId, "cancel"));
        using var c = await TestClient.ConnectAsync(_server.BoundPort);
        var (io, first) = await c.XferAsync(id, psk, "down", offerId);
        Assert.Equal("no_offer", Msg.Str(first, "code"));
        lock (_updates) Assert.Contains(_updates, u => u.Id == offerId && u.State == "cancelled");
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
