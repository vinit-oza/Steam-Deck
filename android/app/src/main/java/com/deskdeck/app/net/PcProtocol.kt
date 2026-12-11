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

    class Connected(val socket: Socket, val host: String, val input: DataInputStream, val output: DataOutputStream)

    /** Tries each address the PC advertised, in order. */
    fun open(hosts: List<String>, port: Int, connectTimeoutMs: Int = 4000): Connected {
        var last: IOException = IOException("No PC address")
        for (h in hosts) {
            val s = Socket()
            try {
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(h, port), connectTimeoutMs)
                s.soTimeout = HANDSHAKE_TIMEOUT_MS
                return Connected(s, h, DataInputStream(BufferedInputStream(s.getInputStream())), DataOutputStream(BufferedOutputStream(s.getOutputStream())))
            } catch (e: IOException) {
                runCatching { s.close() }
                last = e
            }
        }
        throw IOException(friendly(last), last)
    }

    fun friendly(e: Throwable): String = when (e) {
        is ProtocolError -> e.message ?: "Protocol error"
        is SocketTimeoutException -> "The PC didn't answer. Check it's on the same Wi-Fi and the companion is running."
        is ConnectException -> "The PC refused the connection. Is DeskDeck Companion running?"
        is NoRouteToHostException -> "Can't reach the PC on this network."
        else -> e.message ?: "Connection failed"
    }

    fun pair(c: Connected, code: String, phoneName: String): PairResult {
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

    fun startSession(c: Connected, deviceId: String, psk: ByteArray, pingIntervalMs: Long = 5_000, idleTimeoutMs: Long = 15_000): PcSession {
        val eph = DdCrypto.newEphemeral()
        val hello = Wire.bytes(buildJsonObject {
            put("t", "hello"); put("v", VERSION); put("deviceId", deviceId)
            put("epk", Wire.enc(DdCrypto.publicSpki(eph))); put("n", Wire.enc(DdCrypto.random(16)))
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
        val chan = SecureChannel.forClient(DdCrypto.hkdf(z, psk, Wire.utf8("deskdeck-session-v1") + th, 64))
        val firstBytes = Frames.read(c.input)
        val ready = try {
            Wire.parse(chan.open(firstBytes))
        } catch (e: ProtocolError) {
            Wire.expect(Wire.parse(firstBytes), "ready") // an unencrypted error such as auth_failed
        }
        Wire.expect(ready, "ready")
        c.socket.soTimeout = idleTimeoutMs.toInt()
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
    private val _apps = MutableStateFlow(initialApps)
    val apps: StateFlow<List<PcApp>> = _apps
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
                    "unpaired" -> { unpairAck.complete(Unit); return "Unpaired" }
                    else -> Unit // pong and future message types
                }
            }
        } catch (e: ProtocolError) {
            return closedReason ?: (e.message ?: "Protocol error")
        } catch (e: IOException) {
            return closedReason ?: "Connection lost"
        }
    }

    private fun send(m: JsonObject) = Frames.write(c.output, chan.seal(Wire.bytes(m)))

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
        runCatching { c.socket.close() }
        val lost = CommandResult("lost", "The connection dropped before the PC replied. The tap was not resent.")
        pending.keys.toList().forEach { pending.remove(it)?.complete(lost) }
    }
}
