package com.deskdeck.app.data

import android.content.Context
import com.deskdeck.app.model.ClockColor
import com.deskdeck.app.model.ClockFont
import com.deskdeck.app.model.ClockText
import com.deskdeck.app.model.DigitMotion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

typealias ClockStyle = com.deskdeck.app.model.ClockStyle

data class DisplaySettings(
    val clockStyle: ClockStyle = ClockStyle.DIGITAL,
    /** Typeface for the digits (LED draws its own segments). */
    val clockFont: ClockFont = ClockFont.DEFAULT,
    val clockColor: ClockColor = ClockColor.WHITE,
    /** Seconds next to the minutes (a second card on Flip, a second hand on Analog). */
    val showSeconds: Boolean = false,
    /** How digits change. Fade is the calm default; ignored when [motion] is off. */
    val digitMotion: DigitMotion = DigitMotion.FADE,
    /** Time-of-day sky behind the clock: sun by day, sunset, moon and stars at night. */
    val showSky: Boolean = true,
    /** Ambient motion (drifting glow, sky, digit changes, wiggle). Off = still screen for the oldest phones. */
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
        clockStyle = ClockText.parse(prefs.getString("clockStyle", null), ClockStyle.DIGITAL),
        clockFont = ClockText.parse(prefs.getString("clockFont", null), ClockFont.DEFAULT),
        clockColor = ClockText.parse(prefs.getString("clockColor", null), ClockColor.WHITE),
        showSeconds = prefs.getBoolean("showSeconds", false),
        digitMotion = ClockText.parse(prefs.getString("digitMotion", null), DigitMotion.FADE),
        showSky = prefs.getBoolean("showSky", true),
        motion = prefs.getBoolean("motion", true),
        clipboardSync = prefs.getBoolean("clipboardSync", false),
        portrait = prefs.getBoolean("portrait", false),
    )

    fun update(transform: (DisplaySettings) -> DisplaySettings) {
        val n = transform(_settings.value)
        _settings.value = n
        prefs.edit()
            .putString("clockStyle", n.clockStyle.name)
            .putString("clockFont", n.clockFont.name)
            .putString("clockColor", n.clockColor.name)
            .putBoolean("showSeconds", n.showSeconds)
            .putString("digitMotion", n.digitMotion.name)
            .putBoolean("showSky", n.showSky)
            .putBoolean("motion", n.motion)
            .putBoolean("clipboardSync", n.clipboardSync)
            .putBoolean("portrait", n.portrait)
            .apply()
    }
}
