package com.deskdeck.app.data

import androidx.core.util.AtomicFile
import com.deskdeck.app.model.DeckLayout
import com.deskdeck.app.model.DeckPage
import com.deskdeck.app.model.Defaults
import com.deskdeck.app.model.LayoutCodec
import com.deskdeck.app.model.Tile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Saves the tile layout to a local JSON file. Writes are atomic and happen off the main thread. */
class LayoutRepository(private val file: File) {
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "layout-writer").apply { isDaemon = true } }
    private val _layout = MutableStateFlow(load())
    val layout: StateFlow<DeckLayout> = _layout.asStateFlow()

    @Synchronized
    fun update(transform: (DeckLayout) -> DeckLayout) {
        val next = transform(_layout.value).normalized()
        if (next == _layout.value) return
        _layout.value = next
        writer.execute { write(next) }
    }

    /** Puts the starter tiles back on the first page, keeping the grid size and other pages. */
    fun resetToDefaults() = update { l ->
        val starter = Defaults.starterTiles()
        val first = l.pages.first()
        val tiles = first.tiles.mapIndexed { i, t -> starter.getOrNull(i) ?: Tile(id = t.id) }
        val overflow = starter.drop(first.tiles.size)
        var next = l.copy(pages = listOf(first.copy(tiles = tiles)) + l.pages.drop(1))
        // A 2×2 grid can't hold all six starters on page 1; the rest go to the next empty spots.
        if (overflow.isNotEmpty()) next = next.copy(pages = next.pages.toMutableList().also { pages ->
            val queue = overflow.toMutableList()
            for (p in 1 until pages.size) {
                pages[p] = pages[p].copy(tiles = pages[p].tiles.map { if (it.isEmpty && queue.isNotEmpty()) queue.removeAt(0) else it })
            }
            while (queue.isNotEmpty() && pages.size < DeckLayout.MAX_PAGES) {
                pages += DeckPage("starter-${pages.size}", "Page ${pages.size + 1}", queue.take(l.grid.size))
                repeat(minOf(l.grid.size, queue.size)) { queue.removeAt(0) }
            }
        })
        next
    }

    /** Applies a tile edit sent from the PC, after the same checks the phone's editor uses. */
    fun applyFromPc(page: Int, index: Int, tile: kotlinx.serialization.json.JsonObject): String? {
        val current = _layout.value
        if (page !in current.pages.indices) return "That page no longer exists"
        if (index !in current.pages[page].tiles.indices) return "That tile no longer exists"
        val keepId = current.tile(page, index).id
        val t = LayoutCodec.tileFromPc(tile, keepId).getOrElse { return it.message }
        update { it.replace(page, index, t) }
        return null
    }

    /** Swaps two tiles as asked by the PC (drag and drop in its window). Returns null on success, or why not. */
    @Synchronized
    fun moveFromPc(fromPage: Int, fromIndex: Int, fromId: String?, toPage: Int, toIndex: Int, toId: String?): String? {
        val next = _layout.value.moveFromPc(fromPage, fromIndex, fromId, toPage, toIndex, toId).getOrElse { return it.message }
        update { next }
        return null
    }

    /** Blocks until pending writes reach disk. Used by tests. */
    fun awaitWrites() {
        writer.submit {}.get(5, TimeUnit.SECONDS)
    }

    private fun load(): DeckLayout {
        if (!file.exists()) return Defaults.layout().normalized()
        return try {
            LayoutCodec.decode(AtomicFile(file).readFully().decodeToString())
        } catch (e: Exception) {
            // Keep the unreadable file for inspection instead of silently overwriting it.
            file.copyTo(File(file.parentFile, file.name + ".unreadable"), overwrite = true)
            Defaults.layout().normalized()
        }
    }

    private fun write(layout: DeckLayout) {
        val af = AtomicFile(file)
        val out = af.startWrite()
        try {
            out.write(LayoutCodec.encode(layout).encodeToByteArray())
            af.finishWrite(out)
        } catch (e: Exception) {
            af.failWrite(out)
        }
    }
}
