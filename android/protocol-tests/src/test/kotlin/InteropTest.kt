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
import com.deskdeck.app.net.IncomingFile
import com.deskdeck.app.net.IncomingFiles
import com.deskdeck.app.net.OutgoingFile
import com.deskdeck.app.net.SavedFile
import com.deskdeck.app.net.TransferState
import java.security.MessageDigest

class DirFiles(private val dir: File) : IncomingFiles {
    /** Slows writes down so pause/cancel can be tested mid-transfer on a fast machine. */
    @Volatile var delayMs = 0L
    override fun begin(name: String, size: Long): IncomingFile {
        val f = File(dir, name.substringAfterLast('/'))
        val raf = java.io.RandomAccessFile(f, "rw")
        return object : IncomingFile {
            override fun write(offset: Long, data: ByteArray, off: Int, len: Int) {
                if (delayMs > 0) Thread.sleep(delayMs)
                val bb = java.nio.ByteBuffer.wrap(data, off, len); var p = offset
                while (bb.hasRemaining()) p += raf.channel.write(bb, p)
            }
            override fun commit(): SavedFile { raf.close(); return SavedFile(f.name, f.path) }
            override fun abort() { raf.close(); f.delete() }
        }
    }
}

class DiskFile(private val f: File, override val name: String = f.name, private val delayMs: Long = 0) : OutgoingFile {
    override val size get() = f.length()
    override fun open(): java.io.InputStream = if (delayMs == 0L) f.inputStream() else object : java.io.FilterInputStream(f.inputStream()) {
        override fun read(b: ByteArray, off: Int, len: Int): Int { Thread.sleep(delayMs); return super.read(b, off, len) }
    }
}

fun sha(f: File) = MessageDigest.getInstance("SHA-256").let { md -> f.inputStream().use { i -> val b = ByteArray(1 shl 20); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }; md.digest().joinToString("") { "%02x".format(it) } }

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
    override fun moveTile(fromPage: Int, fromIndex: Int, fromId: String?, toPage: Int, toIndex: Int, toId: String?): String? {
        state.value = state.value.moveFromPc(fromPage, fromIndex, fromId, toPage, toIndex, toId).getOrElse { return it.message }.normalized()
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
        val dataDir = File(codeFile!!.parentFile, "data")
        val phoneFiles = File(codeFile!!.parentFile, "phone-files").apply { mkdirs() }
        val sink = DirFiles(phoneFiles)
        val cm = ConnectionManager(store, scope, "Interop phone", layoutSync = layouts, tryUsb = { usb }, incomingFiles = sink)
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

        step("the PC drags a tile onto another one: the phone swaps them; a move based on an old view is refused")
        host("movetile")
        withTimeout(10_000) { while (layouts.state.value.tile(0, 1).label != "Set from PC") delay(100) }
        assertEquals(PcMedia(MediaKey.PLAY_PAUSE), layouts.state.value.tile(0, 0).action)
        withTimeout(10_000) { while (File(dataDir, "edits.log").readLines().size != 3) delay(100) }
        assertEquals("ok", File(dataDir, "edits.log").readLines()[2])
        withTimeout(10_000) { while (!File(dataDir, "layout.json").readText().let { it.indexOf("Set from PC") > it.indexOf("\"t2\"") && it.contains("\"t2\"") }) delay(100) }
        host("movetilestale")
        withTimeout(10_000) { while (File(dataDir, "edits.log").readLines().size != 4) delay(100) }
        val stale = File(dataDir, "edits.log").readLines()[3]
        assertTrue(stale, stale.startsWith("error") && stale.contains("changed"))
        assertEquals("Set from PC", layouts.state.value.tile(0, 1).label) // unchanged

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
        withTimeout(10_000) { cm.live.first { it?.micMuted == true } }
        withTimeout(10_000) { cm.art.first { it?.first == "art1" } }
        assertEquals("sent", cm.control(PcControl.Volume(0.5f)).status)
        assertEquals("sent", cm.control(PcControl.Brightness(40)).status)
        assertEquals("sent", cm.control(PcControl.Seek(30.0)).status)
        assertEquals(listOf("volume 0.50", "brightness 40", "seek 30"), actions.takeLast(3))

        step("stats page: PC numbers arrive only while the page is showing")
        cm.setStatsVisible(true)
        val st = withTimeout(10_000) { cm.stats.first { it != null } }!!
        assertEquals("Test CPU", st.cpuName); assertEquals(23.5f, st.cpuLoad!!, 0.01f)
        assertEquals(16L shl 30, st.ramTotal); assertEquals("Test GPU", st.gpus.single().name); assertEquals(1_250_000L, st.netDown)
        cm.setStatsVisible(false)
        withTimeout(5_000) { cm.stats.first { it == null } }

        step("clipboard: nothing is shared until sync is on, then text goes both ways")
        val clips = mutableListOf<String>()
        cm.onRemoteClipboard = { synchronized(clips) { clips += it } }
        assertEquals(false, cm.sendClipboard("too early"))
        cm.setClipboardSync(true)
        delay(500)
        assertTrue(cm.sendClipboard("copied on phone ✓"))
        withTimeout(10_000) { while (File(dataDir, "clips.log").takeIf { it.exists() }?.readText()?.contains("copied on phone ✓") != true) delay(100) }
        host("clip copied on PC")
        withTimeout(10_000) { while (synchronized(clips) { clips.isEmpty() }) delay(100) }
        assertEquals(listOf("copied on PC"), clips)
        cm.setClipboardSync(false)
        delay(300)
        host("clip ignored now")
        delay(800)
        assertEquals(1, clips.size)

        step("files: phone sends a 300 MB file and a photo to the PC over 4 connections (speed is localhost, not Wi-Fi)")
        val big = File(phoneFiles, "video.mp4").apply { java.io.RandomAccessFile(this, "rw").use { r -> val b = ByteArray(1 shl 20); java.util.Random(1).nextBytes(b); repeat(300) { r.write(b) } } }
        val small = File(phoneFiles, "photo 1.jpg").apply { writeBytes(ByteArray(123_457) { (it * 31).toByte() }) }
        assertTrue("refused over the cable", cm.sendFiles(listOf(DiskFile(small)))!!.contains("Wi-Fi only"))
        usb = false
        host("kick")
        withTimeout(30_000) { cm.status.first { it is PcStatus.Connected && it.transport == Transport.WIFI } }
        cm.setClipboardSync(false)
        val inDir = File(dataDir, "incoming")
        fun log() = File(dataDir, "transfers.log").takeIf { it.exists() }?.readLines().orEmpty()
        suspend fun logLine(prefix: String, ms: Long = 20_000) = withTimeout(ms) { while (log().none { it.startsWith(prefix) }) delay(50); log().last { it.startsWith(prefix) } }
        fun ids(prefix: String) = log().filter { it.startsWith(prefix) }.map { it.split(' ')[5] }.toSet()
        suspend fun newId(prefix: String, known: Set<String>) = withTimeout(20_000) { while ((ids(prefix) - known).isEmpty()) delay(50); (ids(prefix) - known).first() }
        suspend fun finished(id: String) = withTimeout(120_000) { cm.transfers.first { l -> l.firstOrNull { it.id == id }?.active == false } }.first { it.id == id }
        assertEquals(null, cm.sendFiles(listOf(DiskFile(big), DiskFile(small))))
        val upId = cm.transfers.value.first().id
        val up = finished(upId)
        assertEquals(up.detail, TransferState.DONE, up.state)
        assertEquals(4, up.lanes)
        assertEquals(sha(big), sha(File(inDir, "video.mp4")))
        assertEquals(sha(small), sha(File(inDir, "photo 1.jpg")))
        assertTrue(logLine("in done").split(' ')[4] == "4")
        println("UPLOAD 4 lanes: ${"%.0f".format(up.bytesPerSec / 1e6)} MB/s (${"%.2f".format(up.bytesPerSec * 8 / 1e9)} Gbps) over localhost")
        run {
            val pc = store.load()!!
            for (lanes in listOf(1, 4)) {
                var last: com.deskdeck.app.net.Transfer? = null
                val saved = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    com.deskdeck.app.net.FileTransfer.upload("127.0.0.1", pc.port, pc.deviceId, pc.psk, listOf(DiskFile(big, "bench-$lanes.bin")), "bench$lanes", { last = it }, lanes = lanes)
                }
                assertEquals(listOf("bench-$lanes.bin"), saved)
                println("UPLOAD benchmark, $lanes lane(s): ${"%.0f".format(last!!.bytesPerSec / 1e6)} MB/s")
                File(inDir, "bench-$lanes.bin").delete()
            }
        }

        step("files: phone pauses and resumes an upload; nothing moves while paused")
        assertEquals(null, cm.sendFiles(listOf(DiskFile(big, "paused.mp4", 10))))
        val pId = cm.transfers.value.first().id
        withTimeout(20_000) { cm.transfers.first { l -> (l.firstOrNull { it.id == pId }?.bytes ?: 0) > 20_000_000 } }
        assertTrue(cm.pauseTransfer(pId))
        assertTrue(logLine("in paused").endsWith("Paused on the phone"))
        delay(600)
        val b1 = cm.transfers.value.first { it.id == pId }.bytes
        delay(2500)
        val p2 = cm.transfers.value.first { it.id == pId }
        assertEquals(TransferState.PAUSED, p2.state)
        assertEquals(b1, p2.bytes)
        assertTrue(p2.bytes < big.length())
        assertTrue(cm.resumeTransfer(pId))
        val pDone = finished(pId)
        assertEquals(pDone.detail, TransferState.DONE, pDone.state)
        assertEquals(sha(big), sha(File(inDir, "paused.mp4")))

        step("files: the PC pauses and resumes an upload, then the PC cancels one")
        var known = ids("in ")
        assertEquals(null, cm.sendFiles(listOf(DiskFile(big, "pc-paused.mp4", 10))))
        val qId = cm.transfers.value.first().id
        withTimeout(20_000) { cm.transfers.first { l -> (l.firstOrNull { it.id == qId }?.bytes ?: 0) > 20_000_000 } }
        val pcId = newId("in running", known)
        host("xfer pause $pcId")
        withTimeout(10_000) { cm.transfers.first { l -> l.firstOrNull { it.id == qId }?.state == TransferState.PAUSED } }
        assertEquals("Paused on the PC", cm.transfers.value.first { it.id == qId }.detail)
        host("xfer resume $pcId")
        assertEquals(TransferState.DONE, finished(qId).state)
        assertEquals(sha(big), sha(File(inDir, "pc-paused.mp4")))
        known = ids("in ")
        assertEquals(null, cm.sendFiles(listOf(DiskFile(small, "kept.jpg"), DiskFile(big, "pc-cancelled.mp4", 10))))
        val rId = cm.transfers.value.first().id
        withTimeout(20_000) { cm.transfers.first { l -> (l.firstOrNull { it.id == rId }?.bytes ?: 0) > 20_000_000 } }
        val rPc = newId("in running", known)
        host("xfer cancel $rPc")
        val r = finished(rId)
        assertEquals(r.detail, TransferState.CANCELLED, r.state)
        assertEquals("Cancelled on the PC · 1 of 2 saved", r.detail)
        assertTrue(logLine("in cancelled").contains("Cancelled on the PC"))
        assertTrue(File(inDir, "kept.jpg").exists())
        assertTrue(!File(inDir, "pc-cancelled.mp4").exists())

        step("files: phone cancels an upload; the PC removes the partial file")
        assertEquals(null, cm.sendFiles(listOf(DiskFile(big, "cancelled.mp4", 10))))
        val cId = cm.transfers.value.first().id
        withTimeout(20_000) { cm.transfers.first { l -> (l.firstOrNull { it.id == cId }?.bytes ?: 0) > 20_000_000 } }
        assertTrue(cm.cancelTransfer(cId))
        val cRes = finished(cId)
        assertEquals(cRes.detail, TransferState.CANCELLED, cRes.state)
        assertEquals("Cancelled on the phone", cRes.detail)
        withTimeout(10_000) { while (log().none { it.startsWith("in cancelled") && it.endsWith("Cancelled on the phone") }) delay(50) }
        delay(300)
        assertEquals(emptyList<String>(), inDir.listFiles()!!.map { it.name }.filter { it.endsWith(".ddpart") || it == "cancelled.mp4" })

        step("files: PC sends files; the phone fetches them over its own authenticated connections")
        val pcDir = File(codeFile!!.parentFile, "pc-files").apply { mkdirs() }
        val doc = File(pcDir, "report.pdf").apply { writeBytes(ByteArray(2_000_000) { (it % 251).toByte() }) }
        val pic = File(pcDir, "screenshot.png").apply { writeBytes(ByteArray(70_000) { (it % 13).toByte() }) }
        val before = cm.transfers.value.size
        host("offer ${doc.path}|${pic.path}")
        val down = withTimeout(60_000) { cm.transfers.first { l -> l.size > before && l.first().incoming && !l.first().active } }.first()
        assertEquals(down.detail, TransferState.DONE, down.state)
        assertEquals(listOf("report.pdf", "screenshot.png"), down.saved.map { it.name })
        assertEquals(sha(doc), sha(File(phoneFiles, "report.pdf")))
        assertEquals(sha(pic), sha(File(phoneFiles, "screenshot.png")))
        withTimeout(10_000) { while (log().none { it.startsWith("out done") }) delay(100) }
        File(phoneFiles, "report.pdf").delete()

        step("files: PC sends a 300 MB file over 4 connections; the PC pauses it, the phone cancels it, then a full run")
        val movie = File(pcDir, "movie.mkv").apply { big.copyTo(this, overwrite = true) }
        sink.delayMs = 10
        host("offer ${movie.path}")
        val dl = withTimeout(20_000) { cm.transfers.first { l -> l.firstOrNull()?.let { it.incoming && it.bytes > 20_000_000 } == true } }.first()
        host("xfer pause ${dl.id}")
        withTimeout(10_000) { cm.transfers.first { l -> l.first { it.id == dl.id }.state == TransferState.PAUSED } }
        assertEquals("Paused on the PC", cm.transfers.value.first { it.id == dl.id }.detail)
        val mark = log().size
        assertTrue(cm.resumeTransfer(dl.id))
        withTimeout(10_000) { while (log().drop(mark).none { it.startsWith("out running") && it.contains(dl.id) }) delay(50) }
        assertTrue(cm.cancelTransfer(dl.id))
        val dlRes = finished(dl.id)
        assertEquals(dlRes.detail, TransferState.CANCELLED, dlRes.state)
        assertEquals(4, dlRes.lanes)
        assertTrue(!File(phoneFiles, "movie.mkv").exists())
        withTimeout(10_000) { while (log().none { it.startsWith("out cancelled") && it.endsWith("Cancelled on the phone") }) delay(50) }
        sink.delayMs = 0
        host("offer ${movie.path}")
        val full = withTimeout(120_000) { cm.transfers.first { l -> l.firstOrNull()?.let { it.incoming && it.id != dl.id && !it.active } == true } }.first()
        assertEquals(full.detail, TransferState.DONE, full.state)
        assertEquals(sha(big), sha(File(phoneFiles, "movie.mkv")))
        println("DOWNLOAD 4 lanes: ${"%.0f".format(full.bytesPerSec / 1e6)} MB/s over localhost")

        step("speed test: both ways with 1 and 4 connections; nothing is saved or listed; transfers then use the faster count")
        val logBefore = log().size
        val transfersBefore = cm.transfers.value
        assertEquals(null, cm.runSpeedTest())
        val speed = withTimeout(90_000) { cm.speedTest.first { !it.running && (it.result?.complete == true || it.error != null) } }
        assertEquals(null, speed.error)
        val sr = speed.result!!
        println("SPEED TEST (localhost, MB/s): up 1=${"%.0f".format(sr.up1 / 1e6)} 4=${"%.0f".format(sr.up4 / 1e6)}, down 1=${"%.0f".format(sr.down1 / 1e6)} 4=${"%.0f".format(sr.down4 / 1e6)}; using ${sr.upLanes} up, ${sr.downLanes} down")
        assertTrue(sr.up1 > 1e6 && sr.up4 > 1e6 && sr.down1 > 1e6 && sr.down4 > 1e6)
        assertEquals(transfersBefore, cm.transfers.value)
        assertEquals(logBefore, log().size)
        assertTrue(inDir.listFiles()!!.none { it.name.startsWith("speed-test") || it.name.endsWith(".ddpart") })
        assertTrue(phoneFiles.listFiles()!!.none { it.name.startsWith("speed-test") })
        val afterFile = File(codeFile!!.parentFile, "after-test.bin").apply { writeBytes(ByteArray(9_000_000) { (it % 7).toByte() }) }
        assertEquals(null, cm.sendFiles(listOf(DiskFile(afterFile))))
        val afterTest = withTimeout(60_000) { cm.transfers.first { l -> l.first().name == "after-test.bin" && !l.first().active } }.first()
        assertEquals(afterTest.detail, TransferState.DONE, afterTest.state)
        assertEquals(sr.upLanes, afterTest.lanes)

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
