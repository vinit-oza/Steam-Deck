import com.deskdeck.app.data.PairedPc
import com.deskdeck.app.data.PairingStore
import com.deskdeck.app.model.MediaKey
import com.deskdeck.app.model.PcHotkey
import com.deskdeck.app.model.PcLaunchApp
import com.deskdeck.app.model.PcMedia
import com.deskdeck.app.model.PcMicToggle
import com.deskdeck.app.model.PcOpenUrl
import com.deskdeck.app.net.ConnectionManager
import com.deskdeck.app.net.PairingPayload
import com.deskdeck.app.net.PcProtocol
import com.deskdeck.app.net.PcStatus
import com.deskdeck.app.net.ProtocolError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import com.deskdeck.app.model.Defaults
import com.deskdeck.app.model.LayoutCodec
import com.deskdeck.app.net.LayoutSync
import com.deskdeck.app.net.Transport
import com.deskdeck.app.net.PcControl
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject
import java.io.File

class MemoryStore : PairingStore {
    @Volatile var pc: PairedPc? = null
    override fun load() = pc
    override fun save(pc: PairedPc) { this.pc = pc }
    override fun clear() { pc = null }
    override fun rememberWorkingHost(host: String) {}
    override fun setBluetooth(address: String?, name: String?) { pc = pc?.copy(btAddress = address, btName = name) }
}

/** Same rules as the app's LayoutRepository.applyFromPc, without Android file storage. */
class MemoryLayouts : LayoutSync {
    val state = MutableStateFlow(Defaults.layout())
    override val layouts = state.map { LayoutCodec.toJson(it) }
    override fun applyTile(page: Int, index: Int, tile: JsonObject): String? {
        val cur = state.value
        if (page !in cur.pages.indices || index !in cur.pages[page].tiles.indices) return "That tile no longer exists"
        val t = LayoutCodec.tileFromPc(tile, cur.tile(page, index).id).getOrElse { return it.message }
        state.value = cur.replace(page, index, t).normalized()
        return null
    }
}

/**
 * Runs the phone's real connection code against the real Windows server code (DeskDeck.Core),
 * hosted by DeskDeck.TestHost, which records actions instead of pressing keys.
 */
class InteropTest {
    private val port = System.getProperty("deskdeck.host.port")?.toInt()
    private val codeFile = System.getProperty("deskdeck.host.codefile")?.let(::File)
    private val control = System.getProperty("deskdeck.host.control")?.let(::File)
    private val actions get() = File(codeFile!!.parentFile, "data/actions.log").takeIf { it.exists() }?.readLines().orEmpty()

    private fun host(cmd: String) = control!!.appendText(cmd + "\n")
    private fun step(s: String) = println("STEP: $s")

    @Test
    fun phoneAgainstWindowsServer() = runBlocking {
        assumeTrue("set deskdeck.host.* to run (tools/run-interop-test.sh)", port != null && codeFile != null && control != null)
        val store = MemoryStore()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val layouts = MemoryLayouts()
        var usb = false
        val cm = ConnectionManager(store, scope, "Interop phone", layoutSync = layouts, tryUsb = { usb })
        val dataDir = File(codeFile!!.parentFile, "data")
        suspend fun waitFor(ms: Long = 15_000, p: (PcStatus) -> Boolean) = withTimeout(ms) { cm.status.first(p) }

        step("wrong code is refused")
        val bad = cm.pair(PairingPayload(listOf("127.0.0.1"), port!!, "AAAAAAAAAA", null))
        assertTrue(bad.isFailure)
        assertTrue(bad.exceptionOrNull()!!.message!!, bad.exceptionOrNull()!!.message!!.contains("Wrong pairing code"))

        step("pair with the code shown on the PC")
        val code = codeFile!!.readText().trim()
        val paired = cm.pair(PairingPayload(listOf("10.255.255.1", "127.0.0.1"), port, code, null))
        assertEquals("TEST-HOST", paired.getOrThrow())

        step("connect and receive the PC's allowed apps")
        cm.setActive(true)
        val connected = waitFor { it is PcStatus.Connected } as PcStatus.Connected
        assertEquals(listOf("Notepad"), connected.apps.map { it.name })
        assertEquals(Transport.WIFI, connected.transport)

        step("phone reports its layout; the PC edits a tile and the phone validates and saves it")
        withTimeout(10_000) { while (!File(dataDir, "layout.json").let { it.exists() && it.readText().contains("\"pages\"") }) delay(100) }
        host("settile")
        withTimeout(10_000) { while (layouts.state.value.tile(0, 0).label != "Set from PC") delay(100) }
        assertEquals(PcHotkey("Ctrl+Alt+F9"), layouts.state.value.tile(0, 0).action)
        assertEquals("t1", layouts.state.value.tile(0, 0).id) // the phone keeps its own tile id
        withTimeout(10_000) { while (!File(dataDir, "layout.json").readText().contains("Set from PC")) delay(100) }
        host("settilebad")
        withTimeout(10_000) { while (File(dataDir, "edits.log").takeIf { it.exists() }?.readLines()?.size != 2) delay(100) }
        val edits = File(dataDir, "edits.log").readLines()
        assertEquals("ok", edits[0])
        assertTrue(edits[1], edits[1].startsWith("error") && edits[1].contains("Win+L"))
        assertEquals(PcMedia(MediaKey.PLAY_PAUSE), layouts.state.value.tile(0, 1).action) // unchanged

        step("send a custom hotkey, a media key and an app launch")
        val r1 = cm.send(PcHotkey("Ctrl+Shift+M"))
        assertEquals("sent", r1.status); assertTrue(r1.detail, r1.detail.contains("Ctrl+Shift+M"))
        assertEquals("sent", cm.send(PcMedia(MediaKey.PLAY_PAUSE)).status)
        assertEquals("sent", cm.send(PcLaunchApp(connected.apps[0].id, "Notepad")).status)
        assertEquals("sent", cm.send(PcOpenUrl("https://www.youtube.com")).status)
        assertEquals("sent", cm.send(PcMicToggle()).status)
        assertEquals(listOf("hotkey Ctrl+Shift+M", "media PlayPause", "launch ${connected.apps[0].id}", "url https://www.youtube.com/", "mic toggle"), actions)

        step("PC drops the connection: taps while offline fail and are never replayed after reconnect")
        host("kick")
        waitFor { it !is PcStatus.Connected }
        val offline = cm.send(PcHotkey("Ctrl+Alt+K"))
        assertEquals("offline", offline.status)
        usb = true // reconnect over the "USB cable" path (localhost, as adb reverse provides)
        val viaUsb = waitFor { it is PcStatus.Connected } as PcStatus.Connected
        assertEquals(Transport.USB, viaUsb.transport)
        delay(1500)
        assertEquals("no duplicate or stale actions after reconnect", 5, actions.size)
        assertEquals("sent", cm.send(PcHotkey("F13")).status)
        assertEquals(6, actions.size)

        step("phone pauses (screen off) and resumes: reconnects without replay")
        cm.setActive(false)
        waitFor { it is PcStatus.Disconnected }
        cm.setActive(true)
        waitFor { it is PcStatus.Connected }
        delay(500)
        assertEquals(6, actions.size)

        step("PC reports what's playing, volume and album art; phone sends volume, brightness and seek")
        host("media")
        withTimeout(10_000) { cm.live.first { it?.media?.title == "Taare" } }
        val live = cm.live.value!!
        assertEquals("Chrome", live.media!!.app)
        assertEquals(0.42f, live.volume!!, 0.001f)
        assertEquals(true, live.media!!.canNext)
        withTimeout(10_000) { cm.art.first { it?.first == "art1" } }
        assertEquals("sent", cm.control(PcControl.Volume(0.5f)).status)
        assertEquals("sent", cm.control(PcControl.Brightness(40)).status)
        assertEquals("sent", cm.control(PcControl.Seek(30.0)).status)
        assertEquals(listOf("volume 0.50", "brightness 40", "seek 30"), actions.takeLast(3))

        step("PC revokes the phone: live connection closes and reconnects are refused")
        host("revoke")
        val err = waitFor { it is PcStatus.Error } as PcStatus.Error
        assertTrue(err.reason, err.reason.contains("isn't paired"))
        assertEquals("offline", cm.send(PcHotkey("F13")).status)

        step("pair again, then Forget on the phone also removes it on the PC")
        host("pair"); delay(500)
        cm.pair(PairingPayload(listOf("127.0.0.1"), port, codeFile.readText().trim(), null)).getOrThrow()
        waitFor { it is PcStatus.Connected }
        val old = store.load()!!
        assertTrue("PC confirmed the unpair", cm.forget())
        assertEquals(PcStatus.NotPaired, cm.status.value)
        val c = PcProtocol.open(listOf("127.0.0.1"), port)
        val e = runCatching { PcProtocol.startSession(c, old.deviceId, old.psk) }.exceptionOrNull()
        assertTrue("old credentials rejected: $e", e is ProtocolError && e.code == "unknown_device")
        assertEquals(9, actions.size)
        step("done")
    }
}
