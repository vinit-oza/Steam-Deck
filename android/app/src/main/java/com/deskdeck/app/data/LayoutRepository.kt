package com.deskdeck.app.data

import androidx.core.util.AtomicFile
import com.deskdeck.app.model.DeckLayout
import com.deskdeck.app.model.Defaults
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Saves the tile layout to a local JSON file. Writes are atomic and happen off the main thread. */
class LayoutRepository(private val file: File) {
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "layout-writer").apply { isDaemon = true } }
    private val _layout = MutableStateFlow(load())
    val layout: StateFlow<DeckLayout> = _layout.asStateFlow()

    fun update(transform: (DeckLayout) -> DeckLayout) {
        val next = transform(_layout.value).normalized()
        _layout.value = next
        writer.execute { write(next) }
    }

    fun resetToDefaults() = update { Defaults.layout() }

    /** Blocks until pending writes reach disk. Used by tests. */
    fun awaitWrites() {
        writer.submit {}.get(5, TimeUnit.SECONDS)
    }

    private fun load(): DeckLayout {
        if (!file.exists()) return Defaults.layout().normalized()
        return try {
            json.decodeFromString(DeckLayout.serializer(), AtomicFile(file).readFully().decodeToString()).normalized()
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
            out.write(json.encodeToString(DeckLayout.serializer(), layout).encodeToByteArray())
            af.finishWrite(out)
        } catch (e: Exception) {
            af.failWrite(out)
        }
    }

    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            classDiscriminator = "type"
            prettyPrint = true
        }
    }
}
