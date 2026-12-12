package com.deskdeck.app.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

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

/** Rows and columns of tiles on one page. Landscape swaps them so tiles keep a sensible shape. */
@Serializable
data class GridSize(val columns: Int = 2, val rows: Int = 3) {
    val size get() = columns * rows
    fun forOrientation(landscape: Boolean) = if (landscape && rows > columns) GridSize(rows, columns) else this
    val label get() = "$columns × $rows"

    companion object {
        val PRESETS = listOf(GridSize(2, 2), GridSize(2, 3), GridSize(3, 3), GridSize(3, 4))
        val DEFAULT = GridSize(2, 3)
    }
}

@Serializable
data class DeckPage(val id: String, val name: String = "", val tiles: List<Tile> = emptyList())

/**
 * The whole deck: one grid size shared by up to [MAX_PAGES] swipeable pages.
 * Version 1 files (a single list of six tiles) are migrated by [migrate].
 */
@Serializable
data class DeckLayout(
    val version: Int = CURRENT_VERSION,
    val grid: GridSize = GridSize.DEFAULT,
    val pages: List<DeckPage> = emptyList(),
) {
    companion object {
        const val CURRENT_VERSION = 2
        const val MAX_PAGES = 8
        const val MAX_PAGE_NAME = 20

        /** Turns a version 1 object (`{"version":1,"tiles":[...]}`) into the version 2 shape. */
        fun migrate(o: JsonObject): JsonObject {
            if (o["pages"] != null || o["tiles"] == null) return o
            return buildJsonObject {
                put("version", CURRENT_VERSION)
                put("grid", buildJsonObject { put("columns", 2); put("rows", 3) })
                put("pages", buildJsonArray {
                    add(buildJsonObject { put("id", "p1"); put("name", "Main"); put("tiles", o["tiles"]!!) })
                })
            }
        }
    }

    val pageCount get() = pages.size
    fun page(i: Int) = pages[i.coerceIn(0, pages.size - 1)]
    fun tile(page: Int, index: Int): Tile = page(page).tiles[index]

    /** Every page has exactly grid.size tiles, ids are unique, and the grid and page count are within limits. */
    fun normalized(): DeckLayout {
        val g = if (grid in GridSize.PRESETS) grid else GridSize.PRESETS.minBy { kotlin.math.abs(it.size - grid.size) }
        val seenTiles = HashSet<String>()
        val seenPages = HashSet<String>()
        val src = pages.ifEmpty { listOf(DeckPage("p1", "Main")) }.take(MAX_PAGES)
        val fixed = src.mapIndexed { p, page ->
            val pid = if (seenPages.add(page.id) && page.id.isNotBlank()) page.id else "p${p + 1}-${seenPages.size}".also { seenPages.add(it) }
            val tiles = page.tiles.take(g.size).mapIndexed { i, t ->
                if (seenTiles.add(t.id)) t else t.copy(id = "tile-$p-$i-${t.id}").also { seenTiles.add(it.id) }
            }
            val padded = tiles + (tiles.size until g.size).map { i -> Tile(id = freshId(seenTiles, "tile-$pid-$i")) }
            DeckPage(pid, page.name.take(MAX_PAGE_NAME), padded)
        }
        return DeckLayout(CURRENT_VERSION, g, fixed)
    }

    fun replace(page: Int, index: Int, tile: Tile) = copy(pages = pages.mapIndexed { p, pg ->
        if (p != page) pg else pg.copy(tiles = pg.tiles.toMutableList().also { it[index] = tile })
    })

    /** Saves [tile] (edited copy of the tile at [from]) at position [to] on the same page, shifting the others. */
    fun move(page: Int, from: Int, to: Int, tile: Tile) = copy(pages = pages.mapIndexed { p, pg ->
        if (p != page) pg else {
            val list = pg.tiles.toMutableList()
            list.removeAt(from)
            list.add(to.coerceIn(0, list.size), tile)
            pg.copy(tiles = list)
        }
    })

    /**
     * Drag and drop: swaps the tile at ([fromPage], [fromIndex]) with the one at ([toPage], [toIndex]), on the same
     * page or across pages. Dropping on an empty spot simply moves the tile there. Out-of-range positions change nothing.
     */
    fun swap(fromPage: Int, fromIndex: Int, toPage: Int, toIndex: Int): DeckLayout {
        val a = pages.getOrNull(fromPage)?.tiles?.getOrNull(fromIndex) ?: return this
        val b = pages.getOrNull(toPage)?.tiles?.getOrNull(toIndex) ?: return this
        if (fromPage == toPage && fromIndex == toIndex) return this
        return copy(pages = pages.mapIndexed { p, pg ->
            if (p != fromPage && p != toPage) pg
            else pg.copy(tiles = pg.tiles.mapIndexed { i, t ->
                when {
                    p == fromPage && i == fromIndex -> b
                    p == toPage && i == toIndex -> a
                    else -> t
                }
            })
        })
    }

    /**
     * A move asked for by the PC. The tile ids say what the PC's window showed, so a move based on an out-of-date
     * view (the phone changed in the meantime) is refused instead of moving the wrong tile.
     */
    fun moveFromPc(fromPage: Int, fromIndex: Int, fromId: String?, toPage: Int, toIndex: Int, toId: String?): Result<DeckLayout> {
        val a = pages.getOrNull(fromPage)?.tiles?.getOrNull(fromIndex)
            ?: return Result.failure(IllegalArgumentException("That tile no longer exists"))
        val b = pages.getOrNull(toPage)?.tiles?.getOrNull(toIndex)
            ?: return Result.failure(IllegalArgumentException("That spot no longer exists"))
        if ((fromId != null && a.id != fromId) || (toId != null && b.id != toId))
            return Result.failure(IllegalStateException("The tiles changed on the phone. Try again."))
        return Result.success(swap(fromPage, fromIndex, toPage, toIndex))
    }

    fun canAddPage() = pages.size < MAX_PAGES

    fun addPage(name: String): DeckLayout {
        if (!canAddPage()) return this
        val ids = pages.map { it.id }.toSet()
        var n = pages.size + 1
        while ("p$n" in ids) n++
        return copy(pages = pages + DeckPage("p$n", name.take(MAX_PAGE_NAME)))
    }

    fun renamePage(page: Int, name: String) = copy(pages = pages.mapIndexed { p, pg -> if (p == page) pg.copy(name = name.trim().take(MAX_PAGE_NAME)) else pg })

    /** The last page can't be removed; clear its tiles instead. */
    fun deletePage(page: Int) = if (pages.size <= 1) this else copy(pages = pages.filterIndexed { p, _ -> p != page })

    /**
     * Changes the grid without losing shortcuts. When pages shrink, tiles that no longer fit move to the
     * first empty slots on later pages, or to new pages. Returns null if that would need more than [MAX_PAGES].
     */
    fun withGrid(g: GridSize): DeckLayout? {
        if (g == grid) return this
        val kept = pages.map { pg -> pg.copy(tiles = pg.tiles.take(g.size).toMutableList()) }.toMutableList()
        val overflow = pages.flatMap { pg -> pg.tiles.drop(g.size).filter { !it.isEmpty } }.toMutableList()
        // Fill empty spots first, starting with the page the tile came from would be nicer but order is simpler to predict.
        for ((p, pg) in kept.withIndex()) {
            if (overflow.isEmpty()) break
            val list = (pg.tiles + List((g.size - pg.tiles.size).coerceAtLeast(0)) { Tile(id = "tmp-$p-$it") }).toMutableList()
            for (i in list.indices) if (list[i].isEmpty && overflow.isNotEmpty()) list[i] = overflow.removeAt(0)
            kept[p] = pg.copy(tiles = list)
        }
        while (overflow.isNotEmpty()) {
            if (kept.size >= MAX_PAGES) return null
            val ids = kept.map { it.id }.toSet()
            var n = kept.size + 1
            while ("p$n" in ids) n++
            kept += DeckPage("p$n", "Page $n", overflow.take(g.size))
            repeat(minOf(g.size, overflow.size)) { overflow.removeAt(0) }
        }
        return DeckLayout(CURRENT_VERSION, g, kept).normalized()
    }

    /** All tiles on every page, in order. */
    val allTiles get() = pages.flatMap { it.tiles }
}

private fun freshId(seen: MutableSet<String>, base: String): String {
    var id = base
    var n = 0
    while (!seen.add(id)) id = "$base-${++n}"
    return id
}

object Defaults {
    /** Editable starting tiles. None are locked; the user can change or clear every one. */
    fun layout() = DeckLayout(
        grid = GridSize.DEFAULT,
        pages = listOf(DeckPage("p1", "Main", starterTiles())),
    ).normalized()

    fun starterTiles() = listOf(
            Tile("t1", "Phone settings", "settings", TileColor.SLATE, OpenPhoneApp("com.android.settings", "Settings")),
            Tile("t2", "Play / Pause", "play_pause", TileColor.VIOLET, PcMedia(MediaKey.PLAY_PAUSE)),
            Tile("t3", "Next track", "skip_next", TileColor.VIOLET, PcMedia(MediaKey.NEXT)),
            Tile("t4", "Mute PC mic", "mic_off", TileColor.ROSE, PcMicToggle()),
            Tile("t5", "Show desktop", "desktop", TileColor.BLUE, PcHotkey("Win+D")),
            Tile("t6", "YouTube on PC", "video", TileColor.ORANGE, PcOpenUrl("https://www.youtube.com")),
        )
}
