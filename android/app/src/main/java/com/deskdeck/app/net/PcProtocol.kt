package com.deskdeck.app.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class PcApp(val id: String, val name: String)

/**
 * Reply from the PC. "sent" means Windows accepted the keys; it does not prove the target app acted.
 * "lost"/"timeout" mean the phone can't know what happened; the tap is never resent.
 */
data class CommandResult(val status: String, val detail: String) {
    val accepted get() = status == "sent" || status == "started"
}

data class PairResult(val pcId: String, val pcName: String, val deviceId: String, val psk: ByteArray)

internal object Wire {
    private val b64e = Base64.getEncoder()
    private val b64d = Base64.getDecoder()
    fun bytes(o: JsonObject) = o.toString().encodeToByteArray()
    fun parse(b: ByteArray): JsonObject = try {
        Json.parseToJsonElement(b.decodeToString()).jsonObject
    } catch (e: Exception) {
        throw ProtocolError("bad_json", "The PC sent an unreadable message")
    }
    fun str(o: JsonObject, k: String): String? = (o[k] as? JsonPrimitive)?.contentOrNull
    fun req(o: JsonObject, k: String): String = str(o, k) ?: throw ProtocolError("bad_msg", "Missing $k from PC")
    fun b64(o: JsonObject, k: String): ByteArray = try { b64d.decode(req(o, k)) } catch (e: IllegalArgumentException) { throw ProtocolError("bad_msg", "Bad $k from PC") }
    fun enc(b: ByteArray): String = b64e.encodeToString(b)
    fun utf8(s: String) = s.encodeToByteArray()

    /** Throws if the PC answered with an error message instead of [expected]. */
    fun expect(o: JsonObject, expected: String): JsonObject {
        val t = str(o, "t")
        if (t == "error") throw ProtocolError(str(o, "code") ?: "error", str(o, "message") ?: "The PC refused the connection")
        if (t != expected) throw ProtocolError("bad_msg", "Unexpected reply from PC")
        return o
    }

    fun apps(o: JsonObject): List<PcApp> = (o["apps"] as? JsonArray)?.mapNotNull {
        val a = it as? JsonObject ?: return@mapNotNull null
        val id = str(a, "id") ?: return@mapNotNull null
        PcApp(id, str(a, "name") ?: id)
    } ?: emptyList()
}

object PcProtocol {
    const val VERSION = 1
    const val HANDSHAKE_TIMEOUT_MS = 10_000

    /** One open byte stream to the PC (Wi-Fi, USB cable or Bluetooth) plus a label for the UI. */
    class Connected(val link: Link, val host: String) {
        val transport get() = link.transport
        val input = DataInputStream(BufferedInputStream(link.input))
        val output = DataOutputStream(BufferedOutputStream(link.output))
        fun close() = runCatching { link.close() }
    }

    /** Tries each address the PC advertised, in order. */
    fun open(hosts: List<String>, port: Int, connectTimeoutMs: Int = 4000): Connected {
        var last: IOException = IOException("No PC address")
        for (h in hosts) {
            try {
                return openTcp(h, port, connectTimeoutMs, Transport.WIFI)
            } catch (e: IOException) {
                last = e
            }
        }
        throw IOException(friendly(last), last)
    }

    /** The USB cable link: the PC runs "adb reverse", so the PC appears on the phone's own localhost. */
    fun openUsb(port: Int, connectTimeoutMs: Int = 1500): Connected = openTcp(USB_HOST, port, connectTimeoutMs, Transport.USB)

    const val USB_HOST = "127.0.0.1"

    private fun openTcp(host: String, port: Int, connectTimeoutMs: Int, transport: Transport): Connected {
        val s = Socket()
        try {
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(host, port), connectTimeoutMs)
            s.soTimeout = HANDSHAKE_TIMEOUT_MS
            return Connected(SocketLink(s, transport), host)
        } catch (e: IOException) {
            runCatching { s.close() }
            throw e
        }
    }

    /**
     * Runs [block] (a handshake) but closes the link if it takes longer than [ms].
     * Bluetooth streams can't time out a read on their own.
     */
    fun <T> withWatchdog(c: Connected, ms: Long = HANDSHAKE_TIMEOUT_MS.toLong(), block: () -> T): T {
        if (c.link.supportsReadTimeout) return block()
        val fired = java.util.concurrent.atomic.AtomicBoolean(false)
        val timer = java.util.Timer("deskdeck-watchdog", true)
        timer.schedule(object : java.util.TimerTask() { override fun run() { fired.set(true); c.close() } }, ms)
        try {
            return block()
        } catch (e: IOException) {
            if (!fired.get()) throw e
            throw SocketTimeoutException("The PC didn't answer over ${c.transport.label}.").apply { initCause(e) }
        } finally {
            timer.cancel()
        }
    }

    fun friendly(e: Throwable): String = when (e) {
        is ProtocolError -> e.message ?: "Protocol error"
        is SocketTimeoutException -> "The PC didn't answer. Check it's on the same Wi-Fi and the companion is running."
        is ConnectException -> "The PC refused the connection. Is DeskDeck Companion running?"
        is NoRouteToHostException -> "Can't reach the PC on this network."
        else -> e.message ?: "Connection failed"
    }

    fun pair(c: Connected, code: String, phoneName: String): PairResult = withWatchdog(c) { pairInner(c, code, phoneName) }

    private fun pairInner(c: Connected, code: String, phoneName: String): PairResult {
        val eph = DdCrypto.newEphemeral()
        val hello = Wire.bytes(buildJsonObject {
            put("t", "pair_hello"); put("v", VERSION); put("name", phoneName.take(60))
            put("epk", Wire.enc(DdCrypto.publicSpki(eph))); put("n", Wire.enc(DdCrypto.random(16)))
        })
        Frames.write(c.output, hello)
        val replyBytes = Frames.read(c.input)
        val reply = Wire.expect(Wire.parse(replyBytes), "pair_reply")
        val z = DdCrypto.agree(eph.private, Wire.b64(reply, "epk"))
        val th = DdCrypto.sha256(hello, replyBytes)
        val okm = DdCrypto.hkdf(z, Wire.utf8(PairingPayload.normalizeCode(code)), Wire.utf8("deskdeck-pair-v1") + th, 96)
        val kc = okm.copyOfRange(0, 32); val ks = okm.copyOfRange(32, 64); val psk = okm.copyOfRange(64, 96)
        Frames.write(c.output, Wire.bytes(buildJsonObject { put("t", "pair_confirm"); put("mac", Wire.enc(DdCrypto.hmac(kc, th))) }))
        val ok = Wire.expect(Wire.parse(Frames.read(c.input)), "pair_ok")
        if (!DdCrypto.equal(Wire.b64(ok, "mac"), DdCrypto.hmac(ks, th))) throw ProtocolError("bad_server", "The PC couldn't prove it knows the code. Pairing stopped.")
        return PairResult(Wire.req(reply, "pcId"), Wire.str(reply, "pcName") ?: "PC", Wire.req(ok, "deviceId"), psk)
    }

    fun startSession(c: Connected, deviceId: String, psk: ByteArray, pingIntervalMs: Long = 5_000, idleTimeoutMs: Long = 15_000): PcSession =
        withWatchdog(c) { startInner(c, deviceId, psk, pingIntervalMs, idleTimeoutMs) }

    /**
     * Mutual proof of the pairing secret plus a fresh key exchange. [kind] is "hello" for the normal
     * connection or "xfer_hello" for a file-transfer connection; [info] separates their keys.
     */
    internal fun authenticate(c: Connected, deviceId: String, psk: ByteArray, kind: String, info: String, extra: Map<String, Any> = emptyMap()): SecureChannel {
        val eph = DdCrypto.newEphemeral()
        val hello = Wire.bytes(buildJsonObject {
            put("t", kind); put("v", VERSION); put("deviceId", deviceId)
            put("epk", Wire.enc(DdCrypto.publicSpki(eph))); put("n", Wire.enc(DdCrypto.random(16)))
            extra.forEach { (k, v) -> if (v is Number) put(k, v) else put(k, v.toString()) }
        })
        Frames.write(c.output, hello)
        val replyBytes = Frames.read(c.input)
        val reply = Wire.expect(Wire.parse(replyBytes), "hello_reply")
        val th = DdCrypto.sha256(hello, replyBytes)
        val sa = Wire.expect(Wire.parse(Frames.read(c.input)), "server_auth")
        if (!DdCrypto.equal(Wire.b64(sa, "mac"), DdCrypto.hmac(psk, Wire.utf8("S"), th)))
            throw ProtocolError("bad_server", "This PC couldn't prove it's the one you paired with. Forget it and pair again.")
        Frames.write(c.output, Wire.bytes(buildJsonObject { put("t", "auth"); put("mac", Wire.enc(DdCrypto.hmac(psk, Wire.utf8("C"), th))) }))
        val z = DdCrypto.agree(eph.private, Wire.b64(reply, "epk"))
        return SecureChannel.forClient(DdCrypto.hkdf(z, psk, Wire.utf8(info) + th, 64))
    }

    private fun startInner(c: Connected, deviceId: String, psk: ByteArray, pingIntervalMs: Long, idleTimeoutMs: Long): PcSession {
        val chan = authenticate(c, deviceId, psk, "hello", "deskdeck-session-v1")
        val firstBytes = Frames.read(c.input)
        val ready = try {
            Wire.parse(chan.open(firstBytes))
        } catch (e: ProtocolError) {
            Wire.expect(Wire.parse(firstBytes), "ready") // an unencrypted error such as auth_failed
        }
        Wire.expect(ready, "ready")
        c.link.setReadTimeout(idleTimeoutMs.toInt())
        return PcSession(c, chan, Wire.str(ready, "pcName") ?: "PC", Wire.apps(ready), pingIntervalMs, idleTimeoutMs)
    }
}

class PcSession internal constructor(
    private val c: PcProtocol.Connected,
    private val chan: SecureChannel,
    val pcName: String,
    initialApps: List<PcApp>,
    private val pingIntervalMs: Long,
    private val idleTimeoutMs: Long,
) {
    val host get() = c.host
    val transport get() = c.transport

    /** Called (on a background thread) when the PC asks to change a tile. Returns null if applied, else the reason it was refused. */
    @Volatile var onSetTile: ((page: Int, index: Int, tile: JsonObject) -> String?)? = null
    @Volatile var onMoveTile: ((TileMove) -> String?)? = null
    /** Clipboard text from the PC (only sent after this phone turned clipboard sync on). */
    @Volatile var onClipboard: ((String) -> Unit)? = null
    /** The PC offers files: (offer id, file names and sizes, total bytes). */
    @Volatile var onFileOffer: ((id: String, files: List<Pair<String, Long>>, total: Long) -> Unit)? = null
    private val _stats = MutableStateFlow<PcStats?>(null)
    /** PC performance numbers, while subscribed with [subscribeStats]. */
    val stats: StateFlow<PcStats?> = _stats
    private val sendLock = Any()
    private val _apps = MutableStateFlow(initialApps)
    val apps: StateFlow<List<PcApp>> = _apps
    private val _live = MutableStateFlow<PcLive?>(null)
    /** Media, volume and brightness, as last reported by the PC. */
    val live: StateFlow<PcLive?> = _live
    private val _art = MutableStateFlow<Pair<String, ByteArray>?>(null)
    /** Album art (id, JPEG bytes) for the current track. */
    val art: StateFlow<Pair<String, ByteArray>?> = _art
    private val pending = ConcurrentHashMap<String, CompletableDeferred<CommandResult>>()
    private val unpairAck = CompletableDeferred<Unit>()
    @Volatile private var closedReason: String? = null
    @Volatile private var lastRx = System.currentTimeMillis()

    /** Suspends while connected. Returns why the connection ended. */
    suspend fun run(): String = coroutineScope {
        val pinger = launch(Dispatchers.IO) {
            while (isActive) {
                delay(pingIntervalMs)
                if (System.currentTimeMillis() - lastRx > idleTimeoutMs) { close("The PC stopped answering"); break }
                try { send(buildJsonObject { put("t", "ping") }) } catch (e: IOException) { close("Connection lost"); break }
            }
        }
        val reason = withContext(Dispatchers.IO) { readLoop() }
        pinger.cancel()
        close(reason)
        closedReason ?: reason
    }

    private fun readLoop(): String {
        try {
            while (true) {
                val m = Wire.parse(chan.open(Frames.read(c.input)))
                lastRx = System.currentTimeMillis()
                when (Wire.str(m, "t")) {
                    "result" -> {
                        val id = Wire.str(m, "id") ?: continue
                        pending.remove(id)?.complete(CommandResult(Wire.str(m, "status") ?: "failed", Wire.str(m, "detail") ?: ""))
                    }
                    "apps" -> _apps.value = Wire.apps(m)
                    "set_tile" -> handleSetTile(m)
                    "move_tile" -> handleMoveTile(m)
                    "status" -> _live.value = PcLive.parse(m, System.currentTimeMillis())
                    "art" -> {
                        val id = Wire.str(m, "id")
                        val jpeg = runCatching { Wire.b64(m, "jpeg") }.getOrNull()
                        if (id != null && jpeg != null && jpeg.size < 60_000) _art.value = id to jpeg
                    }
                    "unpaired" -> { unpairAck.complete(Unit); return "Unpaired" }
                    "stats" -> _stats.value = PcStats.parse(m)
                    "clip" -> Wire.str(m, "text")?.let { t -> runCatching { onClipboard?.invoke(t) } }
                    "file_offer" -> {
                        val id = Wire.str(m, "id") ?: continue
                        val files = (m["files"] as? JsonArray).orEmpty().mapNotNull { f ->
                            val o = f as? JsonObject ?: return@mapNotNull null
                            (Wire.str(o, "name") ?: "file") to (Wire.str(o, "size")?.toLongOrNull() ?: 0L)
                        }
                        runCatching { onFileOffer?.invoke(id, files, Wire.str(m, "total")?.toLongOrNull() ?: files.sumOf { it.second }) }
                    }
                    else -> Unit // pong and future message types
                }
            }
        } catch (e: ProtocolError) {
            return closedReason ?: (e.message ?: "Protocol error")
        } catch (e: IOException) {
            return closedReason ?: "Connection lost"
        }
    }

    // Sealing and writing must happen together so records reach the PC in counter order.
    private fun send(m: JsonObject) = synchronized(sendLock) { Frames.write(c.output, chan.seal(Wire.bytes(m))) }

    private fun handleSetTile(m: JsonObject) {
        val page = Wire.str(m, "page")?.toIntOrNull()
        val index = Wire.str(m, "index")?.toIntOrNull()
        val tile = m["tile"] as? JsonObject
        val handler = onSetTile
        val error = when {
            page == null || index == null || tile == null -> "The PC sent an incomplete tile"
            handler == null -> "This phone isn't ready to change tiles"
            else -> runCatching { handler(page, index, tile) }.getOrElse { it.message ?: "Couldn't save the tile" }
        }
        send(buildJsonObject {
            put("t", "set_tile_result"); put("ok", error == null)
            if (error != null) put("error", error)
        })
    }

    private fun handleMoveTile(m: JsonObject) {
        val move = TileMove.parse(m)
        val handler = onMoveTile
        val error = when {
            move == null -> "The PC sent an incomplete move"
            handler == null -> "This phone isn't ready to move tiles"
            else -> runCatching { handler(move) }.getOrElse { it.message ?: "Couldn't move the tile" }
        }
        send(buildJsonObject {
            put("t", "set_tile_result"); put("op", "move"); put("ok", error == null)
            if (error != null) put("error", error)
        })
    }

    /** Sends a small message without waiting for an answer. False if the connection is gone. */
    fun post(m: JsonObject): Boolean = try { send(m); true } catch (e: IOException) { false }

    fun subscribeStats(on: Boolean): Boolean {
        if (!on) _stats.value = null
        return post(buildJsonObject { put("t", "stats_sub"); put("on", on) })
    }

    fun setClipboardSync(on: Boolean) = post(buildJsonObject { put("t", "clip_sync"); put("on", on) })

    fun sendClipboard(text: String) = post(buildJsonObject { put("t", "clip"); put("text", text) })

    fun sendTextOnce(text: String) = post(buildJsonObject { put("t", "clip_once"); put("text", text) })

    fun declineOffer(id: String, reason: String) = post(buildJsonObject { put("t", "file_offer_declined"); put("id", id); put("reason", reason) })

    /** Tells the PC the current layout so it can show and edit the phone's tiles. */
    fun sendLayout(layout: JsonObject): Boolean = try {
        send(buildJsonObject { put("t", "layout"); put("layout", layout) }); true
    } catch (e: IOException) { false }

    /** Sends one tap. Each call has a fresh id and is never retried automatically. */
    suspend fun command(action: JsonObject, timeoutMs: Long = 5_000): CommandResult {
        val id = UUID.randomUUID().toString()
        val d = CompletableDeferred<CommandResult>()
        pending[id] = d
        try {
            withContext(Dispatchers.IO) { send(buildJsonObject { put("t", "cmd"); put("id", id); put("action", action) }) }
        } catch (e: IOException) {
            pending.remove(id)
            close("Connection lost")
            return CommandResult("lost", "Couldn't reach the PC. Nothing was sent.")
        }
        return withTimeoutOrNull(timeoutMs) { d.await() } ?: run {
            pending.remove(id)
            CommandResult("timeout", "No reply from the PC, so it's unknown whether it ran. The tap was not resent.")
        }
    }

    suspend fun unpair(): Boolean = withContext(Dispatchers.IO) {
        try { send(buildJsonObject { put("t", "unpair") }) } catch (e: IOException) { return@withContext false }
        withTimeoutOrNull(3_000) { unpairAck.await(); true } ?: false
    }

    fun close(reason: String, sayBye: Boolean = false) {
        if (closedReason == null) closedReason = reason
        if (sayBye) runCatching { send(buildJsonObject { put("t", "bye") }) }
        c.close()
        val lost = CommandResult("lost", "The connection dropped before the PC replied. The tap was not resent.")
        pending.keys.toList().forEach { pending.remove(it)?.complete(lost) }
    }
}

enum class Transport(val label: String) { WIFI("Wi-Fi"), USB("USB cable"), BLUETOOTH("Bluetooth") }

/** A byte stream to the PC. Android-specific links (Bluetooth) implement this outside the net package. */
interface Link : java.io.Closeable {
    val input: java.io.InputStream
    val output: java.io.OutputStream
    val transport: Transport
    /** False when reads can't time out (Bluetooth); handshakes then use a watchdog instead. */
    val supportsReadTimeout: Boolean
    fun setReadTimeout(ms: Int)
}

class SocketLink(private val socket: Socket, override val transport: Transport) : Link {
    override val input: java.io.InputStream = socket.getInputStream()
    override val output: java.io.OutputStream = socket.getOutputStream()
    override val supportsReadTimeout get() = true
    override fun setReadTimeout(ms: Int) { socket.soTimeout = ms }
    override fun close() = socket.close()
}

/** "move_tile" from the PC: {"from":{"page","index","id"},"to":{"page","index","id"}}. */
data class TileMove(val fromPage: Int, val fromIndex: Int, val fromId: String?, val toPage: Int, val toIndex: Int, val toId: String?) {
    companion object {
        fun parse(m: JsonObject): TileMove? {
            val f = m["from"] as? JsonObject ?: return null
            val t = m["to"] as? JsonObject ?: return null
            return TileMove(
                Wire.str(f, "page")?.toIntOrNull() ?: return null, Wire.str(f, "index")?.toIntOrNull() ?: return null, Wire.str(f, "id"),
                Wire.str(t, "page")?.toIntOrNull() ?: return null, Wire.str(t, "index")?.toIntOrNull() ?: return null, Wire.str(t, "id"),
            )
        }
    }
}
