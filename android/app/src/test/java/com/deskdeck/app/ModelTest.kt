package com.deskdeck.app

import com.deskdeck.app.model.DeckLayout
import com.deskdeck.app.model.DeckPage
import com.deskdeck.app.model.GridSize
import com.deskdeck.app.model.LayoutCodec
import com.deskdeck.app.model.PcOpenUrl
import kotlinx.serialization.json.jsonObject
import com.deskdeck.app.model.Defaults
import com.deskdeck.app.model.Hotkeys
import com.deskdeck.app.model.LinkRules
import com.deskdeck.app.model.PcHotkey
import com.deskdeck.app.model.Tile
import com.deskdeck.app.net.DdCrypto
import com.deskdeck.app.net.PairingPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelTest {
    @Test fun hotkeysMatchCompanionGrammar() {
        val ok = mapOf(
            "Ctrl+Shift+M" to "Ctrl+Shift+M", "shift + ctrl + m" to "Ctrl+Shift+M", "Win+D" to "Win+D",
            "Ctrl++" to "Ctrl+=", "Alt+F4" to "Alt+F4", "F13" to "F13", "ctrl+alt+left" to "Ctrl+Alt+Left",
        )
        ok.forEach { (input, canonical) -> assertEquals(input, canonical, (Hotkeys.parse(input) as Hotkeys.Result.Ok).canonical) }
        listOf("", "Ctrl+Shift", "Ctrl+A+B", "Ctrl+Ctrl+A", "Ctrl+Banana", "Ctrl+Alt+Delete", "Win+L").forEach {
            assertTrue(it, Hotkeys.parse(it) is Hotkeys.Result.Invalid)
        }
    }

    @Test fun linkRules() {
        assertEquals("https://example.com", (LinkRules.check("example.com") as LinkRules.Result.Ok).uri)
        assertTrue(LinkRules.check("https://a.b/c?d=1") is LinkRules.Result.Ok)
        assertTrue(LinkRules.check("mailto:me@example.com") is LinkRules.Result.Ok)
        assertTrue(LinkRules.check("spotify:playlist:123") is LinkRules.Result.Ok)
        listOf("file:///sdcard/x", "intent://x#Intent;end", "javascript:alert(1)", "content://x/y", "", "not a link").forEach {
            assertTrue(it, LinkRules.check(it) is LinkRules.Result.Invalid)
        }
    }

    @Test fun pcWebsiteRules() {
        assertEquals("https://www.youtube.com", (LinkRules.checkWeb("www.youtube.com") as LinkRules.Result.Ok).uri)
        assertTrue(LinkRules.checkWeb("https://music.youtube.com/x") is LinkRules.Result.Ok)
        listOf("mailto:a@b.com", "spotify:x", "file:///c:/x", "https://user@evil.com", "youtube").forEach {
            assertTrue(it, LinkRules.checkWeb(it) is LinkRules.Result.Invalid)
        }
    }

    @Test fun pairingPayloadFromQrAndManual() {
        val p = PairingPayload.fromQr("deskdeck://pair?v=1&h=192.168.1.20%2C10.0.0.4&p=47821&c=ABCDE12345&n=MY-PC").getOrThrow()
        assertEquals(listOf("192.168.1.20", "10.0.0.4"), p.hosts)
        assertEquals("ABCDE12345", p.code)
        assertEquals("MY-PC", p.pcName)
        assertTrue(PairingPayload.fromQr("https://evil.example").isFailure)
        assertEquals("0BCDE11234", PairingPayload.manual("192.168.1.2", "", "obcde-il234").getOrThrow().code)
        assertTrue(PairingPayload.manual("192.168.1.2", "99999", "ABCDE-12345").isFailure)
        assertTrue(PairingPayload.manual("192.168.1.2", "47821", "ABC").isFailure)
    }

    @Test fun layoutPagesAlwaysFillTheGridAndMovesKeepOthers() {
        val l = DeckLayout(pages = listOf(DeckPage("p", tiles = listOf(Tile("a"), Tile("a"))))).normalized()
        assertEquals(6, l.page(0).tiles.size)
        assertEquals(6, l.allTiles.map { it.id }.toSet().size)
        val d = Defaults.layout()
        val moved = d.move(0, 0, 3, d.tile(0, 0).copy(label = "X"))
        assertEquals(listOf("t2", "t3", "t4", "t1", "t5", "t6"), moved.page(0).tiles.map { it.id })
        assertEquals("X", moved.tile(0, 3).label)
    }

    @Test fun version1FilesMigrateToOnePage() {
        val v1 = """{"version":1,"tiles":[{"id":"a","label":"Hi","action":{"type":"pc_hotkey","combo":"Ctrl+K"}}]}"""
        val l = LayoutCodec.decode(v1)
        assertEquals(2, l.version)
        assertEquals(GridSize(2, 3), l.grid)
        assertEquals(1, l.pageCount)
        assertEquals(PcHotkey("Ctrl+K"), l.tile(0, 0).action)
        assertEquals(6, l.page(0).tiles.size)
    }

    @Test fun shrinkingTheGridMovesShortcutsInsteadOfDroppingThem() {
        val d = Defaults.layout() // 2x3 with six shortcuts
        val small = d.withGrid(GridSize(2, 2))!!
        assertEquals(2, small.pageCount)
        assertEquals(d.allTiles.filter { !it.isEmpty }.map { it.id }, small.allTiles.filter { !it.isEmpty }.map { it.id })
        val big = small.withGrid(GridSize(3, 4))!!
        assertEquals(12, big.page(0).tiles.size)
        assertEquals(6, big.allTiles.count { !it.isEmpty })
        // Too many shortcuts for 8 pages of 2x2 is refused rather than losing any.
        val full = DeckLayout(grid = GridSize(3, 4), pages = (1..8).map { p -> DeckPage("p$p", tiles = (1..12).map { Tile("t$p-$it", action = PcHotkey("F$it")) }) }).normalized()
        assertEquals(null, full.withGrid(GridSize(2, 2)))
    }

    @Test fun pagesCanBeAddedRenamedAndDeleted() {
        var l = Defaults.layout()
        repeat(10) { l = l.addPage("P") }
        assertEquals(DeckLayout.MAX_PAGES, l.normalized().pageCount)
        l = l.renamePage(1, "  Streaming  ").normalized()
        assertEquals("Streaming", l.page(1).name)
        l = l.deletePage(1)
        assertEquals(DeckLayout.MAX_PAGES - 1, l.pageCount)
        var one = Defaults.layout()
        one = one.deletePage(0)
        assertEquals(1, one.pageCount) // the last page stays
    }

    @Test fun tilesFromThePcAreCheckedLikeThePhoneEditor() {
        fun tile(action: String) = kotlinx.serialization.json.Json.parseToJsonElement("""{"id":"pc","label":"L","icon":"star","color":"GREEN","action":$action}""").jsonObject
        val ok = LayoutCodec.tileFromPc(tile("""{"type":"pc_hotkey","combo":"ctrl+shift+m"}"""), "keep").getOrThrow()
        assertEquals("keep", ok.id)
        assertEquals(PcHotkey("Ctrl+Shift+M"), ok.action)
        assertEquals(PcOpenUrl("https://www.youtube.com"), LayoutCodec.tileFromPc(tile("""{"type":"pc_url","url":"www.youtube.com"}"""), "k").getOrThrow().action)
        assertTrue(LayoutCodec.tileFromPc(tile("""{"type":"pc_hotkey","combo":"Win+L"}"""), "k").isFailure)
        assertTrue(LayoutCodec.tileFromPc(tile("""{"type":"pc_url","url":"javascript:alert(1)"}"""), "k").isFailure)
        assertTrue(LayoutCodec.tileFromPc(tile("""{"type":"phone_link","uri":"file:///sdcard/x"}"""), "k").isFailure)
        assertTrue(LayoutCodec.tileFromPc(tile("""{"type":"shell","cmd":"rm"}"""), "k").isFailure)
        assertEquals(null, LayoutCodec.tileFromPc(tile("null"), "k").getOrThrow().action)
    }

    @Test fun layoutJsonRoundTrip() {
        val d = Defaults.layout().replace(0, 5, Tile("t6", "Mine", "star", action = PcHotkey("Ctrl+Alt+K"))).addPage("Two").normalized()
        val json = LayoutCodec.encode(d)
        assertEquals(d, LayoutCodec.decode(json))
        assertTrue(json.contains("\"type\":\"pc_hotkey\""))
    }

    @Test fun hkdfMatchesRfc5869Case1() {
        fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val okm = DdCrypto.hkdf(hex("0b".repeat(22)), hex("000102030405060708090a0b0c"), hex("f0f1f2f3f4f5f6f7f8f9"), 42)
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", okm.joinToString("") { "%02x".format(it) })
    }

    @Test fun pcStatsReadRamDetailsAndTopApps() {
        val o = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"ram":{"used":8589934592,"total":17179869184,"available":8589934592,"cached":3221225472,"committed":10737418240,
               "commitLimit":21474836480,"processes":211,"type":"DDR4","speed":3200,"sticks":2,"slots":4},
               "topApps":[{"name":"chrome","bytes":2147483648},{"name":"Code","bytes":1073741824},{"bytes":5}]}""",
        ).jsonObject
        val s = com.deskdeck.app.net.PcStats.parse(o)
        assertEquals(8L shl 30, s.ramUsed)
        assertEquals(16L shl 30, s.ramTotal)
        assertEquals(com.deskdeck.app.net.PcStats.Ram(8L shl 30, 3L shl 30, 10L shl 30, 20L shl 30, 211, "DDR4", 3200, 2, 4), s.ram)
        assertEquals(listOf("chrome", "Code"), s.topApps.map { it.name })
        // An older PC app sends only used/total: the rest stays empty instead of failing.
        val old = com.deskdeck.app.net.PcStats.parse(kotlinx.serialization.json.Json.parseToJsonElement("""{"ram":{"used":1,"total":2}}""").jsonObject)
        assertEquals(com.deskdeck.app.net.PcStats.Ram(), old.ram)
        assertTrue(old.topApps.isEmpty())
    }

    @Test fun transferSpeedMeterShowsRecentSpeed() {
        val m = com.deskdeck.app.net.RateMeter()
        m.add(1_000_000)
        Thread.sleep(120)
        m.add(1_000_000)
        assertTrue(m.current > 0)
        assertTrue(m.average > 0)
        Thread.sleep(1600)
        assertEquals(0.0, m.current, 0.0) // nothing for 1.5 s: shows as stalled, not the old speed
    }

    @Test fun speedTestPicksFourConnectionsOnlyWhenClearlyFaster() {
        val r = com.deskdeck.app.net.SpeedResult(up1 = 12e6, up4 = 12.2e6, down1 = 10e6, down4 = 14e6, atMs = 1)
        assertEquals(1, r.upLanes)   // 2% faster isn't worth four connections
        assertEquals(4, r.downLanes)
        assertTrue(r.complete)
        assertEquals(1, com.deskdeck.app.net.FileTransfer.lanesFor(1_000_000, 4)) // small batches: always one
        assertEquals(4, com.deskdeck.app.net.FileTransfer.lanesFor(50_000_000, 4))
        assertEquals(1, com.deskdeck.app.net.FileTransfer.lanesFor(50_000_000, 1))
    }

    @Test fun dragSwapsTilesOnAPageAndAcrossPages() {
        val l = Defaults.layout().normalized().addPage("Two").normalized()
        val a = l.tile(0, 0); val b = l.tile(0, 1); val empty = l.tile(1, 3)
        // Same page: the two swap, nothing else moves.
        val s1 = l.swap(0, 0, 0, 1)
        assertEquals(b, s1.tile(0, 0)); assertEquals(a, s1.tile(0, 1))
        assertEquals(l.pages[0].tiles.drop(2), s1.pages[0].tiles.drop(2))
        // Onto an empty spot on another page: the tile moves there and leaves an empty spot behind.
        val s2 = l.swap(0, 0, 1, 3)
        assertEquals(a, s2.tile(1, 3)); assertEquals(empty, s2.tile(0, 0)); assertTrue(s2.tile(0, 0).isEmpty)
        assertEquals(s2, s2.normalized())
        // Out of range or onto itself: unchanged.
        assertEquals(l, l.swap(0, 0, 0, 0)); assertEquals(l, l.swap(0, 0, 5, 0)); assertEquals(l, l.swap(0, 99, 0, 1))
        // From the PC: ids must match what the PC showed.
        assertEquals(s1, l.moveFromPc(0, 0, a.id, 0, 1, b.id).getOrThrow())
        assertEquals("The tiles changed on the phone. Try again.", l.moveFromPc(0, 0, b.id, 0, 1, a.id).exceptionOrNull()?.message)
        assertEquals("That spot no longer exists", l.moveFromPc(0, 0, a.id, 7, 0, null).exceptionOrNull()?.message)
        // The wire message.
        val m = kotlinx.serialization.json.Json.parseToJsonElement("""{"t":"move_tile","from":{"page":0,"index":2,"id":"x"},"to":{"page":1,"index":0}}""").jsonObject
        assertEquals(com.deskdeck.app.net.TileMove(0, 2, "x", 1, 0, null), com.deskdeck.app.net.TileMove.parse(m))
        assertEquals(null, com.deskdeck.app.net.TileMove.parse(kotlinx.serialization.json.Json.parseToJsonElement("""{"t":"move_tile","from":{"page":0}}""").jsonObject))
    }

    @Test fun clockOptionsReadSavedNamesAndLedDigits() {
        // Saved names from older versions keep working; unknown names fall back instead of crashing.
        assertEquals(com.deskdeck.app.model.ClockStyle.DIGITAL, com.deskdeck.app.model.ClockText.parse("DIGITAL", com.deskdeck.app.model.ClockStyle.BOLD))
        assertEquals(com.deskdeck.app.model.ClockStyle.STACKED, com.deskdeck.app.model.ClockText.parse("STACKED", com.deskdeck.app.model.ClockStyle.DIGITAL))
        assertEquals(com.deskdeck.app.model.ClockFont.DEFAULT, com.deskdeck.app.model.ClockText.parse("COMIC", com.deskdeck.app.model.ClockFont.DEFAULT))
        assertEquals(com.deskdeck.app.model.DigitMotion.FADE, com.deskdeck.app.model.ClockText.parse(null, com.deskdeck.app.model.DigitMotion.FADE))
        assertEquals("Classic", com.deskdeck.app.model.ClockStyle.DIGITAL.label)
        // The second colour is yellow on a white clock, white otherwise.
        assertEquals(com.deskdeck.app.model.ClockColor.YELLOW, com.deskdeck.app.model.ClockColor.WHITE.accent)
        assertEquals(com.deskdeck.app.model.ClockColor.WHITE, com.deskdeck.app.model.ClockColor.GREEN.accent)
        // LED hours: blank leading digit in 12-hour mode, zero-padded in 24-hour mode.
        val h = com.deskdeck.app.model.ClockText::hours
        assertEquals(listOf("12", " 1", " 9", "12", " 1", "11"), listOf(0, 1, 9, 12, 13, 23).map { h(it, false) })
        assertEquals(listOf("00", "01", "09", "12", "13", "23"), listOf(0, 1, 9, 12, 13, 23).map { h(it, true) })
        // Seven segments: 8 lights all, 1 lights b and c, a blank lights none.
        val seg = com.deskdeck.app.model.ClockText::segments
        assertEquals(0b1111111, seg('8'))
        assertEquals(0b0000110, seg('1'))
        assertEquals(0, seg(' '))
        assertEquals(listOf(6, 2, 5, 5, 4, 5, 6, 3, 7, 6), "0123456789".map { Integer.bitCount(seg(it)) })
    }

    @Test fun tilesShowWhatThePcReports() {
        val live = com.deskdeck.app.net.PcLive(
            com.deskdeck.app.net.NowPlaying("Taare", "Artist", "Chrome", true, 10.0, 200.0, true, false, true, null, 0),
            volume = 0.42f, muted = false, brightness = 70, micMuted = true,
        )
        fun st(a: com.deskdeck.app.model.TileAction, l: com.deskdeck.app.net.PcLive? = live, tap: Boolean? = null, pc: Boolean = true) =
            com.deskdeck.app.model.TileStates.of(a, l, pc, tap)
        assertEquals(com.deskdeck.app.model.TileState("Mic muted", false, "mic_off"), st(com.deskdeck.app.model.PcMicToggle()))
        assertEquals("Mic on", st(com.deskdeck.app.model.PcMicToggle(), live.copy(micMuted = false))!!.text)
        assertEquals("Playing", st(com.deskdeck.app.model.PcMedia(com.deskdeck.app.model.MediaKey.PLAY_PAUSE))!!.text)
        assertEquals("Paused", st(com.deskdeck.app.model.PcMedia(com.deskdeck.app.model.MediaKey.PLAY_PAUSE), live.copy(media = live.media!!.copy(playing = false)))!!.text)
        assertEquals("Taare", st(com.deskdeck.app.model.PcMedia(com.deskdeck.app.model.MediaKey.NEXT))!!.text)
        assertEquals("Volume 42%", st(com.deskdeck.app.model.PcMedia(com.deskdeck.app.model.MediaKey.VOLUME_UP))!!.text)
        // Keys can't be checked: only "Sent" after a tap, nothing otherwise.
        assertEquals(null, st(PcHotkey("Ctrl+C")))
        assertEquals("Sent", st(PcHotkey("Ctrl+C"), tap = true)!!.text)
        assertEquals("Didn't work", st(PcHotkey("Ctrl+C"), tap = false)!!.text)
        // Older PC app (no mic state) falls back to the tap result; offline PC tiles show nothing.
        assertEquals("Sent", st(com.deskdeck.app.model.PcMicToggle(), live.copy(micMuted = null), tap = true)!!.text)
        assertEquals(null, st(com.deskdeck.app.model.PcMicToggle(), pc = false))
    }
}
