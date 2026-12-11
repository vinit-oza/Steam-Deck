package com.deskdeck.app.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What a tile does. Phone actions run on the phone and never need the PC.
 * PC actions are sent to the paired Windows companion.
 */
@Serializable
sealed interface TileAction {
    val runsOnPc: Boolean
}

@Serializable
@SerialName("phone_app")
data class OpenPhoneApp(val packageName: String, val appLabel: String) : TileAction {
    override val runsOnPc get() = false
}

@Serializable
@SerialName("phone_link")
data class OpenLink(val uri: String) : TileAction {
    override val runsOnPc get() = false
}

@Serializable
@SerialName("pc_hotkey")
data class PcHotkey(val combo: String) : TileAction {
    override val runsOnPc get() = true
}

@Serializable
@SerialName("pc_launch")
data class PcLaunchApp(val appId: String, val appName: String) : TileAction {
    override val runsOnPc get() = true
}

@Serializable
@SerialName("pc_media")
data class PcMedia(val key: MediaKey) : TileAction {
    override val runsOnPc get() = true
}

/** Opens an http(s) web address (e.g. www.youtube.com) in the PC's default browser. */
@Serializable
@SerialName("pc_url")
data class PcOpenUrl(val url: String) : TileAction {
    override val runsOnPc get() = true
}

/** Mutes or unmutes the PC's default microphone for all apps. */
@Serializable
@SerialName("pc_mic")
data class PcMicToggle(val mode: String = "toggle") : TileAction {
    override val runsOnPc get() = true
}

@Serializable
enum class MediaKey(val wire: String, val label: String) {
    PLAY_PAUSE("play_pause", "Play / Pause"),
    NEXT("next", "Next track"),
    PREVIOUS("previous", "Previous track"),
    STOP("stop", "Stop"),
    VOLUME_UP("volume_up", "Volume up"),
    VOLUME_DOWN("volume_down", "Volume down"),
    MUTE("mute", "Mute"),
}

@Serializable
enum class TileColor(val argb: Long) {
    BLUE(0xFF3B82F6), TEAL(0xFF14B8A6), GREEN(0xFF22C55E), AMBER(0xFFF59E0B),
    ORANGE(0xFFF97316), ROSE(0xFFF43F5E), VIOLET(0xFF8B5CF6), SLATE(0xFF94A3B8),
}

@Serializable
data class Tile(
    val id: String,
    val label: String = "",
    val icon: String = "apps",
    val color: TileColor = TileColor.BLUE,
    val action: TileAction? = null,
) {
    val isEmpty get() = action == null
}

@Serializable
data class DeckLayout(val version: Int = CURRENT_VERSION, val tiles: List<Tile>) {
    companion object {
        const val CURRENT_VERSION = 1
        const val TILE_COUNT = 6
    }

    /** Always exactly six tiles with unique ids, so a damaged or older file can't break the grid. */
    fun normalized(): DeckLayout {
        val seen = HashSet<String>()
        val fixed = tiles.take(TILE_COUNT).mapIndexed { i, t -> if (seen.add(t.id)) t else t.copy(id = "tile-$i-${t.id}") }
        val padded = fixed + (fixed.size until TILE_COUNT).map { Tile(id = "tile-new-$it") }
        return copy(version = CURRENT_VERSION, tiles = padded)
    }

    fun replace(index: Int, tile: Tile) = copy(tiles = tiles.toMutableList().also { it[index] = tile })

    /** Saves [tile] (edited copy of the tile at [from]) at position [to], shifting the others. */
    fun move(from: Int, to: Int, tile: Tile): DeckLayout {
        val list = tiles.toMutableList()
        list.removeAt(from)
        list.add(to.coerceIn(0, list.size), tile)
        return copy(tiles = list)
    }
}

object Defaults {
    /** Editable starting tiles. None are locked; the user can change or clear every one. */
    fun layout() = DeckLayout(
        tiles = listOf(
            Tile("t1", "Phone settings", "settings", TileColor.SLATE, OpenPhoneApp("com.android.settings", "Settings")),
            Tile("t2", "Play / Pause", "play_pause", TileColor.VIOLET, PcMedia(MediaKey.PLAY_PAUSE)),
            Tile("t3", "Next track", "skip_next", TileColor.VIOLET, PcMedia(MediaKey.NEXT)),
            Tile("t4", "Mute PC mic", "mic_off", TileColor.ROSE, PcMicToggle()),
            Tile("t5", "Show desktop", "desktop", TileColor.BLUE, PcHotkey("Win+D")),
            Tile("t6", "YouTube on PC", "video", TileColor.ORANGE, PcOpenUrl("https://www.youtube.com")),
        ),
    )
}
