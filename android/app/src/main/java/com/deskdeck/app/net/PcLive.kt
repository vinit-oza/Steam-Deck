package com.deskdeck.app.net

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/** What's playing on the PC, as Windows reports it. Position is as of [receivedAtMs]. */
data class NowPlaying(
    val title: String,
    val artist: String,
    val app: String,
    val playing: Boolean,
    val positionSec: Double,
    val durationSec: Double,
    val canNext: Boolean,
    val canPrevious: Boolean,
    val canSeek: Boolean,
    val artId: String?,
    val receivedAtMs: Long,
) {
    /** Position now, moving forward while playing. */
    fun positionAt(nowMs: Long): Double {
        val p = if (playing) positionSec + (nowMs - receivedAtMs) / 1000.0 else positionSec
        return if (durationSec > 0) p.coerceIn(0.0, durationSec) else 0.0
    }
}

/** Live PC status pushed by the companion. Any part can be null when the PC can't report it. */
data class PcLive(
    val media: NowPlaying?,
    val volume: Float?,
    val muted: Boolean,
    val brightness: Int?,
    /** The PC's default microphone: true muted, false on, null unknown (no mic, or an older PC app). */
    val micMuted: Boolean? = null,
) {
    companion object {
        fun parse(o: JsonObject, nowMs: Long): PcLive {
            fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
            fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
            fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false
            val m = o["media"] as? JsonObject
            val v = o["volume"] as? JsonObject
            val b = o["brightness"] as? JsonObject
            val mic = o["mic"] as? JsonObject
            return PcLive(
                media = m?.let {
                    NowPlaying(
                        title = it.str("title").orEmpty(), artist = it.str("artist").orEmpty(), app = it.str("app").orEmpty(),
                        playing = it.bool("playing"), positionSec = it.num("position") ?: 0.0, durationSec = it.num("duration") ?: 0.0,
                        canNext = it.bool("canNext"), canPrevious = it.bool("canPrevious"), canSeek = it.bool("canSeek"),
                        artId = it.str("artId"), receivedAtMs = nowMs,
                    )
                },
                volume = v?.num("level")?.toFloat()?.coerceIn(0f, 1f),
                muted = v?.bool("muted") ?: false,
                brightness = b?.num("level")?.toInt()?.coerceIn(0, 100),
                micMuted = (mic?.get("muted") as? JsonPrimitive)?.booleanOrNull,
            )
        }
    }
}
