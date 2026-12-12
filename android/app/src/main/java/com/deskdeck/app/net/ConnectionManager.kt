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
import kotlinx.coroutines.flow.first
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
    data class Connected(val pcName: String, val host: String, val apps: List<PcApp>, val transport: Transport = Transport.WIFI) : PcStatus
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
    /** Opens an RFCOMM link to a Bluetooth address, or null where Bluetooth isn't available. */
    private val bluetooth: ((address: String) -> Link)? = null,
    /** Lets the PC see and edit the tile layout. */
    private val layoutSync: LayoutSync? = null,
    /** Whether to try the USB cable (localhost) link first. */
    private val tryUsb: () -> Boolean = { true },
    /** Saves files the PC sends. Null: files from the PC are declined. */
    private val incomingFiles: IncomingFiles? = null,
    /** Keeps the speed test result, which decides how many connections transfers use. */
    private val speedStore: SpeedStore = SpeedStore.Memory(),
) {
    private val _stats = MutableStateFlow<PcStats?>(null)
    /** PC performance numbers while the stats page is showing. */
    val stats: StateFlow<PcStats?> = _stats.asStateFlow()
    @Volatile private var statsPage = false
    @Volatile private var foreground = true
    @Volatile private var clipSync = false
    /** Called (on a background thread) with clipboard text from the PC while clipboard sync is on. */
    @Volatile var onRemoteClipboard: ((String) -> Unit)? = null
    private val _transfers = MutableStateFlow<List<Transfer>>(emptyList())
    /** Recent file transfers, newest first. */
    val transfers: StateFlow<List<Transfer>> = _transfers.asStateFlow()
    private val transferLock = Mutex()
    private val _speedTest = MutableStateFlow(SpeedTestState(result = speedStore.load()))
    /** The Wi-Fi speed test: running step, results, or why it failed. */
    val speedTest: StateFlow<SpeedTestState> = _speedTest.asStateFlow()

    private val _status = MutableStateFlow<PcStatus>(PcStatus.NotPaired)
    val status: StateFlow<PcStatus> = _status.asStateFlow()

    private val _live = MutableStateFlow<PcLive?>(null)
    /** Live media, volume and brightness from the connected PC; null when not connected. */
    val live: StateFlow<PcLive?> = _live.asStateFlow()
    private val _art = MutableStateFlow<Pair<String, ByteArray>?>(null)
    val art: StateFlow<Pair<String, ByteArray>?> = _art.asStateFlow()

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
        scope.launch { lifecycle.withLock { if (on) startLoop() else stopLoop("Disconnected. Open DeskDeck to reconnect.") } }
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
            _status.value = PcStatus.Connecting(pc.pcName)
            var reason: String
            try {
                val conn = openAny(pc)
                val s = try { PcProtocol.startSession(conn, pc.deviceId, pc.psk) } catch (e: Exception) { conn.close(); throw e }
                session = s
                if (s.transport == Transport.WIFI) store.rememberWorkingHost(s.host)
                backoff = 1_000L
                _status.value = PcStatus.Connected(s.pcName, s.host, s.apps.value, s.transport)
                val appsWatcher = scope.launch { s.apps.collect { apps -> (_status.value as? PcStatus.Connected)?.let { _status.value = it.copy(apps = apps) } } }
                val layoutWatcher = layoutSync?.let { sync ->
                    s.onSetTile = { page, index, tile -> sync.applyTile(page, index, tile) }
                    s.onMoveTile = { m -> sync.moveTile(m.fromPage, m.fromIndex, m.fromId, m.toPage, m.toIndex, m.toId) }
                    scope.launch(Dispatchers.IO) { sync.layouts.collect { s.sendLayout(it) } }
                }
                val liveWatcher = scope.launch { s.live.collect { _live.value = it } }
                val statsWatcher = scope.launch { s.stats.collect { _stats.value = it } }
                s.onClipboard = { t -> if (clipSync) onRemoteClipboard?.invoke(t) }
                s.onFileOffer = { id, files, total -> scope.launch(Dispatchers.IO) { receiveOffer(s, id, files, total) } }
                if (clipSync) s.setClipboardSync(true)
                if (statsPage && foreground) s.subscribeStats(true)
                val artWatcher = scope.launch { s.art.collect { _art.value = it } }
                reason = s.run()
                liveWatcher.cancel(); artWatcher.cancel(); statsWatcher.cancel()
                _live.value = null
                _stats.value = null
                appsWatcher.cancel()
                layoutWatcher?.cancel()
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
            } catch (e: NeedsPermission) {
                _status.value = PcStatus.Error(pc.pcName, e.message!!, needsPermission = true)
                withTimeoutOrNull(15_000) { wake.receive() } // a USB cable or Bluetooth may appear later
                continue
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

    private class NeedsPermission(msg: String) : IOException(msg)

    /**
     * Tries the USB cable first (instant when it isn't there), then Wi-Fi, then Bluetooth.
     * Wi-Fi needs Android's local network permission; the cable and Bluetooth don't.
     */
    private fun openAny(pc: PairedPc): PcProtocol.Connected {
        val failures = mutableListOf<IOException>()
        if (tryUsb()) try { return PcProtocol.openUsb(pc.port) } catch (e: IOException) { /* no cable link: normal */ }
        val lanAllowed = localNetworkAllowed()
        if (lanAllowed && pc.hosts.isNotEmpty()) try { return PcProtocol.open(pc.hosts, pc.port) } catch (e: IOException) { failures += e }
        val bt = bluetooth
        if (bt != null && pc.btAddress != null) try {
            return PcProtocol.Connected(bt(pc.btAddress), "Bluetooth")
        } catch (e: IOException) { failures += IOException("Bluetooth: " + (e.message ?: "couldn't connect"), e) }
        if (!lanAllowed && failures.isEmpty()) throw NeedsPermission("Allow local network access so DeskDeck can reach your PC over Wi-Fi, or connect a USB cable.")
        throw failures.firstOrNull() ?: IOException("No way to reach the PC")
    }

    /** The stats page is showing (true) or not. The PC only measures while a phone looks at them. */
    fun setStatsVisible(on: Boolean) { statsPage = on; updateStats() }

    /** The app is in front (true) or minimised. */
    fun setForeground(on: Boolean) { foreground = on; updateStats() }

    private fun updateStats() { scope.launch(Dispatchers.IO) { session?.subscribeStats(statsPage && foreground) } }

    /** Turns clipboard sync on or off for this connection and future ones. */
    fun setClipboardSync(on: Boolean) {
        clipSync = on
        scope.launch(Dispatchers.IO) { session?.setClipboardSync(on) }
    }

    /** Sends phone clipboard text to the PC. False if sync is off, the text is too large, or the PC isn't connected. */
    suspend fun sendClipboard(text: String): Boolean = withContext(Dispatchers.IO) {
        val s = session
        clipSync && s != null && text.isNotEmpty() && text.encodeToByteArray().size <= MAX_CLIPBOARD_BYTES && s.sendClipboard(text)
    }

    /** Puts text shared from another app on the PC's clipboard, once (sync doesn't need to be on). */
    suspend fun sendTextToPc(text: String): Boolean = withContext(Dispatchers.IO) {
        val s = session
        s != null && text.isNotEmpty() && text.encodeToByteArray().size <= MAX_CLIPBOARD_BYTES && s.sendTextOnce(text)
    }

    /** Waits up to [ms] for a connection. */
    suspend fun awaitConnected(ms: Long): Boolean = withTimeoutOrNull(ms) { status.first { it is PcStatus.Connected }; true } ?: false

    /** Why files can't be sent right now, or null if they can (connected over Wi-Fi). */
    fun fileTransferBlocker(): String? {
        val s = session
        return when {
            s == null || _status.value !is PcStatus.Connected -> "Connect to your PC first."
            s.transport != Transport.WIFI -> "File transfer works over Wi-Fi only. You're connected by ${s.transport.label}."
            else -> null
        }
    }

    /** Sends files to the PC in the background. Returns why it can't start, or null when started. */
    fun sendFiles(files: List<OutgoingFile>): String? {
        if (files.isEmpty()) return "No files chosen."
        fileTransferBlocker()?.let { return it }
        val s = session ?: return "Connect to your PC first."
        val pc = store.load() ?: return "Not paired."
        val id = java.util.UUID.randomUUID().toString().take(12)
        val total = files.sumOf { it.size }
        val waiting = _transfers.value.any { it.active }
        update(Transfer(id, false, files.first().name, 0, files.size, 0, total, 0.0, TransferState.RUNNING, if (waiting) "Waiting for the other transfer…" else "Starting…"))
        scope.launch(Dispatchers.IO) {
            transferLock.withLock {
                if (id in cancelledEarly) { finishEarly(id, false, files.first().name, files.size, total); return@withLock }
                try {
                    FileTransfer.upload(s.host, pc.port, pc.deviceId, pc.psk, files, id, ::update, onSession = { onSession(id, it) },
                        lanes = FileTransfer.lanesFor(total, speedStore.load()?.upLanes ?: 4))
                } catch (e: Exception) {
                    val last = _transfers.value.firstOrNull { it.id == id }
                    update((last ?: Transfer(id, false, files.first().name, 0, files.size, 0, total, 0.0, TransferState.FAILED))
                        .copy(state = TransferState.FAILED, detail = failure(e), bytesPerSec = 0.0))
                } finally { sessions.remove(id) }
            }
        }
        return null
    }

    private suspend fun receiveOffer(s: PcSession, id: String, files: List<Pair<String, Long>>, total: Long) {
        val sink = incomingFiles
        val pc = store.load()
        val first = files.firstOrNull()?.first ?: "Files"
        val blocker = when {
            sink == null || pc == null -> "This phone can't save files"
            s.transport != Transport.WIFI -> "File transfer works over Wi-Fi only"
            else -> null
        }
        if (blocker != null) {
            s.declineOffer(id, "$blocker.")
            update(Transfer(id, true, first, 0, files.size, 0, total, 0.0, TransferState.FAILED, "$blocker."))
            return
        }
        update(Transfer(id, true, first, 0, files.size, 0, total, 0.0, TransferState.RUNNING, "Starting…"))
        transferLock.withLock {
            if (id in cancelledEarly) { s.declineOffer(id, "Cancelled on the phone."); finishEarly(id, true, first, files.size, total); return@withLock }
            try {
                FileTransfer.download(s.host, pc!!.port, pc.deviceId, pc.psk, id, total, sink!!, id, ::update, onSession = { onSession(id, it) },
                    lanes = FileTransfer.lanesFor(total, speedStore.load()?.downLanes ?: 4))
            } catch (e: Exception) {
                val last = _transfers.value.firstOrNull { it.id == id }
                update((last ?: Transfer(id, true, first, 0, files.size, 0, total, 0.0, TransferState.FAILED)).copy(state = TransferState.FAILED, detail = failure(e), bytesPerSec = 0.0))
            } finally { sessions.remove(id) }
        }
    }

    /**
     * Measures Wi-Fi speed both ways with one and four connections (about 20 seconds, nothing saved), then keeps
     * the result so later transfers use whichever was faster. Returns why it can't start, or null when started.
     */
    fun runSpeedTest(): String? {
        fileTransferBlocker()?.let { return it }
        if (_speedTest.value.running) return null
        if (_transfers.value.any { it.active }) return "Wait for the current transfer to finish."
        val s = session ?: return "Connect to your PC first."
        val pc = store.load() ?: return "Not paired."
        val previous = speedStore.load()
        _speedTest.value = SpeedTestState(running = true, step = "Starting…", result = SpeedResult())
        scope.launch(Dispatchers.IO) {
            transferLock.withLock {
                var r = SpeedResult()
                try {
                    for ((upload, lanes) in listOf(true to 1, true to 4, false to 1, false to 4)) {
                        val step = (if (upload) "Phone → PC" else "PC → phone") + if (lanes == 1) ", 1 connection" else ", $lanes connections"
                        _speedTest.value = _speedTest.value.copy(step = step, live = 0.0, result = r)
                        val bps = FileTransfer.measure(s.host, pc.port, pc.deviceId, pc.psk, upload, lanes) { v -> _speedTest.value = _speedTest.value.copy(live = v) }
                        if (bps <= 0.0) throw java.io.IOException("The test connection dropped. Check the Wi-Fi and try again.")
                        r = when { upload && lanes == 1 -> r.copy(up1 = bps); upload -> r.copy(up4 = bps); lanes == 1 -> r.copy(down1 = bps); else -> r.copy(down4 = bps) }
                    }
                    r = r.copy(atMs = clock())
                    speedStore.save(r)
                    _speedTest.value = SpeedTestState(result = r)
                } catch (e: Exception) {
                    val why = when {
                        e is ProtocolError && e.code == "bad_msg" -> "Update DeskDeck on the PC to 1.7 or newer to run the speed test."
                        e is ProtocolError && e.code == "update" -> e.message
                        else -> failure(e)
                    }
                    _speedTest.value = SpeedTestState(result = previous, error = why)
                }
            }
        }
        return null
    }

    private val sessions = java.util.concurrent.ConcurrentHashMap<String, TransferSession>()
    private val cancelledEarly = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    private fun onSession(id: String, t: TransferSession) {
        sessions[id] = t
        if (id in cancelledEarly) t.cancel()
    }

    private fun finishEarly(id: String, incoming: Boolean, name: String, count: Int, total: Long) {
        cancelledEarly.remove(id)
        update(Transfer(id, incoming, name, 0, count, 0, total, 0.0, TransferState.CANCELLED, "Cancelled on the phone"))
    }

    /** Pauses a running transfer (both sides stop until resumed). */
    fun pauseTransfer(id: String): Boolean = sessions[id]?.pause() ?: false

    fun resumeTransfer(id: String): Boolean = sessions[id]?.resume() ?: false

    /** Stops a transfer. Files it already finished stay; the one in progress is removed. */
    fun cancelTransfer(id: String): Boolean {
        sessions[id]?.let { return it.cancel() }
        val t = _transfers.value.firstOrNull { it.id == id } ?: return false
        if (!t.active) return false
        cancelledEarly += id
        return true
    }

    private fun failure(e: Exception) = when (e) {
        is ProtocolError -> e.message ?: "The PC stopped the transfer."
        is java.net.SocketTimeoutException -> "The transfer stalled. Check the Wi-Fi."
        is IOException -> e.message?.takeIf { it.isNotBlank() && !it.contains("Socket", true) && !it.contains("reset", true) } ?: "The connection dropped."
        else -> e.message ?: "Transfer failed."
    }

    @Synchronized
    private fun update(t: Transfer) {
        _transfers.value = (listOf(t) + _transfers.value.filter { it.id != t.id }).take(20)
    }

    /** Removes finished transfers from the list. */
    @Synchronized
    fun clearFinishedTransfers() { _transfers.value = _transfers.value.filter { it.active } }

    /** Remembers (or clears) the PC's Bluetooth address and reconnects. */
    fun setBluetooth(address: String?, name: String?) {
        store.setBluetooth(address, name)
        retryNow()
    }

    /** Media and PC controls from the home page (not tiles). Same rules as taps: never queued or resent. */
    suspend fun control(c: PcControl): CommandResult {
        val s = session
        if (s == null || _status.value !is PcStatus.Connected) return CommandResult("offline", "PC not connected. Nothing was sent.")
        return s.command(c.wire())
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
                val conn = try {
                    if (!tryUsb()) throw IOException("USB not tried")
                    PcProtocol.openUsb(payload.port)
                } catch (e: IOException) {
                    if (!localNetworkAllowed()) throw ProtocolError("permission", "Local network access is off for DeskDeck. Allow it (or connect a USB cable), then tap Pair again.")
                    PcProtocol.open(payload.hosts, payload.port)
                }
                try {
                    val r = PcProtocol.pair(conn, payload.code, phoneName)
                    val ordered = if (conn.transport == Transport.WIFI) listOf(conn.host) + payload.hosts.filter { it != conn.host } else payload.hosts
                    store.save(PairedPc(r.pcId, r.pcName, ordered, payload.port, r.deviceId, r.psk, clock()))
                    Result.success(r.pcName)
                } finally {
                    conn.close()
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
        const val MAX_CLIPBOARD_BYTES = 48 * 1024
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

/** Connects the tile layout to the PC: the PC is sent every change and may ask to replace one tile. */
interface LayoutSync {
    /** The current layout as JSON, re-emitted on every change. */
    val layouts: kotlinx.coroutines.flow.Flow<JsonObject>
    /** Applies a tile edit from the PC. Returns null on success, or why it was refused. */
    fun applyTile(page: Int, index: Int, tile: JsonObject): String?
    /** Swaps two tiles (drag and drop in the PC's window). Returns null on success, or why it was refused. */
    fun moveTile(fromPage: Int, fromIndex: Int, fromId: String?, toPage: Int, toIndex: Int, toId: String?): String? =
        "This phone can't move tiles from the PC"
}

/** Controls on the phone's home page. */
sealed interface PcControl {
    fun wire(): JsonObject
    data class Media(val key: String) : PcControl { override fun wire() = buildJsonObject { put("kind", "media"); put("key", key) } }
    data class Volume(val level: Float) : PcControl { override fun wire() = buildJsonObject { put("kind", "volume"); put("level", level.coerceIn(0f, 1f).toDouble()) } }
    data class Brightness(val level: Int) : PcControl { override fun wire() = buildJsonObject { put("kind", "brightness"); put("level", level.coerceIn(0, 100)) } }
    data class Seek(val seconds: Double) : PcControl { override fun wire() = buildJsonObject { put("kind", "seek"); put("position", seconds.coerceAtLeast(0.0)) } }
}
