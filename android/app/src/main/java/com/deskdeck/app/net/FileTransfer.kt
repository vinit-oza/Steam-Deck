package com.deskdeck.app.net

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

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
    val output: OutputStream
    /** Makes the file visible (for example in Downloads). Returns something to open it with later. */
    fun commit(): SavedFile
    /** Removes the partial file. */
    fun abort()
}

data class SavedFile(val name: String, val ref: String)

enum class TransferState { RUNNING, DONE, FAILED }

/** One batch of files in one direction, for the transfers list. */
data class Transfer(
    val id: String,
    val incoming: Boolean,
    val name: String,
    val index: Int,
    val count: Int,
    val bytes: Long,
    val total: Long,
    val bytesPerSec: Double,
    val state: TransferState,
    val detail: String? = null,
    val saved: List<SavedFile> = emptyList(),
)

/**
 * File transfer over its own TCP connection to the PC, opened only for the transfer.
 * It authenticates exactly like the normal connection (pairing secret + fresh keys), then streams
 * AES-GCM records of up to 512 KiB with no per-chunk round trips, so the Wi-Fi link sets the speed.
 * Memory use is fixed (a few buffers of ~512 KiB) whatever the file size.
 */
class XferChannel internal constructor(private val c: PcProtocol.Connected, private val chan: SecureChannel) : Closeable {
    private val input: DataInputStream = c.input
    private val output: DataOutputStream = c.output
    private val rec = ByteArray(MAX_RECORD)
    private val plainIn = ByteArray(MAX_RECORD)
    /** File bytes go at [DATA_OFFSET] so the kind byte fits in front without copying. */
    val dataBuffer = ByteArray(CHUNK + 1)
    private val out = ByteArray(MAX_RECORD)
    var lastLen = 0; private set
    val lastData: ByteArray get() = plainIn

    /** Reads one record. Returns its kind; its content is lastData[1, 1 + lastLen). */
    fun read(): Int {
        val len = input.readInt()
        if (len < 25 || len > MAX_RECORD) throw ProtocolError("too_big", "Record length out of range")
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
        writeRecord(p, p.size)
    }

    /** Sends dataBuffer[1, 1 + n). */
    fun writeData(n: Int) {
        dataBuffer[0] = KIND_DATA
        writeRecord(dataBuffer, n + 1)
    }

    private fun writeRecord(plain: ByteArray, len: Int) {
        val n = chan.sealInto(plain, 0, len, out)
        output.writeInt(n)
        output.write(out, 0, n)
    }

    fun flush() = output.flush()

    override fun close() { c.close() }

    companion object {
        const val CHUNK = 512 * 1024
        const val MAX_RECORD = CHUNK + 1 + 24
        const val DATA_OFFSET = 1
        const val KIND_JSON: Byte = 1
        const val KIND_DATA: Byte = 2
    }
}

object FileTransfer {
    private const val PROGRESS_MS = 200L

    /** Opens the transfer connection. [dir] is "up" (phone to PC) or "down" (PC to phone, for [offer]). */
    fun open(host: String, port: Int, deviceId: String, psk: ByteArray, dir: String, offer: String? = null): XferChannel {
        val s = Socket()
        try {
            // Big socket buffers keep a fast Wi-Fi link full.
            s.receiveBufferSize = 4 * 1024 * 1024
            s.sendBufferSize = 4 * 1024 * 1024
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(host, port), 4000)
            s.soTimeout = PcProtocol.HANDSHAKE_TIMEOUT_MS
            val c = PcProtocol.Connected(SocketLink(s, Transport.WIFI), host)
            val extra = buildMap { put("dir", dir); if (offer != null) put("offer", offer) }
            val chan = PcProtocol.authenticate(c, deviceId, psk, "xfer_hello", "deskdeck-xfer-v1", extra)
            val x = XferChannel(c, chan)
            val kind = try { x.read() } catch (e: ProtocolError) {
                throw ProtocolError("refused", "The PC refused the transfer. Is the phone still connected?")
            }
            val first = x.lastJson()
            if (kind != XferChannel.KIND_JSON.toInt() || Wire.str(first, "t") != "xfer_ready") throw ProtocolError(Wire.str(first, "code") ?: "refused", Wire.str(first, "message") ?: "The PC refused the transfer")
            s.soTimeout = 30_000
            return x
        } catch (e: Exception) {
            runCatching { s.close() }
            throw e
        }
    }

    /** Sends [files] in order. Returns the names the PC saved them under. */
    fun upload(x: XferChannel, files: List<OutgoingFile>, progress: (Transfer) -> Unit, id: String): List<String> {
        val total = files.sumOf { it.size }
        var sent = 0L
        val t0 = System.nanoTime()
        var last = 0L
        fun rate() = sent / ((System.nanoTime() - t0) / 1e9).coerceAtLeast(0.001)
        files.forEachIndexed { i, f ->
            x.writeJson(buildJsonObject { put("t", "file"); put("name", f.name); put("size", f.size); put("index", i); put("count", files.size); put("total", total) })
            var left = f.size
            f.open().use { ins ->
                while (left > 0) {
                    val want = minOf(XferChannel.CHUNK.toLong(), left).toInt()
                    var got = 0
                    while (got < want) {
                        val n = ins.read(x.dataBuffer, 1 + got, want - got)
                        if (n < 0) throw IOException("${f.name} is shorter than expected")
                        got += n
                    }
                    x.writeData(got)
                    left -= got; sent += got
                    val now = System.nanoTime() / 1_000_000
                    if (now - last >= PROGRESS_MS) { last = now; progress(Transfer(id, false, f.name, i, files.size, sent, total, rate(), TransferState.RUNNING)) }
                }
            }
        }
        x.writeJson(buildJsonObject { put("t", "end") })
        x.flush()
        if (x.read() != XferChannel.KIND_JSON.toInt()) throw ProtocolError("bad_msg", "Unexpected reply from PC")
        val done = x.lastJson()
        if (Wire.str(done, "t") != "done") throw ProtocolError(Wire.str(done, "code") ?: "failed", Wire.str(done, "message") ?: "The PC couldn't save the files")
        progress(Transfer(id, false, files.last().name, files.size - 1, files.size, sent, total, rate(), TransferState.DONE, "${files.size} file${if (files.size > 1) "s" else ""} saved on the PC"))
        return (done["saved"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
    }

    /** Receives the files the PC offered and saves them with [sink]. */
    fun download(x: XferChannel, sink: IncomingFiles, progress: (Transfer) -> Unit, id: String): List<SavedFile> {
        val saved = mutableListOf<SavedFile>()
        var got = 0L
        var total = 0L
        var count = 1
        var name = ""
        val t0 = System.nanoTime()
        var last = 0L
        fun rate() = got / ((System.nanoTime() - t0) / 1e9).coerceAtLeast(0.001)
        try {
            while (true) {
                if (x.read() != XferChannel.KIND_JSON.toInt()) throw ProtocolError("bad_msg", "Expected a file header")
                val h = x.lastJson()
                when (Wire.str(h, "t")) {
                    "end" -> break
                    "error" -> throw ProtocolError(Wire.str(h, "code") ?: "failed", Wire.str(h, "message") ?: "The PC stopped the transfer")
                    "file" -> Unit
                    else -> throw ProtocolError("bad_msg", "Expected a file header")
                }
                name = Wire.str(h, "name") ?: "file"
                val size = Wire.str(h, "size")?.toLongOrNull() ?: throw ProtocolError("bad_msg", "Missing size")
                if (size < 0) throw ProtocolError("bad_msg", "Bad size")
                val index = Wire.str(h, "index")?.toIntOrNull() ?: saved.size
                count = Wire.str(h, "count")?.toIntOrNull() ?: count
                total = Wire.str(h, "total")?.toLongOrNull() ?: total
                val file = sink.begin(name, size)
                try {
                    var left = size
                    while (left > 0) {
                        if (x.read() != XferChannel.KIND_DATA.toInt()) throw ProtocolError("bad_msg", "File data ended early")
                        val n = x.lastLen
                        if (n > left) throw ProtocolError("bad_msg", "More data than announced")
                        file.output.write(x.lastData, 1, n)
                        left -= n; got += n
                        val now = System.nanoTime() / 1_000_000
                        if (now - last >= PROGRESS_MS) { last = now; progress(Transfer(id, true, name, index, count, got, total, rate(), TransferState.RUNNING, saved = saved.toList())) }
                    }
                    file.output.close()
                    saved += file.commit()
                } catch (e: Exception) {
                    runCatching { file.output.close() }
                    file.abort()
                    throw e
                }
            }
            x.writeJson(buildJsonObject { put("t", "done") })
            x.flush()
        } catch (e: Exception) {
            runCatching { x.writeJson(buildJsonObject { put("t", "error"); put("message", e.message ?: "Couldn't save the file") }); x.flush() }
            throw e
        }
        progress(Transfer(id, true, saved.lastOrNull()?.name ?: name, count - 1, count, got, maxOf(total, got), rate(), TransferState.DONE, "${saved.size} file${if (saved.size != 1) "s" else ""} saved", saved.toList()))
        return saved
    }
}
