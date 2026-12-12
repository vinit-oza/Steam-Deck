package com.deskdeck.app

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import com.deskdeck.app.data.DisplaySettingsRepository
import com.deskdeck.app.data.KeystoreSecretBox
import com.deskdeck.app.data.LayoutRepository
import com.deskdeck.app.data.SharedPrefsPairingStore
import com.deskdeck.app.bluetooth.BluetoothTransport
import com.deskdeck.app.model.LayoutCodec
import com.deskdeck.app.net.ConnectionManager
import com.deskdeck.app.net.LayoutSync
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Handler
import android.os.Looper
import com.deskdeck.app.files.DownloadsFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class DeskDeckApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var layouts: LayoutRepository
        private set
    lateinit var connection: ConnectionManager
        private set
    lateinit var display: DisplaySettingsRepository
        private set
    lateinit var bluetooth: BluetoothTransport
        private set

    override fun onCreate() {
        super.onCreate()
        layouts = LayoutRepository(File(filesDir, "layout.json"))
        display = DisplaySettingsRepository(this)
        bluetooth = BluetoothTransport(this)
        val repo = layouts
        connection = ConnectionManager(
            store = SharedPrefsPairingStore(this, KeystoreSecretBox()),
            scope = appScope,
            phoneName = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            localNetworkAllowed = ::hasLocalNetworkPermission,
            bluetooth = bluetooth::open,
            layoutSync = object : LayoutSync {
                override val layouts = repo.layout.map { LayoutCodec.toJson(it) }
                override fun applyTile(page: Int, index: Int, tile: JsonObject) = repo.applyFromPc(page, index, tile)
                override fun moveTile(fromPage: Int, fromIndex: Int, fromId: String?, toPage: Int, toIndex: Int, toId: String?) =
                    repo.moveFromPc(fromPage, fromIndex, fromId, toPage, toIndex, toId)
            },
            incomingFiles = DownloadsFiles(this),
            speedStore = com.deskdeck.app.files.PrefsSpeedStore(this),
        )
        val clipboard = getSystemService(ClipboardManager::class.java)
        val main = Handler(Looper.getMainLooper())
        connection.onRemoteClipboard = { text ->
            main.post {
                lastClip = text
                _clipFromPc.value = text
                // Writing the clipboard is allowed from the background; only reading needs DeskDeck in front.
                runCatching { clipboard.setPrimaryClip(ClipData.newPlainText("From PC", text)) }
            }
        }
        connection.setClipboardSync(display.settings.value.clipboardSync)
        holdWifiDuringTransfers()
    }

    /** While a file transfer or the speed test runs, keep Wi-Fi out of power-save so it stays at full speed. */
    @Suppress("DEPRECATION")
    private fun holdWifiDuringTransfers() {
        val wifi = applicationContext.getSystemService(android.net.wifi.WifiManager::class.java) ?: return
        // HIGH_PERF turns Wi-Fi power saving off (it stopped working on Android 14, where it's ignored);
        // LOW_LATENCY (Android 10+) does the same while DeskDeck is on screen.
        val modes = buildList {
            add(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF)
            if (Build.VERSION.SDK_INT >= 29) add(android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY)
        }
        val locks = modes.mapNotNull { m -> runCatching { wifi.createWifiLock(m, "DeskDeck:transfer$m").apply { setReferenceCounted(false) } }.getOrNull() }
        if (locks.isEmpty()) return
        val cpu = getSystemService(android.os.PowerManager::class.java)?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "DeskDeck:transfer")?.apply { setReferenceCounted(false) }
        appScope.launch {
            kotlinx.coroutines.flow.combine(connection.transfers.map { l -> l.any { it.active } }, connection.speedTest.map { it.running }) { a, b -> a || b }
                .distinctUntilChanged().collect { busy ->
                runCatching {
                    if (busy) { locks.forEach { runCatching { it.acquire() } }; cpu?.acquire(60 * 60 * 1000L) }
                    else { locks.forEach { if (it.isHeld) it.release() }; if (cpu?.isHeld == true) cpu.release() }
                }
            }
        }
    }

    @Volatile private var lastClip: String? = null
    private val _clipFromPc = MutableStateFlow<String?>(null)
    /** Last text the PC put on this phone's clipboard. */
    val clipFromPc: StateFlow<String?> = _clipFromPc.asStateFlow()

    fun setClipboardSync(on: Boolean) {
        display.update { it.copy(clipboardSync = on) }
        connection.setClipboardSync(on)
    }

    /**
     * Sends the phone's clipboard text to the PC if it changed. Android only lets an app read the
     * clipboard while it's in front, so this runs when DeskDeck gets focus (or from the button).
     * Returns a short message for the button, or null when there was nothing to do.
     */
    suspend fun pushPhoneClipboard(force: Boolean): String? {
        if (!display.settings.value.clipboardSync) return if (force) "Turn on clipboard sync first." else null
        val clip = runCatching { getSystemService(ClipboardManager::class.java).primaryClip }.getOrNull()
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        if (text.isNullOrEmpty()) return if (force) "The phone's clipboard has no text." else null
        if (!force && text == lastClip) return null
        if (text.encodeToByteArray().size > ConnectionManager.MAX_CLIPBOARD_BYTES) return "That text is too large to send (over 48 KB)."
        val ok = connection.sendClipboard(text)
        if (ok) lastClip = text
        return if (ok) "Sent to the PC's clipboard." else if (force) "PC not connected." else null
    }

    /** Android 17+ asks the user before an app may talk to devices on the local network. */
    fun hasLocalNetworkPermission(): Boolean =
        Build.VERSION.SDK_INT < LOCAL_NETWORK_SDK ||
            checkSelfPermission(LOCAL_NETWORK_PERMISSION) == PackageManager.PERMISSION_GRANTED

    companion object {
        const val LOCAL_NETWORK_SDK = 37
        @Suppress("InlinedApi")
        const val LOCAL_NETWORK_PERMISSION = Manifest.permission.ACCESS_LOCAL_NETWORK
    }
}
