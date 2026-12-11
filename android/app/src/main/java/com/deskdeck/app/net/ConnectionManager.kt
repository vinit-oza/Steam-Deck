package com.deskdeck.app.net

import com.deskdeck.app.data.PairedPc
import com.deskdeck.app.data.PairingStore
import com.deskdeck.app.model.PcHotkey
import com.deskdeck.app.model.PcLaunchApp
import com.deskdeck.app.model.PcMedia
import com.deskdeck.app.model.PcMicToggle
import com.deskdeck.app.model.PcOpenUrl
import com.deskdeck.app.model.TileAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException

/** Connection to the paired Windows PC, as shown on the dashboard. */
sealed interface PcStatus {
    data object NotPaired : PcStatus
    data class Pairing(val target: String) : PcStatus
    data class Connecting(val pcName: String) : PcStatus
    data class Connected(val pcName: String, val host: String, val apps: List<PcApp>) : PcStatus
    data class Disconnected(val pcName: String, val reason: String, val retryAtMs: Long) : PcStatus
    data class Error(val pcName: String, val reason: String, val needsPermission: Boolean = false) : PcStatus
}

/**
 * Keeps one authenticated connection to the PC while the dashboard is visible.
 * Taps are never queued: a tap while offline fails right away, and nothing is replayed after reconnecting.
 */
class ConnectionManager(
    private val store: PairingStore,
    private val scope: CoroutineScope,
    private val phoneName: String,
    private val localNetworkAllowed: () -> Boolean = { true },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _status = MutableStateFlow<PcStatus>(PcStatus.NotPaired)
    val status: StateFlow<PcStatus> = _status.asStateFlow()

    private val lifecycle = Mutex()
    private var loop: Job? = null
    @Volatile private var session: PcSession? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var active = false

    init {
        store.load()?.let { _status.value = PcStatus.Disconnected(it.pcName, "Not connected yet", clock()) }
    }

    fun pairedPc(): PairedPc? = store.load()

    fun hasLocalNetworkAccess(): Boolean = localNetworkAllowed()

    /** Called when the dashboard becomes visible (true) or hidden (false). */
    fun setActive(on: Boolean) {
        active = on
        scope.launch { lifecycle.withLock { if (on) startLoop() else stopLoop("Paused while the app is in the background") } }
    }

    fun retryNow() { wake.trySend(Unit) }

    private fun startLoop() {
        if (loop?.isActive == true) { retryNow(); return }
        loop = scope.launch(Dispatchers.IO) { runLoop() }
    }

    private suspend fun stopLoop(reason: String) {
        session?.close(reason, sayBye = true)
        loop?.cancelAndJoin()
        loop = null
        session = null
        store.load()?.let { _status.value = PcStatus.Disconnected(it.pcName, reason, Long.MAX_VALUE) }
    }

    private suspend fun runLoop() {
        var backoff = 1_000L
        while (scope.isActive && active) {
            val pc = store.load()
            if (pc == null) { _status.value = PcStatus.NotPaired; return }
            if (!localNetworkAllowed()) {
                _status.value = PcStatus.Error(pc.pcName, "Allow local network access so DeskDeck can reach your PC.", needsPermission = true)
                wake.receive(); continue
            }
            _status.value = PcStatus.Connecting(pc.pcName)
            var reason: String
            try {
                val conn = PcProtocol.open(pc.hosts, pc.port)
                val s = try { PcProtocol.startSession(conn, pc.deviceId, pc.psk) } catch (e: Exception) { runCatching { conn.socket.close() }; throw e }
                session = s
                store.rememberWorkingHost(s.host)
                backoff = 1_000L
                _status.value = PcStatus.Connected(s.pcName, s.host, s.apps.value)
                val appsWatcher = scope.launch { s.apps.collect { apps -> (_status.value as? PcStatus.Connected)?.let { _status.value = it.copy(apps = apps) } } }
                reason = s.run()
                appsWatcher.cancel()
                session = null
                if (reason == "Unpaired") return
            } catch (e: ProtocolError) {
                session = null
                if (e.code in setOf("unknown_device", "auth_failed", "bad_server", "version")) {
                    _status.value = PcStatus.Error(pc.pcName, e.message ?: "The PC rejected this phone")
                    wake.receive() // don't hammer the PC; wait for Retry or Forget
                    continue
                }
                reason = e.message ?: "Protocol error"
            } catch (e: IOException) {
                session = null
                reason = PcProtocol.friendly(e.cause ?: e)
            }
            if (!active) return
            _status.value = PcStatus.Disconnected(pc.pcName, reason, clock() + backoff)
            withTimeoutOrNull(backoff) { wake.receive() }
            backoff = (backoff * 2).coerceAtMost(15_000L)
        }
    }

    /** Sends one PC action. Fails immediately when offline; never queued or resent. */
    suspend fun send(action: TileAction): CommandResult {
        val s = session
        if (s == null || _status.value !is PcStatus.Connected) return CommandResult("offline", "PC not connected. Nothing was sent.")
        return s.command(toWire(action))
    }

    suspend fun pair(payload: PairingPayload): Result<String> = lifecycle.withLock {
        val previous = _status.value
        stopLoop("Pairing")
        _status.value = PcStatus.Pairing(payload.pcName ?: payload.hosts.first())
        val result = withContext(Dispatchers.IO) {
            try {
                if (!localNetworkAllowed()) throw ProtocolError("permission", "Local network access is off for DeskDeck. Allow it, then tap Pair again.")
                val conn = PcProtocol.open(payload.hosts, payload.port)
                try {
                    val r = PcProtocol.pair(conn, payload.code, phoneName)
                    val ordered = listOf(conn.host) + payload.hosts.filter { it != conn.host }
                    store.save(PairedPc(r.pcId, r.pcName, ordered, payload.port, r.deviceId, r.psk, clock()))
                    Result.success(r.pcName)
                } finally {
                    runCatching { conn.socket.close() }
                }
            } catch (e: IOException) {
                Result.failure(IOException(PcProtocol.friendly(e.cause ?: e), e))
            }
        }
        if (result.isSuccess) {
            if (active) startLoop() else _status.value = PcStatus.Disconnected(result.getOrThrow(), "Paired. Connects when the dashboard is open.", clock())
        } else {
            _status.value = if (store.load() != null) previous else PcStatus.NotPaired
            if (active && store.load() != null) startLoop()
        }
        result
    }

    /** Forgets the PC on this phone. If connected, also asks the PC to remove this phone. */
    suspend fun forget(): Boolean = lifecycle.withLock {
        val told = session?.unpair() ?: false
        stopLoop("Forgotten")
        store.clear()
        _status.value = PcStatus.NotPaired
        told
    }

    companion object {
        fun toWire(a: TileAction): JsonObject = when (a) {
            is PcHotkey -> buildJsonObject { put("kind", "hotkey"); put("combo", a.combo) }
            is PcLaunchApp -> buildJsonObject { put("kind", "launch"); put("appId", a.appId) }
            is PcMedia -> buildJsonObject { put("kind", "media"); put("key", a.key.wire) }
            is PcOpenUrl -> buildJsonObject { put("kind", "open_url"); put("url", a.url) }
            is PcMicToggle -> buildJsonObject { put("kind", "mic"); put("mode", a.mode) }
            else -> throw IllegalArgumentException("Not a PC action")
        }
    }
}
