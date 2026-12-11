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
import java.io.File

class MemoryStore : PairingStore {
    @Volatile var pc: PairedPc? = null
    override fun load() = pc
    override fun save(pc: PairedPc) { this.pc = pc }
    override fun clear() { pc = null }
    override fun rememberWorkingHost(host: String) {}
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
        val cm = ConnectionManager(store, scope, "Interop phone")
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
        waitFor { it is PcStatus.Connected }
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
        assertEquals(6, actions.size)
        step("done")
    }
}
