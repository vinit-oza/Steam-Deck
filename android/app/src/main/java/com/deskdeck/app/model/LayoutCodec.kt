package com.deskdeck.app.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Reads and writes layouts and tiles as JSON. Plain Kotlin so it can be tested off-device. */
object LayoutCodec {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "type"
        prettyPrint = false
    }

    fun decode(text: String): DeckLayout {
        val o = DeckLayout.migrate(json.parseToJsonElement(text).jsonObject)
        return json.decodeFromJsonElement(DeckLayout.serializer(), o).normalized()
    }

    fun encode(layout: DeckLayout): String = json.encodeToString(DeckLayout.serializer(), layout)
    fun toJson(layout: DeckLayout): JsonObject = json.encodeToJsonElement(DeckLayout.serializer(), layout).jsonObject

    /**
     * Checks a tile sent by the PC with the same rules as the phone's own editor.
     * Returns the tile to save (keeping the existing tile's id) or the reason it was refused.
     */
    fun tileFromPc(o: JsonObject, keepId: String): Result<Tile> {
        val t = try {
            json.decodeFromJsonElement(Tile.serializer(), o)
        } catch (e: Exception) {
            return Result.failure(IllegalArgumentException("The phone doesn't understand that tile"))
        }
        val label = t.label.trim()
        if (label.length > 40) return fail("Keep the name to 40 characters or fewer")
        val action = when (val a = t.action) {
            null -> null
            is PcHotkey -> when (val r = Hotkeys.parse(a.combo)) {
                is Hotkeys.Result.Ok -> PcHotkey(r.canonical)
                is Hotkeys.Result.Invalid -> return fail(r.message)
            }
            is PcOpenUrl -> when (val r = LinkRules.checkWeb(a.url)) {
                is LinkRules.Result.Ok -> PcOpenUrl(r.uri)
                is LinkRules.Result.Invalid -> return fail(r.message)
            }
            is OpenLink -> when (val r = LinkRules.check(a.uri)) {
                is LinkRules.Result.Ok -> OpenLink(r.uri)
                is LinkRules.Result.Invalid -> return fail(r.message)
            }
            is PcLaunchApp -> if (a.appId.isBlank()) return fail("Pick an app") else a
            is PcMicToggle -> PcMicToggle("toggle")
            is OpenPhoneApp -> if (a.packageName.isBlank()) return fail("Pick a phone app") else a
            is PcMedia -> a
        }
        return Result.success(Tile(keepId, if (action == null) "" else label, t.icon, t.color, action))
    }

    private fun fail(m: String) = Result.failure<Tile>(IllegalArgumentException(m))
}
