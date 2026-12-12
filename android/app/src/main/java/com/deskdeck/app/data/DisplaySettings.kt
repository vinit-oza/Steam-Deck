package com.deskdeck.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ClockStyle(val label: String) { DIGITAL("Digital"), ANALOG("Analog"), STACKED("Stacked") }

data class DisplaySettings(
    val clockStyle: ClockStyle = ClockStyle.DIGITAL,
    /** Time-of-day sky above the clock: sun by day, sunset, moon and stars at night. */
    val showSky: Boolean = true,
    /** Ambient motion (drifting glow, sky, wiggle). Off = still screen for the oldest phones. */
    val motion: Boolean = true,
    /** Share copied text with the PC (off until the user turns it on). */
    val clipboardSync: Boolean = false,
    /** Upright (portrait) instead of sideways (landscape, the default for a desk stand). */
    val portrait: Boolean = false,
)

class DisplaySettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("display", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<DisplaySettings> = _settings.asStateFlow()

    private fun load() = DisplaySettings(
        clockStyle = runCatching { ClockStyle.valueOf(prefs.getString("clockStyle", null) ?: "DIGITAL") }.getOrDefault(ClockStyle.DIGITAL),
        showSky = prefs.getBoolean("showSky", true),
        motion = prefs.getBoolean("motion", true),
        clipboardSync = prefs.getBoolean("clipboardSync", false),
        portrait = prefs.getBoolean("portrait", false),
    )

    fun update(transform: (DisplaySettings) -> DisplaySettings) {
        val n = transform(_settings.value)
        _settings.value = n
        prefs.edit().putString("clockStyle", n.clockStyle.name).putBoolean("showSky", n.showSky).putBoolean("motion", n.motion).putBoolean("clipboardSync", n.clipboardSync).putBoolean("portrait", n.portrait).apply()
    }
}
