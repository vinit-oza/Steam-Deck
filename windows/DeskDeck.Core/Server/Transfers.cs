using System.Security.Cryptography;
using System.Buffers.Binary;
using System.Text;
using System.Text.Json.Nodes;
using System.Threading.Channels;
using DeskDeck.Core.Protocol;
using Microsoft.Win32.SafeHandles;

namespace DeskDeck.Core.Server;

/// <summary>Progress of one batch of files between the PC and a phone.</summary>
/// <param name="State">"running", "paused", "done", "failed" or "cancelled".</param>
/// <param name="BytesPerSecond">Current speed (last couple of seconds); the average once finished.</param>
public sealed record TransferUpdate(
    string DeviceId, string DeviceName, string Id, bool Incoming, string Name, int Index, int Count,
    long Bytes, long Total, double BytesPerSecond, string State, string? Detail, string? SavedPath, int Lanes = 1)
{
    public bool Active => State is "running" or "paused";
}

public sealed class TransferOptions
{
    /// <summary>Where files from phones are saved. Null turns receiving off.</summary>
    public string? IncomingDir { get; init; }
    /// <summary>Refuse files if they would leave less free space than this.</summary>
    public long MinFreeBytes { get; init; } = 200L * 1024 * 1024;
}

/// <summary>
/// One connection ("lane") of a file transfer. AES-GCM records like the control channel, up to 512 KiB of
/// file data each. Plaintext starts with a kind byte: 1 = JSON message, 3 = file chunk
/// ([3][file index: 4 bytes][offset: 8 bytes][data]). Writes from several threads are serialised.
/// </summary>
public sealed class XferLane : IDisposable
{
    public const int Chunk = 512 * 1024;
    public const int ChunkHeader = 13;
    public const int MaxPlain = Chunk + ChunkHeader;
    public const int MaxRecord = MaxPlain + 24;
    public const byte KindJson = 1, KindChunk = 3;

    private readonly Stream _s;
    private readonly SecureChannel _chan;
    // Exact-size buffers owned by this lane: freed with it when the transfer ends. (Rented from the shared pool,
    // a 512 KiB request got a 1 MiB array that then stayed parked in the process long after the transfer.)
    private readonly byte[] _in = GC.AllocateUninitializedArray<byte>(MaxRecord);
    private readonly byte[] _plainIn = GC.AllocateUninitializedArray<byte>(MaxPlain);
    private readonly byte[] _out = GC.AllocateUninitializedArray<byte>(MaxRecord + 4);
    private readonly SemaphoreSlim _write = new(1, 1);
    private int _disposed;

    public XferLane(Stream s, SecureChannel chan) { _s = s; _chan = chan; }

    /// <summary>Plaintext of the last record read, after the kind byte.</summary>
    public ReadOnlyMemory<byte> Last { get; private set; }

    public async Task<byte> ReadAsync(CancellationToken ct)
    {
        await _s.ReadExactlyAsync(_in.AsMemory(0, 4), ct).ConfigureAwait(false);
        int len = BinaryPrimitives.ReadInt32BigEndian(_in);
        if (len < 25 || len > MaxRecord) throw new ProtocolException("too_big", "Record length out of range");
        await _s.ReadExactlyAsync(_in.AsMemory(0, len), ct).ConfigureAwait(false);
        int n = _chan.Open(_in.AsSpan(0, len), _plainIn);
        Last = _plainIn.AsMemory(1, n - 1);
        return _plainIn[0];
    }

    /// <summary>Reads, failing if nothing arrives for <see cref="FileTransferSession.IdleTimeout"/>.</summary>
    public async Task<byte> ReadIdleAsync(CancellationToken ct)
    {
        using var idle = CancellationTokenSource.CreateLinkedTokenSource(ct);
        idle.CancelAfter(FileTransferSession.IdleTimeout);
        try { return await ReadAsync(idle.Token).ConfigureAwait(false); }
        catch (OperationCanceledException) when (!ct.IsCancellationRequested) { throw new TimeoutException("The other side stopped responding."); }
    }

    public JsonObject LastJson() => Msg.Parse(Last.ToArray());

    public Task WriteJsonAsync(JsonObject o, CancellationToken ct)
    {
        var b = Msg.Bytes(o);
        if (b.Length > Chunk) throw new ProtocolException("too_big", "Message too large");
        var p = new byte[b.Length + 1];
        p[0] = KindJson;
        b.CopyTo(p, 1);
        return SendAsync(p, ct);
    }

    /// <summary>Sends plain[0, len), whose first <see cref="ChunkHeader"/> bytes are the chunk header.</summary>
    public Task WriteChunkAsync(byte[] plain, int len, CancellationToken ct) => SendAsync(plain.AsMemory(0, len), ct);

    public static void PutChunkHeader(byte[] plain, int file, long offset)
    {
        plain[0] = KindChunk;
        BinaryPrimitives.WriteInt32BigEndian(plain.AsSpan(1), file);
        BinaryPrimitives.WriteInt64BigEndian(plain.AsSpan(5), offset);
    }

    private async Task SendAsync(ReadOnlyMemory<byte> plain, CancellationToken ct)
    {
        await _write.WaitAsync(ct).ConfigureAwait(false);
        try
        {
            ObjectDisposedException.ThrowIf(_disposed != 0, this);
            int len = _chan.Seal(plain.Span, _out.AsSpan(4));
            BinaryPrimitives.WriteInt32BigEndian(_out, len);
            await _s.WriteAsync(_out.AsMemory(0, 4 + len), ct).ConfigureAwait(false);
        }
        finally { _write.Release(); }
    }

    public void Dispose()
    {
        if (Interlocked.Exchange(ref _disposed, 1) != 0) return;
        try { _s.Dispose(); } catch (Exception) { }
    }
}

/// <summary>Where received files go.</summary>
public interface IFileSink
{
    /// <summary>Called with the whole list before any data arrives. Throw a <see cref="ProtocolException"/> to refuse (e.g. disk full).</summary>
    void Prepare(IReadOnlyList<(string Name, long Size)> files, long total);
    IIncomingFile Begin(int index, string name, long size);
}

public interface IIncomingFile
{
    /// <summary>Writes at <paramref name="offset"/>. Called from several lanes at once, for different offsets.</summary>
    void Write(long offset, ReadOnlySpan<byte> data);
    /// <summary>Finishes the file and returns the path it was saved under.</summary>
    string Commit();
    /// <summary>Removes the partial file.</summary>
    void Abort();
}

/// <summary>Saves into a folder: a hidden temp file while receiving, renamed to a safe unique name when complete.</summary>
public sealed class DirectorySink(string dir, long minFreeBytes) : IFileSink
{
    private readonly object _commit = new();

    public void Prepare(IReadOnlyList<(string Name, long Size)> files, long total)
    {
        Directory.CreateDirectory(dir);
        var free = new DriveInfo(Path.GetPathRoot(Path.GetFullPath(dir))!).AvailableFreeSpace;
        if (free - total < minFreeBytes) throw new ProtocolException("disk_full", $"Not enough free space on the PC ({free / 1073741824.0:0.0} GB free).");
    }

    public IIncomingFile Begin(int index, string name, long size) => new Part(this, SafeNames.Clean(name), size);

    private sealed class Part : IIncomingFile
    {
        private readonly DirectorySink _sink;
        private readonly string _name, _temp;
        private readonly SafeFileHandle _h;

        public Part(DirectorySink sink, string name, long size)
        {
            _sink = sink;
            _name = name;
            _temp = Path.Combine(sink.Dir, "." + Guid.NewGuid().ToString("N") + ".ddpart");
            _h = File.OpenHandle(_temp, FileMode.CreateNew, FileAccess.Write, FileShare.None, FileOptions.None, size);
        }

        public void Write(long offset, ReadOnlySpan<byte> data) => RandomAccess.Write(_h, data, offset);

        public string Commit()
        {
            _h.Dispose();
            lock (_sink._commit)
            {
                var final = SafeNames.Unique(_sink.Dir, _name);
                File.Move(_temp, final);
                MarkFromInternet(final);
                return final;
            }
        }

        public void Abort()
        {
            _h.Dispose();
            try { File.Delete(_temp); } catch (Exception) { }
        }
    }

    private string Dir => dir;

    /// <summary>Tags a received file as downloaded, so Windows warns before running a program that came from the phone.</summary>
    private static void MarkFromInternet(string path)
    {
        if (!OperatingSystem.IsWindows()) return;
        try { File.WriteAllText(path + ":Zone.Identifier", "[ZoneTransfer]\r\nZoneId=3\r\n"); } catch (Exception) { /* not NTFS */ }
    }
}

/// <summary>A file to send.</summary>
public sealed record OutgoingFile(string Name, long Size, Func<Stream> Open);

/// <summary>Speed test receiver: takes the data and keeps nothing.</summary>
public sealed class DiscardSink : IFileSink
{
    public void Prepare(IReadOnlyList<(string Name, long Size)> files, long total) { }
    public IIncomingFile Begin(int index, string name, long size) => new Discard(name);

    private sealed class Discard(string name) : IIncomingFile
    {
        public void Write(long offset, ReadOnlySpan<byte> data) { }
        public string Commit() => name;
        public void Abort() { }
    }
}

/// <summary>Speed test sender: <paramref name="length"/> bytes of a repeating random pattern (encryption makes it look random anyway).</summary>
public sealed class PatternStream(long length) : Stream
{
    private static readonly byte[] Pattern = RandomNumberGenerator.GetBytes(1 << 20);
    private long _pos;

    public override bool CanRead => true;
    public override bool CanSeek => false;
    public override bool CanWrite => false;
    public override long Length => length;
    public override long Position { get => _pos; set => throw new NotSupportedException(); }

    public override int Read(Span<byte> buffer)
    {
        int total = 0;
        while (total < buffer.Length && _pos < length)
        {
            int at = (int)(_pos % Pattern.Length);
            int n = (int)Math.Min(Math.Min(buffer.Length - total, Pattern.Length - at), length - _pos);
            Pattern.AsSpan(at, n).CopyTo(buffer[total..]);
            total += n; _pos += n;
        }
        return total;
    }

    public override int Read(byte[] buffer, int offset, int count) => Read(buffer.AsSpan(offset, count));
    public override ValueTask<int> ReadAsync(Memory<byte> buffer, CancellationToken ct = default) => ValueTask.FromResult(Read(buffer.Span));
    public override void Flush() { }
    public override long Seek(long offset, SeekOrigin origin) => throw new NotSupportedException();
    public override void SetLength(long value) => throw new NotSupportedException();
    public override void Write(byte[] buffer, int offset, int count) => throw new NotSupportedException();
}

/// <summary>
/// One batch of files over one or more lanes (separate TCP connections, each with its own keys).
/// One reader goes through the files in order and hands 512 KiB chunks to the lanes, which encrypt and send
/// them in parallel; the receiver writes each chunk at its offset. Either side can pause, resume or cancel
/// with a message on lane 0. Same protocol as the phone (FileTransfer.kt):
/// <code>
/// sender → files {files:[{name,size}], total, lanes:[…]}     receiver → go | error
/// sender → chunks on every lane, then end on every lane         receiver → ack {n} about once a second
/// receiver → done {saved:[…]} | error                           either → pause | resume | cancel (lane 0)
/// </code>
/// </summary>
/// <summary>
/// A few exact-size chunk buffers reused within one transfer (at most about two per connection are in use at
/// once). Unlike the process-wide shared pool, nothing is kept once the transfer is over.
/// </summary>
internal sealed class ChunkBuffers
{
    private readonly System.Collections.Concurrent.ConcurrentBag<byte[]> _free = [];
    public byte[] Rent() => _free.TryTake(out var b) ? b : GC.AllocateUninitializedArray<byte>(XferLane.MaxPlain);
    public void Return(byte[] b) => _free.Add(b);
}

public sealed class FileTransferSession
{
    /// <summary>Chunk buffers for sending, owned by this transfer so they're freed when it ends.</summary>
    private readonly ChunkBuffers _buffers = new();

    public static readonly TimeSpan IdleTimeout = TimeSpan.FromSeconds(30);
    public static readonly TimeSpan PingEvery = TimeSpan.FromSeconds(10);
    public const int MaxLanes = 8;
    public const int MaxFiles = 10_000;

    private readonly XferLane?[] _lanes;
    private readonly Action<TransferUpdate> _report;
    private readonly CancellationTokenSource _cts;
    private readonly TaskCompletionSource _finished = new(TaskCreationOptions.RunContinuationsAsynchronously);
    private readonly object _gate = new();
    private readonly string _here, _there;
    private TaskCompletionSource _resume = new(TaskCreationOptions.RunContinuationsAsynchronously);
    private readonly TaskCompletionSource _cancelSent = new(TaskCreationOptions.RunContinuationsAsynchronously);
    private bool _started;
    private volatile bool _paused, _done;
    private volatile bool _pausedHere;
    private int _saved, _remoteSaved = -1; // files saved so far (receiver), and what the receiver said when it cancelled (sender)
    private int _cancel; // 0 = no, 1 = cancelled on this side, 2 = cancelled on the other side
    private long _bytes, _total;
    private int _index, _count;
    private string _name = "";
    private int[] _active = [0];
    private readonly RateMeter _rate = new();

    public string Id { get; }
    /// <summary>True when this side receives the files.</summary>
    public bool Receiving { get; }
    public string DeviceId { get; }
    public string DeviceName { get; }
    public int LaneCount => _lanes.Length;
    public Task Finished => _finished.Task;
    public bool IsPaused => _paused;

    public FileTransferSession(string id, bool receiving, string deviceId, string deviceName, int lanes, XferLane main,
        Action<TransferUpdate> report, CancellationToken life, string here = "on the PC", string there = "on the phone")
    {
        Id = id; Receiving = receiving; DeviceId = deviceId; DeviceName = deviceName;
        _lanes = new XferLane?[Math.Clamp(lanes, 1, MaxLanes)];
        _lanes[0] = main;
        _report = report;
        _cts = CancellationTokenSource.CreateLinkedTokenSource(life);
        _here = here; _there = there;
    }

    /// <summary>Adds lane <paramref name="index"/> before the transfer starts. False if it isn't expected or already there.</summary>
    public bool TryAddLane(int index, XferLane lane)
    {
        lock (_gate)
        {
            if (_started || index <= 0 || index >= _lanes.Length || _lanes[index] != null) return false;
            _lanes[index] = lane;
            return true;
        }
    }

    /// <summary>Lanes that joined so far (always includes 0).</summary>
    public int[] JoinedLanes() { lock (_gate) return Enumerable.Range(0, _lanes.Length).Where(i => _lanes[i] != null).ToArray(); }

    private XferLane Main => _lanes[0]!;

    // ---- controls (any thread) ----

    public bool Pause()
    {
        lock (_gate)
        {
            if (_done || _paused || _cancel != 0) return false;
            _paused = true; _pausedHere = true;
            _resume = new(TaskCreationOptions.RunContinuationsAsynchronously);
        }
        _ = SendControlAsync("pause");
        Report("paused");
        return true;
    }

    public bool Resume()
    {
        lock (_gate)
        {
            if (_done || !_paused || _cancel != 0) return false;
            _paused = false;
            _resume.TrySetResult();
        }
        _ = SendControlAsync("resume");
        Report("running");
        return true;
    }

    public bool Cancel()
    {
        if (_done || Interlocked.CompareExchange(ref _cancel, 1, 0) != 0) return false;
        lock (_gate) _resume.TrySetResult();
        _ = Task.Run(async () =>
        {
            var msg = new JsonObject { ["t"] = "cancel" };
            if (Receiving) msg["saved"] = Volatile.Read(ref _saved);
            await SendControlAsync(msg).ConfigureAwait(false);
            _cancelSent.TrySetResult();
            // The receiver waits a moment for the sender to stop, so closing doesn't reset data still on its way.
            if (Receiving) _cts.CancelAfter(TimeSpan.FromSeconds(2)); else _cts.Cancel();
        });
        return true;
    }

    /// <summary>Cancels without telling the other side (the phone disconnected, or the app is closing).</summary>
    public void Abort() { try { _cts.Cancel(); } catch (ObjectDisposedException) { } }

    private Task SendControlAsync(string t) => SendControlAsync(new JsonObject { ["t"] = t });

    private async Task SendControlAsync(JsonObject m)
    {
        try { await Main.WriteJsonAsync(m, CancellationToken.None).WaitAsync(TimeSpan.FromSeconds(2)).ConfigureAwait(false); }
        catch (Exception) { /* the lane is gone; cancel still happens locally */ }
    }

    private void OnRemote(JsonObject m)
    {
        var t = Msg.OptStr(m, "t");
        if (t == "cancel" && (m["saved"] as JsonValue)?.TryGetValue<int>(out var n) == true) _remoteSaved = n;
        switch (t)
        {
            case "pause":
                lock (_gate)
                {
                    if (_paused || _done) return;
                    _paused = true; _pausedHere = false;
                    _resume = new(TaskCreationOptions.RunContinuationsAsynchronously);
                }
                Report("paused");
                break;
            case "resume":
                lock (_gate)
                {
                    if (!_paused) return;
                    _paused = false;
                    _resume.TrySetResult();
                }
                Report("running");
                break;
            case "cancel":
                if (Interlocked.CompareExchange(ref _cancel, 2, 0) == 0) { lock (_gate) _resume.TrySetResult(); _cts.Cancel(); }
                break;
        }
    }

    /// <summary>Phone side of a download: says which lanes it opened, so the sender can start.</summary>
    public Task SendStartAsync(IReadOnlyList<int> lanes) =>
        Main.WriteJsonAsync(new JsonObject { ["t"] = "start", ["lanes"] = new JsonArray(lanes.Select(i => (JsonNode)i).ToArray()) }, _cts.Token);

    // ---- sending ----

    /// <summary>Sends <paramref name="files"/> over the lanes in <paramref name="lanes"/>.</summary>
    public async Task<JsonArray?> SendAsync(IReadOnlyList<OutgoingFile> files, IReadOnlyList<int> lanes)
    {
        var ct = _cts.Token;
        Begin(lanes);
        _count = files.Count;
        _total = files.Sum(f => f.Size);
        _name = files.Count > 0 ? files[0].Name : "";
        using var reporter = StartReporter();
        try
        {
            var list = new JsonArray();
            foreach (var f in files) list.Add(new JsonObject { ["name"] = f.Name, ["size"] = f.Size });
            await Main.WriteJsonAsync(new JsonObject { ["t"] = "files", ["files"] = list, ["total"] = _total, ["lanes"] = new JsonArray(_active.Select(i => (JsonNode)i).ToArray()) }, ct).ConfigureAwait(false);
            if (await Main.ReadIdleAsync(ct).ConfigureAwait(false) != XferLane.KindJson) throw new ProtocolException("bad_msg", "Expected go");
            var go = Main.LastJson();
            if (Msg.OptStr(go, "t") == "error") throw new RemoteFailure(Msg.OptStr(go, "message") ?? "The other side refused the files.");
            if (Msg.OptStr(go, "t") != "go") throw new ProtocolException("bad_msg", "Expected go");

            var reply = new TaskCompletionSource<JsonObject>(TaskCreationOptions.RunContinuationsAsynchronously);
            var control = SenderControlLoopAsync(reply, ct);
            var chunks = Channel.CreateBounded<(byte[] buf, int len)>(new BoundedChannelOptions(_active.Length * 2) { SingleWriter = true });
            var reader = ReadFilesAsync(files, chunks.Writer, ct);
            var workers = _active.Select(i => LaneSenderAsync(_lanes[i]!, chunks.Reader, ct)).ToList();
            await WhenAllOrFirstFailure([reader, .. workers], control).ConfigureAwait(false);
            // Everything is sent; wait for the receiver to confirm it saved all of it.
            var done = await reply.Task.WaitAsync(ct).ConfigureAwait(false);
            Finish("done", $"{files.Count} file{(files.Count == 1 ? "" : "s")} saved {_there}", null);
            return done["saved"] as JsonArray;
        }
        catch (Exception e)
        {
            FinishWithError(e, _remoteSaved > 0 ? $"{_remoteSaved} of {files.Count} saved" : null);
            return null;
        }
        finally { _done = true; _finished.TrySetResult(); }
    }

    private async Task ReadFilesAsync(IReadOnlyList<OutgoingFile> files, ChannelWriter<(byte[], int)> chunks, CancellationToken ct)
    {
        try
        {
            for (int i = 0; i < files.Count; i++)
            {
                var f = files[i];
                _index = i; _name = f.Name;
                if (f.Size == 0) continue;
                await using var s = f.Open();
                long off = 0;
                while (off < f.Size)
                {
                    int want = (int)Math.Min(XferLane.Chunk, f.Size - off);
                    var buf = _buffers.Rent();
                    try
                    {
                        int got = 0;
                        while (got < want)
                        {
                            int n = await s.ReadAsync(buf.AsMemory(XferLane.ChunkHeader + got, want - got), ct).ConfigureAwait(false);
                            if (n <= 0) throw new ProtocolException("file_changed", $"{f.Name} got shorter while sending.");
                            got += n;
                        }
                        XferLane.PutChunkHeader(buf, i, off);
                        await chunks.WriteAsync((buf, XferLane.ChunkHeader + want), ct).ConfigureAwait(false);
                    }
                    catch { _buffers.Return(buf); throw; }
                    off += want;
                }
            }
            chunks.Complete();
        }
        catch (Exception e) { chunks.TryComplete(e); throw; }
    }

    private async Task LaneSenderAsync(XferLane lane, ChannelReader<(byte[] buf, int len)> chunks, CancellationToken ct)
    {
        while (true)
        {
            await WaitWhilePausedAsync(lane, ct).ConfigureAwait(false);
            if (_cancel != 0) throw new OperationCanceledException();
            (byte[] buf, int len) item;
            using (var wait = CancellationTokenSource.CreateLinkedTokenSource(ct))
            {
                wait.CancelAfter(PingEvery);
                try
                {
                    if (!await chunks.WaitToReadAsync(wait.Token).ConfigureAwait(false)) break;
                }
                catch (OperationCanceledException) when (!ct.IsCancellationRequested)
                {
                    await lane.WriteJsonAsync(new JsonObject { ["t"] = "ping" }, ct).ConfigureAwait(false);
                    continue;
                }
                if (!chunks.TryRead(out item)) continue;
            }
            try
            {
                await lane.WriteChunkAsync(item.buf, item.len, ct).ConfigureAwait(false);
                _rate.Add(item.len - XferLane.ChunkHeader);
                Interlocked.Add(ref _bytes, item.len - XferLane.ChunkHeader);
            }
            finally { _buffers.Return(item.buf); }
        }
        await lane.WriteJsonAsync(new JsonObject { ["t"] = "end" }, ct).ConfigureAwait(false);
    }

    private async Task WaitWhilePausedAsync(XferLane lane, CancellationToken ct)
    {
        while (_paused && _cancel == 0)
        {
            Task resume;
            lock (_gate) resume = _resume.Task;
            if (await Task.WhenAny(resume, Task.Delay(PingEvery, ct)).ConfigureAwait(false) != resume)
            {
                ct.ThrowIfCancellationRequested();
                await lane.WriteJsonAsync(new JsonObject { ["t"] = "ping" }, ct).ConfigureAwait(false);
            }
        }
    }

    /// <summary>Reads lane 0 while sending: acks, pause/resume/cancel, and the final reply.</summary>
    private async Task SenderControlLoopAsync(TaskCompletionSource<JsonObject> reply, CancellationToken ct)
    {
        try
        {
            while (true)
            {
                if (await Main.ReadIdleAsync(ct).ConfigureAwait(false) != XferLane.KindJson) throw new ProtocolException("bad_msg", "Unexpected data from the receiver");
                var m = Main.LastJson();
                var t = Msg.OptStr(m, "t");
                if (t == "done") { reply.TrySetResult(m); return; }
                if (t == "error") throw new RemoteFailure(Msg.OptStr(m, "message") ?? "The other side couldn't save the files.");
                OnRemote(m);
            }
        }
        catch (Exception e)
        {
            reply.TrySetException(e);
            throw;
        }
    }

    // ---- receiving ----

    private sealed class FileState(string name, long size)
    {
        public readonly string Name = name;
        public readonly long Size = size;
        public readonly int Chunks = (int)((size + XferLane.Chunk - 1) / XferLane.Chunk);
        public readonly System.Collections.BitArray Got = new((int)((size + XferLane.Chunk - 1) / XferLane.Chunk));
        public int Received;
        public IIncomingFile? Out;
        public string? Saved;
        public bool Failed;
    }

    /// <summary>Receives a batch into <paramref name="sink"/>. <paramref name="expectLanes"/>: the lanes this side opened, if it chose them.</summary>
    public async Task<IReadOnlyList<string>> ReceiveAsync(IFileSink sink, IReadOnlyList<int>? expectLanes = null)
    {
        var ct = _cts.Token;
        FileState[] files = [];
        using var reporter = StartReporter();
        try
        {
            if (await Main.ReadIdleAsync(ct).ConfigureAwait(false) != XferLane.KindJson) throw new ProtocolException("bad_msg", "Expected the file list");
            var m = Main.LastJson();
            if (Msg.OptStr(m, "t") == "error") throw new RemoteFailure(Msg.OptStr(m, "message") ?? "The other side stopped the transfer.");
            if (Msg.OptStr(m, "t") != "files" || m["files"] is not JsonArray arr) throw new ProtocolException("bad_msg", "Expected the file list");
            if (arr.Count > MaxFiles) throw new ProtocolException("too_many", "Too many files at once.");
            files = arr.Select(n =>
            {
                var o = n as JsonObject ?? throw new ProtocolException("bad_msg", "Bad file entry");
                var size = (o["size"] as JsonValue)?.TryGetValue<long>(out var s) == true ? s : -1;
                if (size < 0 || size > (1L << 40)) throw new ProtocolException("bad_msg", "Bad file size");
                return new FileState(Msg.OptStr(o, "name") ?? "file", size);
            }).ToArray();
            var lanes = (m["lanes"] as JsonArray)?.Select(n => (n as JsonValue)?.TryGetValue<int>(out var i) == true ? i : -1).Distinct().ToArray() ?? [0];
            var joined = JoinedLanes();
            if (!lanes.Contains(0) || lanes.Any(i => !joined.Contains(i)) || (expectLanes != null && !lanes.Order().SequenceEqual(expectLanes.Order())))
                throw new ProtocolException("bad_msg", "The transfer's connections don't match.");
            Begin(lanes);
            _count = files.Length;
            _total = files.Sum(f => f.Size);
            _name = files.FirstOrDefault()?.Name ?? "";
            sink.Prepare(files.Select(f => (f.Name, f.Size)).ToList(), _total);
            // Empty files have no chunks: save them now.
            for (int i = 0; i < files.Length; i++)
                if (files[i].Size == 0) { var o = sink.Begin(i, files[i].Name, 0); files[i].Saved = o.Commit(); _saved++; }
            await Main.WriteJsonAsync(new JsonObject { ["t"] = "go" }, ct).ConfigureAwait(false);

            var mainData = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
            var control = LaneReceiverAsync(Main, files, sink, mainData, ct);
            var others = _active.Where(i => i != 0).Select(i => LaneReceiverAsync(_lanes[i]!, files, sink, null, ct)).ToList();
            var acks = StartAcks(ct);
            try { await WhenAllOrFirstFailure([mainData.Task, .. others], control).ConfigureAwait(false); }
            finally { acks.Dispose(); }
            if (files.Any(f => f.Saved == null)) throw new ProtocolException("incomplete", "Some file data never arrived.");
            var saved = files.Select(f => f.Saved!).ToList();
            await Main.WriteJsonAsync(new JsonObject { ["t"] = "done", ["saved"] = new JsonArray(saved.Select(p => (JsonNode)Path.GetFileName(p)).ToArray()) }, ct).ConfigureAwait(false);
            Finish("done", $"{files.Length} file{(files.Length == 1 ? "" : "s")} saved", saved.LastOrDefault());
            // Give the sender a moment to read "done" before the connection closes.
            try { await Task.Delay(300, ct).ConfigureAwait(false); } catch (OperationCanceledException) { }
            return saved;
        }
        catch (Exception e)
        {
            foreach (var f in files)
                lock (f) { if (f.Saved == null) { f.Failed = true; f.Out?.Abort(); f.Out = null; } }
            var kept = files.Count(f => f.Saved != null);
            if (_cancel == 0 && (e is ProtocolException or UnauthorizedAccessException || IsLocalIo(e)))
            {
                var msg = e is ProtocolException pe ? pe.Message : e is UnauthorizedAccessException ? "Windows refused to save the file." : "The PC couldn't write the file: " + e.Message;
                try { await Main.WriteJsonAsync(Msg.Error("save_failed", msg), CancellationToken.None).WaitAsync(TimeSpan.FromSeconds(2)).ConfigureAwait(false); } catch (Exception) { }
            }
            FinishWithError(e, kept > 0 ? $"{kept} of {files.Length} saved" : null);
            return files.Where(f => f.Saved != null).Select(f => f.Saved!).ToList();
        }
        finally { _done = true; _finished.TrySetResult(); }
    }

    private static bool IsLocalIo(Exception e) => e is IOException && e.InnerException is not System.Net.Sockets.SocketException && e is not EndOfStreamException && e.Message != "The connection closed.";

    private async Task LaneReceiverAsync(XferLane lane, FileState[] files, IFileSink sink, TaskCompletionSource? dataEnded, CancellationToken ct)
    {
        while (true)
        {
            var kind = await lane.ReadIdleAsync(ct).ConfigureAwait(false);
            if (kind == XferLane.KindChunk)
            {
                if (dataEnded?.Task.IsCompleted == true) throw new ProtocolException("bad_msg", "Data after end");
                var rec = lane.Last.Span;
                if (rec.Length < XferLane.ChunkHeader - 1) throw new ProtocolException("bad_msg", "Bad chunk");
                int fi = BinaryPrimitives.ReadInt32BigEndian(rec);
                long off = BinaryPrimitives.ReadInt64BigEndian(rec[4..]);
                var data = lane.Last[(XferLane.ChunkHeader - 1)..];
                if (fi < 0 || fi >= files.Length) throw new ProtocolException("bad_msg", "Bad chunk");
                var f = files[fi];
                if (off < 0 || off % XferLane.Chunk != 0 || off >= f.Size || data.Length != (int)Math.Min(XferLane.Chunk, f.Size - off))
                    throw new ProtocolException("bad_msg", "Bad chunk");
                if (_cancel != 0) continue; // draining until the sender stops
                int ci = (int)(off / XferLane.Chunk);
                IIncomingFile o;
                lock (f)
                {
                    if (f.Failed) throw new OperationCanceledException();
                    if (f.Got[ci]) throw new ProtocolException("bad_msg", "Chunk sent twice");
                    f.Got[ci] = true;
                    o = f.Out ??= sink.Begin(fi, f.Name, f.Size);
                }
                o.Write(off, data.Span);
                _rate.Add(data.Length);
                Interlocked.Add(ref _bytes, data.Length);
                bool complete;
                lock (f) complete = ++f.Received == f.Chunks;
                if (complete)
                {
                    lock (f) { f.Saved = o.Commit(); f.Out = null; }
                    Interlocked.Increment(ref _saved);
                    _index = Math.Max(_index, fi);
                    _name = Path.GetFileName(f.Saved);
                }
                else if (fi > _index) { _index = fi; _name = f.Name; }
            }
            else if (kind == XferLane.KindJson)
            {
                var m = lane.LastJson();
                var t = Msg.OptStr(m, "t");
                if (t == "ping") continue;
                if (t == "end")
                {
                    if (dataEnded == null) return;
                    dataEnded.TrySetResult();
                    continue;
                }
                if (dataEnded == null) throw new ProtocolException("bad_msg", "Unexpected message");
                if (t == "error") throw new RemoteFailure(Msg.OptStr(m, "message") ?? "The other side stopped the transfer.");
                OnRemote(m);
            }
            else throw new ProtocolException("bad_msg", "Unknown record");
        }
    }

    private sealed class Stopper(CancellationTokenSource cts) : IDisposable
    {
        public void Dispose() { try { cts.Cancel(); } catch (ObjectDisposedException) { } cts.Dispose(); }
    }

    private IDisposable StartAcks(CancellationToken ct)
    {
        var stop = CancellationTokenSource.CreateLinkedTokenSource(ct);
        _ = Task.Run(async () =>
        {
            try
            {
                using var timer = new PeriodicTimer(TimeSpan.FromSeconds(1));
                while (await timer.WaitForNextTickAsync(stop.Token).ConfigureAwait(false))
                    await Main.WriteJsonAsync(new JsonObject { ["t"] = "ack", ["n"] = Interlocked.Read(ref _bytes) }, stop.Token).ConfigureAwait(false);
            }
            catch (Exception) { }
        });
        return new Stopper(stop);
    }

    // ---- shared ----

    private void Begin(IReadOnlyList<int> lanes)
    {
        lock (_gate)
        {
            _started = true;
            _active = lanes.Where(i => i >= 0 && i < _lanes.Length && _lanes[i] != null).Distinct().ToArray();
        }
    }

    /// <summary>
    /// Waits for all <paramref name="work"/>. If anything fails, gives lane 0 a moment to deliver a cancel
    /// (lanes are separate connections, so a closed lane can arrive before the cancel message), then stops everything.
    /// </summary>
    private async Task WhenAllOrFirstFailure(List<Task> work, Task control)
    {
        var pending = new List<Task>(work) { control };
        int left = work.Count;
        while (left > 0)
        {
            var t = await Task.WhenAny(pending).ConfigureAwait(false);
            pending.Remove(t);
            if (t != control && t.IsCompletedSuccessfully) { left--; continue; }
            if (t == control && t.IsCompletedSuccessfully) continue; // sender: final reply arrived early (an error); handled by caller
            if (_cancel == 0 && t != control) await Task.WhenAny(control, Task.Delay(1000)).ConfigureAwait(false);
            if (_cancel == 1) await Task.WhenAny(_cancelSent.Task, Task.Delay(2000)).ConfigureAwait(false);
            _cts.Cancel();
            if (_cancel != 0) throw new OperationCanceledException();
            await t.ConfigureAwait(false); // rethrows
            throw new IOException("The connection closed.");
        }
        _ = control.ContinueWith(_ => { }, TaskScheduler.Default); // observed; it ends when the connection closes
    }

    private void FinishWithError(Exception e, string? kept)
    {
        try { _cts.Cancel(); } catch (ObjectDisposedException) { }
        if (_cancel != 0)
        {
            var who = _cancel == 1 ? $"Cancelled {_here}" : $"Cancelled {_there}";
            Finish("cancelled", kept != null ? $"{who} · {kept}" : who, null);
            return;
        }
        var why = e switch
        {
            RemoteFailure r => r.Message,
            ProtocolException p => p.Message,
            TimeoutException => "The other side stopped responding.",
            UnauthorizedAccessException => "Windows refused access to the file.",
            FileNotFoundException => $"Couldn't read {_name}.",
            OperationCanceledException => "The phone disconnected.",
            _ => "The connection dropped.",
        };
        Finish("failed", kept != null ? $"{why} ({kept})" : why, null);
    }

    private void Finish(string state, string? detail, string? saved)
    {
        _done = true;
        _report(new TransferUpdate(DeviceId, DeviceName, Id, Receiving, _name, Math.Min(_index, Math.Max(0, _count - 1)), _count,
            Interlocked.Read(ref _bytes), Math.Max(_total, _bytes), _rate.Average, state, detail, saved, _active.Length));
    }

    private void Report(string state)
    {
        if (_done) return;
        var detail = state == "paused" ? (_pausedHere ? $"Paused {_here}" : $"Paused {_there}") : null;
        _report(new TransferUpdate(DeviceId, DeviceName, Id, Receiving, _name, _index, _count,
            Interlocked.Read(ref _bytes), Math.Max(_total, _bytes), state == "paused" ? 0 : _rate.Current, state, detail, null, _active.Length));
    }

    private IDisposable StartReporter()
    {
        var stop = new CancellationTokenSource();
        _ = Task.Run(async () =>
        {
            try
            {
                using var timer = new PeriodicTimer(TimeSpan.FromMilliseconds(250));
                while (await timer.WaitForNextTickAsync(stop.Token).ConfigureAwait(false))
                    if (_started && !_done) Report(_paused ? "paused" : "running");
            }
            catch (OperationCanceledException) { }
        });
        return new Stopper(stop);
    }

    private sealed class RemoteFailure(string message) : Exception(message);
}

/// <summary>Speed over the last two seconds, plus the average since the first byte.</summary>
public sealed class RateMeter
{
    private readonly System.Diagnostics.Stopwatch _sw = new();
    private readonly Queue<(long ms, long bytes)> _samples = new();
    private long _bytes;

    public void Add(long n)
    {
        lock (_samples)
        {
            if (!_sw.IsRunning) _sw.Start();
            _bytes += n;
            _samples.Enqueue((_sw.ElapsedMilliseconds, _bytes));
            while (_samples.Count > 2 && _samples.Peek().ms < _sw.ElapsedMilliseconds - 2000) _samples.Dequeue();
        }
    }

    public double Current
    {
        get
        {
            lock (_samples)
            {
                if (!_sw.IsRunning || _samples.Count == 0) return 0;
                long now = _sw.ElapsedMilliseconds;
                var (ms0, b0) = _samples.Peek();
                if (now - _samples.Last().ms > 1500) return 0; // stalled
                if (_samples.Count < 2) return Average;
                return (_bytes - b0) / Math.Max(0.05, (now - ms0) / 1000.0);
            }
        }
    }

    public double Average { get { lock (_samples) return _sw.IsRunning ? _bytes / Math.Max(0.05, _sw.Elapsed.TotalSeconds) : 0; } }
}

public static class SafeNames
{
    private static readonly HashSet<string> Reserved = new(StringComparer.OrdinalIgnoreCase)
    {
        "CON", "PRN", "AUX", "NUL", "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
    };
    private static readonly char[] Bad = ['<', '>', ':', '"', '/', '\\', '|', '?', '*'];

    /// <summary>Turns a name sent by the phone into a plain file name: no folders, no device names, no odd characters.</summary>
    public static string Clean(string? name)
    {
        var raw = (name ?? "").Replace('\\', '/');
        raw = raw[(raw.LastIndexOf('/') + 1)..];
        var sb = new StringBuilder(raw.Length);
        foreach (var ch in raw) sb.Append(ch < 32 || Array.IndexOf(Bad, ch) >= 0 ? '_' : ch);
        var s = sb.ToString().Trim().TrimEnd('.', ' ').TrimStart('.');
        if (s.Length == 0) s = "file";
        var stem = Path.GetFileNameWithoutExtension(s);
        var ext = Path.GetExtension(s);
        if (Reserved.Contains(stem)) stem = "_" + stem;
        if (ext.Length > 20) ext = ext[..20];
        if (stem.Length > 120) stem = stem[..120];
        return stem + ext;
    }

    /// <summary>"name.ext", or "name (2).ext" etc. if that already exists.</summary>
    public static string Unique(string dir, string name)
    {
        var path = Path.Combine(dir, name);
        if (!File.Exists(path)) return path;
        var stem = Path.GetFileNameWithoutExtension(name);
        var ext = Path.GetExtension(name);
        for (int i = 2; i < 10_000; i++)
        {
            path = Path.Combine(dir, $"{stem} ({i}){ext}");
            if (!File.Exists(path)) return path;
        }
        return Path.Combine(dir, $"{stem} ({Guid.NewGuid():N}){ext}");
    }
}
