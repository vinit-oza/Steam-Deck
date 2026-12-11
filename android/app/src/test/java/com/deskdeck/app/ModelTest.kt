package com.deskdeck.app

import com.deskdeck.app.model.DeckLayout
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

    @Test fun layoutAlwaysHasSixTilesAndMovesKeepOthers() {
        val l = DeckLayout(tiles = listOf(Tile("a"), Tile("a"))).normalized()
        assertEquals(6, l.tiles.size)
        assertEquals(6, l.tiles.map { it.id }.toSet().size)
        val d = Defaults.layout().normalized()
        val moved = d.move(0, 3, d.tiles[0].copy(label = "X"))
        assertEquals(listOf("t2", "t3", "t4", "t1", "t5", "t6"), moved.tiles.map { it.id })
        assertEquals("X", moved.tiles[3].label)
    }

    @Test fun layoutJsonRoundTrip() {
        val d = Defaults.layout().replace(5, Tile("t6", "Mine", "star", action = PcHotkey("Ctrl+Alt+K")))
        val codec = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true; classDiscriminator = "type"; prettyPrint = true }
        val json = codec.encodeToString(DeckLayout.serializer(), d)
        assertEquals(d, codec.decodeFromString(DeckLayout.serializer(), json))
        assertTrue(json.contains("\"type\": \"pc_hotkey\""))
    }

    @Test fun hkdfMatchesRfc5869Case1() {
        fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val okm = DdCrypto.hkdf(hex("0b".repeat(22)), hex("000102030405060708090a0b0c"), hex("f0f1f2f3f4f5f6f7f8f9"), 42)
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", okm.joinToString("") { "%02x".format(it) })
    }
}
