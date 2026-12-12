package com.deskdeck.app.net

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.BitSet
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** A file the phone sends. [open] is called once, when its turn comes. */
interface OutgoingFile {
    val name: String
    val size: Long
    fun open(): InputStream
}

/** Where files from the PC are written. */
interface IncomingFiles {
    fun begin(name: String, size: Long): IncomingFile
}

interface IncomingFile {
    /** Writes data[off, off+len) at [offset]. Called from several threads at once, for different offsets. */
    fun write(offset: Long, data: ByteArray, off: Int, len: Int)
    /** Makes the file visible (for example in Downloads). Returns something to open it with later. */
    fun commit(): SavedFile
    /** Removes the partial file. */
    fun abort()
}

data class SavedFile(val name: String, val ref: String)

enum class TransferState { RUNNING, PAUSED, DONE, FAILED, CANCELLED }

/** One batch of files in one direction, for the transfers list. */
data class Transfer(
    val id: String,
    val incoming: Boolean,
    val name: String,
    val index: Int,
    val count: Int,
    val bytes: Long,
    val total: Long,
    /** Current speed while running (last two seconds); the average once finished. */
    val bytesPerSec: Double,
    val state: TransferState,
    val detail: String? = null,
    val saved: List<SavedFile> = emptyList(),
    /** Parallel connections in use. */
    val lanes: Int = 1,
) {
    val active get() = state == TransferState.RUNNING || state == TransferState.PAUSED
}

/**
 * One connection ("lane") of a file transfer: AES-GCM records of up to 512 KiB of file data, each with
 * its own keys. Plaintext starts with a kind byte: 1 = JSON, 3 = chunk ([3][file: 4 bytes][offset: 8 bytes][data]).
 * Writes from several threads are serialised; each record goes to the socket in one write.
 */
class XferLane internal constructor(private val c: PcProtocol.Connected, private val chan: SecureChannel) : Closeable {
    private val input: DataInputStream = c.input
    private val output: OutputStream
    // Buffers grow to what's actually used, so a lane that only sends never holds big read buffers.
    private var rec = ByteArray(4096)
    private var plainIn = ByteArray(4096)
    private var out = ByteArray(4096)
    private val writeLock = Any()
    @Volatile private var closed = false

    init {
        c.output.flush()
        output = c.link.output // records are written whole, so no extra buffering
    }

    /** Length of the last record's content (after the kind byte). */
    var lastLen = 0; private set
    /** The last record's plaintext; content starts at index 1. */
    val lastData: ByteArray get() = plainIn

    /** Reads one record and returns its kind. */
    fun read(): Int {
        val len = input.readInt()
        if (len < 25 || len > MAX_RECORD) throw ProtocolError("too_big", "Record length out of range")
        if (rec.size < len) { rec = ByteArray(MAX_RECORD); plainIn = ByteArray(MAX_PLAIN) }
        input.readFully(rec, 0, len)
        val n = chan.openInto(rec, len, plainIn)
        lastLen = n - 1
        return plainIn[0].toInt()
    }

    fun lastJson(): JsonObject = Wire.parse(plainIn.copyOfRange(1, 1 + lastLen))

    fun writeJson(o: JsonObject) {
        val b = Wire.bytes(o)
        val p = ByteArray(b.size + 1)
        p[0] = KIND_JSON
        System.arraycopy(b, 0, p, 1, b.size)
        write(p, p.size)
    }

    /** Sends plain[0, len), whose first [CHUNK_HEADER] bytes were filled by [putChunkHeader]. */
    fun writeChunk(plain: ByteArray, len: Int) = write(plain, len)

    private fun write(plain: ByteArray, len: Int) = synchronized(writeLock) {
        if (closed) throw IOException("Transfer closed")
        if (out.size < len + 28) out = ByteArray(if (len > 4096) MAX_RECORD + 4 else len + 28)
        val n = chan.sealInto(plain, 0, len, out, 4)
        ByteBuffer.wrap(out, 0, 4).putInt(n)
        output.write(out, 0, n + 4)
        output.flush()
    }

    override fun close() { closed = true; c.close() }

    companion object {
        const val CHUNK = 512 * 1024
        const val CHUNK_HEADER = 13
        const val MAX_PLAIN = CHUNK + CHUNK_HEADER
        const val MAX_RECORD = MAX_PLAIN + 24
        const val KIND_JSON: Byte = 1
        const val KIND_CHUNK: Byte = 3

        fun putChunkHeader(buf: ByteArray, file: Int, offset: Long) {
            buf[0] = KIND_CHUNK
            ByteBuffer.wrap(buf, 1, 12).putInt(file).putLong(offset)
        }
    }
}

/** Speed over the last two seconds, plus the average since the first byte. */
class RateMeter {
    private val samples = ArrayDeque<LongArray>()
    private var t0 = 0L
    private var bytes = 0L

    @Synchronized fun add(n: Long) {
        val now = System.nanoTime() / 1_000_000
        if (t0 == 0L) t0 = now
        bytes += n
        samples.addLast(longArrayOf(now, bytes))
        while (samples.size > 2 && samples.first()[0] < now - 2000) samples.removeFirst()
    }

    @get:Synchronized val current: Double get() {
        if (samples.isEmpty()) return 0.0
        val now = System.nanoTime() / 1_000_000
        if (now - samples.last()[0] > 1500) return 0.0 // stalled
        if (samples.size < 2) return average
        val first = samples.first()
        return (bytes - first[1]) / ((now - first[0]) / 1000.0).coerceAtLeast(0.05)
    }

    @get:Synchronized val average: Double get() =
        if (t0 == 0L) 0.0 else bytes / ((System.nanoTime() / 1_000_000 - t0) / 1000.0).coerceAtLeast(0.05)
}

/**
 * One batch of files over one or more lanes. Same protocol as the PC (Transfers.cs):
 * ```
 * sender → files {files:[{name,size}], total, lanes:[…]}     receiver → go | error
 * sender → chunks on every lane, then end on every lane         receiver → ack {n} about once a second
 * receiver → done {saved:[…]} | error                           either → pause | resume | cancel (lane 0)
 * ```
 * One reader goes through the files in order and hands 512 KiB chunks to the lanes, which encrypt and send in
 * parallel (one thread each, so every CPU core can help); the receiver writes each chunk at its offset.
 */
class TransferSession internal constructor(
    /** The PC's id for this transfer. */
    val id: String,
    /** Our id in the transfers list. */
    private val localId: String,
    val receiving: Boolean,
    laneCount: Int,
    main: XferLane,
    private val report: (Transfer) -> Unit,
) : Closeable {
    private val lanes = arrayOfNulls<XferLane>(laneCount.coerceIn(1, MAX_LANES)).also { it[0] = main }
    private val main get() = lanes[0]!!
    private val gate = Any()
    /** Released when a pause ends (or the transfer is cancelled). */
    @Volatile private var resumed = CountDownLatch(0)
    @Volatile private var started = false
    @Volatile private var paused = false
    @Volatile private var pausedHere = false
    @Volatile private var done = false
    private val cancel = AtomicInteger(0) // 1 = cancelled here, 2 = cancelled on the PC
    private val savedCount = AtomicInteger(0) // receiver: files saved so far
    @Volatile private var remoteSaved = -1 // sender: how many the PC said it kept when it cancelled
    private val cancelSent = CountDownLatch(1)
    private val bytes = AtomicLong()
    @Volatile private var total = 0L
    @Volatile private var count = 0
    @Volatile private var index = 0
    @Volatile private var name = ""
    @Volatile private var active = intArrayOf(0)
    private val rate = RateMeter()
    @Volatile private var ackBytes = 0L
    @Volatile private var ackAt = 0L
    private val failure = AtomicReference<Throwable?>(null)
    private val finished = CountDownLatch(1)
    private val controlEnded = CountDownLatch(1)
    private val workLeft = AtomicInteger(0)
    private val threads = java.util.Collections.synchronizedList(mutableListOf<Thread>())
    private val control = Executors.newSingleThreadExecutor { r -> Thread(r, "xfer-control").apply { isDaemon = true } }

    val laneCount get() = lanes.size
    val isPaused get() = paused

    /**
     * [time in ms, bytes]: what the PC has confirmed receiving (when sending; from its acks, so data still
     * sitting in socket buffers doesn't count), or what has arrived here (when receiving). Time 0: nothing yet.
     */
    fun confirmed(): LongArray = if (receiving) longArrayOf(nowMs(), bytes.get()) else longArrayOf(ackAt, ackBytes)

    fun addLane(i: Int, lane: XferLane): Boolean = synchronized(gate) {
        if (started || i <= 0 || i >= lanes.size || lanes[i] != null) false else { lanes[i] = lane; true }
    }

    fun joinedLanes(): List<Int> = synchronized(gate) { lanes.indices.filter { lanes[it] != null } }

    // ---- controls (any thread; never block) ----

    fun pause(): Boolean {
        synchronized(gate) {
            if (done || paused || cancel.get() != 0) return false
            paused = true; pausedHere = true
            resumed = CountDownLatch(1)
        }
        sendControl("pause")
        publish(TransferState.PAUSED)
        return true
    }

    fun resume(): Boolean {
        synchronized(gate) {
            if (done || !paused || cancel.get() != 0) return false
            paused = false
            resumed.countDown()
        }
        sendControl("resume")
        publish(TransferState.RUNNING)
        return true
    }

    fun cancel(): Boolean {
        if (done || !cancel.compareAndSet(0, 1)) return false
        resumed.countDown()
        runCatching {
            control.execute {
                runCatching { main.writeJson(buildJsonObject { put("t", "cancel"); if (receiving) put("saved", savedCount.get()) }) }
                cancelSent.countDown()
                // The receiver waits a moment for the PC to stop, so closing doesn't reset data still on its way.
                if (receiving) { if (!finished.await(2, TimeUnit.SECONDS)) stopAll() } else stopAll()
            }
        }.onFailure { cancelSent.countDown(); stopAll() }
        return true
    }

    private fun sendControl(t: String) {
        runCatching { control.execute { runCatching { main.writeJson(buildJsonObject { put("t", t) }) } } }
    }

    private fun onRemote(m: JsonObject) {
        val t = Wire.str(m, "t")
        if (t == "cancel") (m["saved"] as? JsonPrimitive)?.intOrNull?.let { remoteSaved = it }
        when (t) {
            "ack" -> (m["n"] as? JsonPrimitive)?.longOrNull?.let { ackBytes = it; ackAt = nowMs() }
            "pause" -> {
                synchronized(gate) { if (paused || done) return; paused = true; pausedHere = false; resumed = CountDownLatch(1) }
                publish(TransferState.PAUSED)
            }
            "resume" -> {
                synchronized(gate) { if (!paused) return; paused = false; resumed.countDown() }
                publish(TransferState.RUNNING)
            }
            "cancel" -> if (cancel.compareAndSet(0, 2)) { resumed.countDown(); stopAll() }
        }
    }

    // ---- sending ----

    /** Sends [files] over [laneIdx]. Returns the names the PC saved them under, or null if it didn't finish. */
    fun send(files: List<OutgoingFile>, laneIdx: List<Int>): List<String>? {
        begin(laneIdx)
        count = files.size
        total = files.sumOf { it.size }
        name = files.firstOrNull()?.name ?: ""
        val reporter = startReporter()
        try {
            main.writeJson(buildJsonObject {
                put("t", "files")
                put("files", buildJsonArray { files.forEach { f -> addJsonObject { put("name", f.name); put("size", f.size) } } })
                put("total", total)
                put("lanes", buildJsonArray { active.forEach { add(it) } })
            })
            if (main.read() != XferLane.KIND_JSON.toInt()) throw ProtocolError("bad_msg", "Expected go")
            val go = main.lastJson()
            if (Wire.str(go, "t") == "error") throw RemoteFailure(Wire.str(go, "message") ?: "The PC refused the files.")
            if (Wire.str(go, "t") != "go") throw ProtocolError("bad_msg", "Expected go")

            var reply: JsonObject? = null
            val replied = CountDownLatch(1)
            spawn("xfer-control-in") {
                try {
                    while (true) {
                        if (main.read() != XferLane.KIND_JSON.toInt()) throw ProtocolError("bad_msg", "Unexpected data from the PC")
                        val m = main.lastJson()
                        when (Wire.str(m, "t")) {
                            "done" -> { ackBytes = total; ackAt = nowMs(); reply = m; return@spawn }
                            "error" -> throw RemoteFailure(Wire.str(m, "message") ?: "The PC couldn't save the files.")
                            else -> onRemote(m)
                        }
                    }
                } catch (e: Throwable) {
                    fail(e, fromControl = true)
                } finally {
                    replied.countDown()
                    controlEnded.countDown()
                }
            }
            val buffers = ArrayBlockingQueue<ByteArray>(active.size * 2 + 2)
            repeat(active.size * 2 + 2) { buffers.add(ByteArray(XferLane.MAX_PLAIN)) }
            val chunks = ArrayBlockingQueue<Pair<ByteArray, Int>>(active.size * 2)
            workLeft.set(1 + active.size)
            spawn("xfer-read") {
                try {
                    files.forEachIndexed { i, f ->
                        index = i; name = f.name
                        if (f.size == 0L) return@forEachIndexed
                        f.open().use { ins ->
                            var off = 0L
                            while (off < f.size) {
                                val want = minOf(XferLane.CHUNK.toLong(), f.size - off).toInt()
                                val buf = buffers.take()
                                var got = 0
                                while (got < want) {
                                    val n = ins.read(buf, XferLane.CHUNK_HEADER + got, want - got)
                                    if (n < 0) throw IOException("${f.name} got shorter while sending")
                                    got += n
                                }
                                XferLane.putChunkHeader(buf, i, off)
                                chunks.put(buf to XferLane.CHUNK_HEADER + want)
                                off += want
                            }
                        }
                    }
                    repeat(active.size) { chunks.put(END) }
                    workDone()
                } catch (e: Throwable) { fail(e) }
            }
            for (li in active) {
                val lane = lanes[li]!!
                spawn("xfer-lane-$li") {
                    try {
                        while (true) {
                            waitWhilePaused(lane)
                            if (cancel.get() != 0) throw Cancelled()
                            val item = chunks.poll(PING_MS, TimeUnit.MILLISECONDS)
                            if (item == null) { lane.writeJson(PING); continue }
                            if (item === END) break
                            try {
                                lane.writeChunk(item.first, item.second)
                                val n = (item.second - XferLane.CHUNK_HEADER).toLong()
                                bytes.addAndGet(n); rate.add(n)
                            } finally { buffers.put(item.first) }
                        }
                        lane.writeJson(buildJsonObject { put("t", "end") })
                        workDone()
                    } catch (e: Throwable) { fail(e) }
                }
            }
            finished.await()
            failure.get()?.let { throw it }
            // Everything is sent; wait for the PC to confirm it saved it all.
            replied.await()
            failure.get()?.let { throw it }
            val r = reply ?: throw IOException("The connection closed.")
            finish(TransferState.DONE, "${files.size} file${if (files.size == 1) "" else "s"} saved on the PC")
            return (r["saved"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
        } catch (e: Throwable) {
            finishWithError(e, if (remoteSaved > 0) "$remoteSaved of ${files.size} saved" else null)
            return null
        } finally {
            done = true
            reporter.interrupt()
            close()
        }
    }

    private fun waitWhilePaused(lane: XferLane) {
        while (paused && cancel.get() == 0) {
            if (!resumed.await(PING_MS, TimeUnit.MILLISECONDS) && paused) lane.writeJson(PING)
        }
    }

    // ---- receiving ----

    private class FileState(val name: String, val size: Long) {
        val chunks = ((size + XferLane.CHUNK - 1) / XferLane.CHUNK).toInt()
        val got = BitSet(chunks)
        var received = 0
        var out: IncomingFile? = null
        var saved: SavedFile? = null
        var failed = false
    }

    /** Phone side of a download: says which lanes it opened, so the PC can start. */
    fun sendStart(laneIdx: List<Int>) = main.writeJson(buildJsonObject { put("t", "start"); put("lanes", buildJsonArray { laneIdx.forEach { add(it) } }) })

    /** Receives a batch into [sink]. [expect]: the lanes this phone opened. */
    fun receive(sink: IncomingFiles, expect: List<Int>): List<SavedFile> {
        var files = emptyArray<FileState>()
        val reporter = startReporter()
        var acks: Thread? = null
        try {
            if (main.read() != XferLane.KIND_JSON.toInt()) throw ProtocolError("bad_msg", "Expected the file list")
            val m = main.lastJson()
            if (Wire.str(m, "t") == "error") throw RemoteFailure(Wire.str(m, "message") ?: "The PC stopped the transfer.")
            val arr = m["files"] as? JsonArray
            if (Wire.str(m, "t") != "files" || arr == null) throw ProtocolError("bad_msg", "Expected the file list")
            if (arr.size > MAX_FILES) throw ProtocolError("too_many", "Too many files at once")
            files = arr.map { n ->
                val o = n as? JsonObject ?: throw ProtocolError("bad_msg", "Bad file entry")
                val size = (o["size"] as? JsonPrimitive)?.longOrNull ?: -1
                if (size < 0 || size > (1L shl 40)) throw ProtocolError("bad_msg", "Bad file size")
                FileState(Wire.str(o, "name") ?: "file", size)
            }.toTypedArray()
            val laneList = (m["lanes"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }?.distinct() ?: listOf(0)
            if (laneList.sorted() != expect.sorted()) throw ProtocolError("bad_msg", "The transfer's connections don't match")
            begin(laneList)
            count = files.size
            total = files.sumOf { it.size }
            name = files.firstOrNull()?.name ?: ""
            files.forEach { f -> if (f.size == 0L) { f.saved = sink.begin(f.name, 0).commit(); savedCount.incrementAndGet() } }
            main.writeJson(buildJsonObject { put("t", "go") })

            workLeft.set(active.size)
            for (li in active) {
                val lane = lanes[li]!!
                spawn("xfer-lane-$li") { laneReceiver(lane, li == 0, files, sink) }
            }
            acks = spawn("xfer-acks") {
                try {
                    while (!done) {
                        Thread.sleep(1000)
                        main.writeJson(buildJsonObject { put("t", "ack"); put("n", bytes.get()) })
                    }
                } catch (_: Throwable) {}
            }
            finished.await()
            acks.interrupt()
            failure.get()?.let { throw it }
            if (files.any { it.saved == null }) throw ProtocolError("incomplete", "Some file data never arrived")
            val saved = files.map { it.saved!! }
            synchronized(gate) { done = true } // stops acks before the final reply
            main.writeJson(buildJsonObject { put("t", "done"); put("saved", buildJsonArray { saved.forEach { add(it.name) } }) })
            finish(TransferState.DONE, "${files.size} file${if (files.size == 1) "" else "s"} saved", saved)
            return saved
        } catch (e: Throwable) {
            acks?.interrupt()
            for (f in files) synchronized(f) { if (f.saved == null) { f.failed = true; f.out?.let { runCatching { it.abort() } }; f.out = null } }
            val kept = files.filter { it.saved != null }
            if (cancel.get() == 0 && e !is RemoteFailure && e !is Cancelled && isLocal(e)) {
                runCatching { main.writeJson(buildJsonObject { put("t", "error"); put("code", "save_failed"); put("message", "The phone couldn't save the file: ${e.message ?: "storage error"}") }) }
            }
            finishWithError(e, if (kept.isNotEmpty()) "${kept.size} of ${files.size} saved" else null, files.mapNotNull { it.saved })
            return files.mapNotNull { it.saved }
        } finally {
            done = true
            reporter.interrupt()
            close()
        }
    }

    private fun laneReceiver(lane: XferLane, isMain: Boolean, files: Array<FileState>, sink: IncomingFiles) {
        var dataEnded = false
        try {
            while (true) {
                when (lane.read()) {
                    XferLane.KIND_CHUNK.toInt() -> {
                        if (dataEnded) throw ProtocolError("bad_msg", "Data after end")
                        val d = lane.lastData
                        if (lane.lastLen < XferLane.CHUNK_HEADER - 1) throw ProtocolError("bad_msg", "Bad chunk")
                        val bb = ByteBuffer.wrap(d, 1, 12)
                        val fi = bb.int
                        val off = bb.long
                        val len = lane.lastLen - (XferLane.CHUNK_HEADER - 1)
                        val f = files.getOrNull(fi) ?: throw ProtocolError("bad_msg", "Bad chunk")
                        if (off < 0 || off % XferLane.CHUNK != 0L || off >= f.size || len.toLong() != minOf(XferLane.CHUNK.toLong(), f.size - off)) throw ProtocolError("bad_msg", "Bad chunk")
                        if (cancel.get() != 0) continue // draining until the PC stops
                        val ci = (off / XferLane.CHUNK).toInt()
                        val out = synchronized(f) {
                            if (f.failed) throw Cancelled()
                            if (f.got[ci]) throw ProtocolError("bad_msg", "Chunk sent twice")
                            f.got.set(ci)
                            f.out ?: sink.begin(f.name, f.size).also { f.out = it }
                        }
                        out.write(off, d, XferLane.CHUNK_HEADER, len)
                        bytes.addAndGet(len.toLong()); rate.add(len.toLong())
                        val complete = synchronized(f) { ++f.received == f.chunks }
                        if (complete) {
                            synchronized(f) { f.saved = out.commit(); f.out = null }
                            savedCount.incrementAndGet()
                            index = maxOf(index, fi); name = f.saved!!.name
                        } else if (fi > index) { index = fi; name = f.name }
                    }
                    XferLane.KIND_JSON.toInt() -> {
                        val m = lane.lastJson()
                        when (Wire.str(m, "t")) {
                            "ping", "ack" -> Unit
                            "end" -> {
                                if (dataEnded) throw ProtocolError("bad_msg", "End twice")
                                dataEnded = true
                                workDone()
                                if (!isMain) return
                            }
                            "error" -> if (isMain) throw RemoteFailure(Wire.str(m, "message") ?: "The PC stopped the transfer.") else throw ProtocolError("bad_msg", "Unexpected message")
                            else -> if (isMain) onRemote(m) else throw ProtocolError("bad_msg", "Unexpected message")
                        }
                    }
                    else -> throw ProtocolError("bad_msg", "Unknown record")
                }
            }
        } catch (e: Throwable) {
            if (!(isMain && dataEnded && done)) fail(e, fromControl = isMain)
        } finally {
            if (isMain) controlEnded.countDown()
        }
    }

    // ---- shared ----

    private fun begin(laneIdx: List<Int>) = synchronized(gate) {
        started = true
        active = laneIdx.filter { it in lanes.indices && lanes[it] != null }.distinct().toIntArray()
        if (0 !in active) throw ProtocolError("bad_msg", "Lane 0 missing")
    }

    private fun spawn(name: String, body: () -> Unit): Thread =
        thread(name = name, isDaemon = true) { body() }.also { threads += it }

    private fun workDone() { if (workLeft.decrementAndGet() == 0) finished.countDown() }

    /**
     * Records the first failure and stops everything. If a data lane failed, lane 0 gets a moment to deliver a
     * cancel first (lanes are separate connections, so a closed lane can arrive before the cancel message).
     */
    private fun fail(e: Throwable, fromControl: Boolean = false) {
        if (done && failure.get() == null && cancel.get() == 0 && finished.count == 0L) return
        if (!failure.compareAndSet(null, e)) return
        thread(isDaemon = true, name = "xfer-stop") {
            if (cancel.get() == 0 && !fromControl) controlEnded.await(1, TimeUnit.SECONDS)
            if (cancel.get() == 1) cancelSent.await(2, TimeUnit.SECONDS)
            stopAll()
            finished.countDown()
        }
    }

    /** Closes every lane and wakes every thread of this transfer. */
    private fun stopAll() {
        lanes.forEach { l -> l?.let { runCatching { it.close() } } }
        val me = Thread.currentThread()
        synchronized(threads) { threads.filter { it !== me }.forEach { it.interrupt() } }
        resumed.countDown()
    }

    override fun close() {
        done = true
        lanes.forEach { l -> l?.let { runCatching { it.close() } } }
        control.shutdown()
    }

    private fun isLocal(e: Throwable): Boolean =
        e is ProtocolError || (e is IOException && e !is SocketTimeoutException && e !is EOFException && e !is java.net.SocketException && e.message != "Transfer closed")

    private fun finishWithError(e: Throwable, kept: String?, saved: List<SavedFile> = emptyList()) {
        stopAll()
        val c = cancel.get()
        if (c != 0) {
            val who = if (c == 1) "Cancelled on the phone" else "Cancelled on the PC"
            finish(TransferState.CANCELLED, if (kept != null) "$who · $kept" else who, saved)
            return
        }
        val why = when (e) {
            is RemoteFailure -> e.message
            is ProtocolError -> e.message
            is SocketTimeoutException -> "The transfer stalled. Check the Wi-Fi."
            is Cancelled, is InterruptedException -> "The transfer stopped."
            is IOException -> e.message?.takeIf { it.isNotBlank() && isLocal(e) && !it.contains("Socket", true) && !it.contains("reset", true) } ?: "The connection dropped."
            else -> e.message
        } ?: "Transfer failed."
        finish(TransferState.FAILED, if (kept != null) "$why ($kept)" else why, saved)
    }

    private fun finish(state: TransferState, detail: String?, saved: List<SavedFile> = emptyList()) {
        done = true
        report(Transfer(localId, receiving, name, index.coerceAtMost((count - 1).coerceAtLeast(0)), count, bytes.get(), maxOf(total, bytes.get()), rate.average, state, detail, saved, active.size))
    }

    private fun publish(state: TransferState) {
        if (done) return
        val detail = if (state == TransferState.PAUSED) (if (pausedHere) "Paused on the phone" else "Paused on the PC") else null
        report(Transfer(localId, receiving, name, index, count, bytes.get(), maxOf(total, bytes.get()), if (state == TransferState.PAUSED) 0.0 else rate.current, state, detail, lanes = active.size))
    }

    private fun startReporter(): Thread = thread(isDaemon = true, name = "xfer-progress") {
        try {
            while (!done) {
                Thread.sleep(250)
                if (started && !done) publish(if (paused) TransferState.PAUSED else TransferState.RUNNING)
            }
        } catch (_: InterruptedException) {}
    }

    private class RemoteFailure(message: String?) : IOException(message)
    private class Cancelled : IOException("Cancelled")

    companion object {
        const val MAX_LANES = 8
        const val MAX_FILES = 10_000
        const val PING_MS = 10_000L
        private val PING = buildJsonObject { put("t", "ping") }
        private val END = ByteArray(0) to 0
        internal fun nowMs() = System.nanoTime() / 1_000_000
    }
}

object FileTransfer {
    /** Transfer protocol this app speaks (1.6+). */
    const val PROTOCOL = 2
    /** Batches smaller than this always use one connection. */
    const val SMALL_BATCH = 8L * 1024 * 1024
    /**
     * Parallel connections for a batch: one for small batches, otherwise [preferred] (what the speed test found
     * fastest on this Wi-Fi, four until it has run).
     */
    fun lanesFor(total: Long, preferred: Int = 4) = if (total < SMALL_BATCH) 1 else preferred.coerceIn(1, TransferSession.MAX_LANES)

    /**
     * Opens one transfer connection and returns it with the PC's first message. Socket buffer sizes are
     * left to Android: setting them by hand turns off its automatic tuning and caps Wi-Fi speed.
     */
    private fun connect(host: String, port: Int, deviceId: String, psk: ByteArray, extra: Map<String, Any>): Pair<XferLane, JsonObject> {
        val s = Socket()
        try {
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(host, port), 4000)
            s.soTimeout = PcProtocol.HANDSHAKE_TIMEOUT_MS
            val c = PcProtocol.Connected(SocketLink(s, Transport.WIFI), host)
            val chan = PcProtocol.authenticate(c, deviceId, psk, "xfer_hello", "deskdeck-xfer-v1", extra + ("xv" to PROTOCOL))
            val x = XferLane(c, chan)
            val kind = try { x.read() } catch (e: ProtocolError) {
                throw ProtocolError("refused", "The PC refused the transfer. Is the phone still connected?")
            }
            val first = x.lastJson()
            if (kind != XferLane.KIND_JSON.toInt() || Wire.str(first, "t") == "error")
                throw ProtocolError(Wire.str(first, "code") ?: "refused", Wire.str(first, "message") ?: "The PC refused the transfer")
            s.soTimeout = 30_000
            return x to first
        } catch (e: Exception) {
            runCatching { s.close() }
            throw e
        }
    }

    /** Opens lane 0 and the extra lanes the PC agreed to. Lanes that fail to open are just left out. */
    private fun openSession(
        host: String, port: Int, deviceId: String, psk: ByteArray, dir: String, offer: String?, lanes: Int,
        localId: String, report: (Transfer) -> Unit, extra: Map<String, Any> = emptyMap(),
    ): TransferSession {
        val (main, ready) = connect(host, port, deviceId, psk, buildMap { putAll(extra); put("dir", dir); put("lanes", lanes); if (offer != null) put("offer", offer) })
        if (Wire.str(ready, "t") != "xfer_ready" || ((ready["xv"] as? JsonPrimitive)?.intOrNull ?: 0) < PROTOCOL) {
            main.close()
            throw ProtocolError("update", "Update DeskDeck on the PC to 1.6 or newer to transfer files.")
        }
        val id = Wire.req(ready, "id")
        val n = ((ready["lanes"] as? JsonPrimitive)?.intOrNull ?: 1).coerceIn(1, lanes)
        val session = TransferSession(id, localId, dir == "down" || dir == "test_down", n, main, report)
        (1 until n).map { k ->
            thread(isDaemon = true, name = "xfer-open-$k") {
                runCatching {
                    val (lane, first) = connect(host, port, deviceId, psk, mapOf("dir" to "lane", "xfer" to id, "lane" to k))
                    if (Wire.str(first, "t") != "lane_ready" || !session.addLane(k, lane)) lane.close()
                }
            }
        }.forEach { it.join(8000) }
        return session
    }

    /** Sends [files] to the PC. Progress and the result go to [report]; [onSession] gets the session for pause/cancel. */
    fun upload(host: String, port: Int, deviceId: String, psk: ByteArray, files: List<OutgoingFile>, localId: String,
               report: (Transfer) -> Unit, onSession: (TransferSession) -> Unit = {}, lanes: Int = lanesFor(files.sumOf { it.size })): List<String>? {
        val s = openSession(host, port, deviceId, psk, "up", null, lanes, localId, report)
        onSession(s)
        return s.send(files, s.joinedLanes())
    }

    /** Fetches the files the PC offered as [offer] into [sink]. Lanes come from [total], the offer's size. */
    fun download(host: String, port: Int, deviceId: String, psk: ByteArray, offer: String, total: Long, sink: IncomingFiles, localId: String,
                 report: (Transfer) -> Unit, onSession: (TransferSession) -> Unit = {}, lanes: Int = lanesFor(total)): List<SavedFile> {
        val s = openSession(host, port, deviceId, psk, "down", offer, lanes, localId, report)
        onSession(s)
        val joined = s.joinedLanes()
        s.sendStart(joined)
        return s.receive(sink, joined)
    }

    // ---- speed test ----

    /** Most a speed test run asks for; it is stopped after a few seconds long before that. */
    const val TEST_BYTES = 4L shl 30
    private const val WARMUP_MS = 1000L

    /**
     * Measures the network alone: sends ([upload]) or fetches generated data that neither side saves, over [lanes]
     * connections, for about [ms] after a one-second warm-up, then stops it. Returns bytes per second.
     * [onRate] gets the speed so far, a few times a second. Needs a 1.7 PC; an older one answers "bad_msg".
     */
    fun measure(host: String, port: Int, deviceId: String, psk: ByteArray, upload: Boolean, lanes: Int, ms: Long = 3500,
                onRate: (Double) -> Unit = {}): Double {
        val s = openSession(host, port, deviceId, psk, if (upload) "test_up" else "test_down", null, lanes, "speed-test", {},
            extra = if (upload) emptyMap() else mapOf("size" to TEST_BYTES))
        val joined = s.joinedLanes()
        val failure = AtomicReference<Throwable?>(null)
        val worker = thread(isDaemon = true, name = "speed-test") {
            try {
                if (upload) s.send(listOf(PatternFile(TEST_BYTES)), joined) else { s.sendStart(joined); s.receive(DiscardFiles, joined) }
            } catch (e: Throwable) { failure.set(e) }
        }
        val t0 = TransferSession.nowMs()
        var base: LongArray? = null
        while (worker.isAlive && TransferSession.nowMs() - t0 < WARMUP_MS + ms) {
            worker.join(150)
            val c = s.confirmed()
            if (c[0] == 0L) continue
            if (base == null) { if (c[0] - t0 >= WARMUP_MS) base = c; continue }
            if (c[0] > base[0]) onRate((c[1] - base[1]) * 1000.0 / (c[0] - base[0]))
        }
        if (worker.isAlive) s.cancel()
        worker.join(5000)
        if (worker.isAlive) s.close()
        failure.get()?.let { throw it }
        val end = s.confirmed()
        val b = base
        return when {
            b != null && end[0] - b[0] >= 500 -> (end[1] - b[1]) * 1000.0 / (end[0] - b[0])
            end[0] > t0 -> end[1] * 1000.0 / (end[0] - t0) // finished within the warm-up (a very fast link)
            else -> 0.0
        }
    }

    /** Generated speed test data: a repeating random pattern. Never saved anywhere. */
    private class PatternFile(override val size: Long) : OutgoingFile {
        override val name = "speed-test"
        override fun open(): InputStream = object : InputStream() {
            private var pos = 0L
            override fun read(): Int = if (pos >= size) -1 else PATTERN[(pos++ % PATTERN.size).toInt()].toInt() and 0xff
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (pos >= size) return -1
                val at = (pos % PATTERN.size).toInt()
                val n = minOf(len.toLong(), (PATTERN.size - at).toLong(), size - pos).toInt()
                System.arraycopy(PATTERN, at, b, off, n)
                pos += n
                return n
            }
        }
        companion object { val PATTERN = ByteArray(1 shl 20).also { java.security.SecureRandom().nextBytes(it) } }
    }

    /** Speed test receiver: keeps nothing. */
    private object DiscardFiles : IncomingFiles {
        override fun begin(name: String, size: Long) = object : IncomingFile {
            override fun write(offset: Long, data: ByteArray, off: Int, len: Int) {}
            override fun commit() = SavedFile(name, "")
            override fun abort() {}
        }
    }
}
