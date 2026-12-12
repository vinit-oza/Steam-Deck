package com.deskdeck.app.model

import com.deskdeck.app.net.PcLive

/** What a tile shows under its name: the PC's live state for that control, or how its last tap went. */
data class TileState(
    val text: String,
    /** true: on (green), false: off or muted (red), null: plain. */
    val on: Boolean? = null,
    /** A tile icon name (see TileIcons) that replaces the tile's own icon while this state lasts. */
    val icon: String? = null,
)

object TileStates {
    /**
     * [live] is what the PC reports now (null when not connected). [lastTap] is the result of a tap on this tile in
     * the last few seconds: true sent, false failed, null none. States that come from the PC (mic, playing, track,
     * volume) are what Windows reports, so they confirm the tap; for keys and apps the tile can only say "Sent".
     */
    fun of(action: TileAction?, live: PcLive?, pcAvailable: Boolean, lastTap: Boolean?): TileState? {
        if (action == null) return null
        if (action.runsOnPc && !pcAvailable) return null
        val fromPc: TileState? = when (action) {
            is PcMicToggle -> when (live?.micMuted) {
                true -> TileState("Mic muted", on = false, icon = "mic_off")
                false -> TileState("Mic on", on = true, icon = "mic")
                null -> null
            }
            is PcMedia -> media(action.key, live)
            else -> null
        }
        if (fromPc != null) return fromPc
        return when (lastTap) {
            true -> TileState(if (action.runsOnPc) "Sent" else "Opened", on = true)
            false -> TileState("Didn't work", on = false)
            null -> null
        }
    }

    private fun media(key: MediaKey, live: PcLive?): TileState? {
        if (live == null) return null
        val m = live.media
        return when (key) {
            MediaKey.PLAY_PAUSE -> when {
                m == null -> TileState("Nothing playing")
                m.playing -> TileState("Playing", on = true, icon = "pause")
                else -> TileState("Paused", on = false, icon = "play_pause")
            }
            MediaKey.NEXT, MediaKey.PREVIOUS, MediaKey.STOP ->
                m?.let { TileState(it.title.ifBlank { it.app }.ifBlank { "Playing" }, on = if (key == MediaKey.STOP) it.playing else null) }
            MediaKey.MUTE -> if (live.muted) TileState("Sound muted", on = false, icon = "volume_off") else TileState("Sound on", on = true, icon = "volume_up")
            MediaKey.VOLUME_UP, MediaKey.VOLUME_DOWN -> live.volume?.let { TileState("Volume ${(it * 100).toInt()}%", on = if (live.muted) false else null) }
        }
    }
}
