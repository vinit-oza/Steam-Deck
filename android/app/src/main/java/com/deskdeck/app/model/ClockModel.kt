package com.deskdeck.app.model

/** How the home-screen clock is drawn. Names are saved on the phone, so keep them stable (DIGITAL is "Classic"). */
enum class ClockStyle(val label: String) {
    DIGITAL("Classic"), BOLD("Bold"), FLIP("Flip"), LED("LED"), ANALOG("Analog"), STACKED("Stacked"),
}

/**
 * Typeface for the clock digits. All but DEFAULT are bundled open-source fonts (SIL Open Font License), so the clock
 * looks the same on every phone. [capHeight] (digit height as a share of the font size) and [digitWidth] (widest digit
 * over the width of "0") come from the font files and are used to size and centre the digits.
 */
enum class ClockFont(val label: String, val fontName: String, val capHeight: Float, val digitWidth: Float = 1f) {
    DEFAULT("Clean", "Phone font", 0.711f),
    CONDENSED("Tall", "Bebas Neue", 0.700f),
    ROUNDED("Rounded", "Varela Round", 0.698f),
    MONO("Mono", "Space Mono", 0.700f),
    SERIF("Serif", "DM Serif Display", 0.660f, 538f / 502f),
    TECH("Tech", "Audiowide", 0.700f),
}

/** Main colour of the clock. The second colour (minutes on Bold and Stacked, the second hand) is [accent]. */
enum class ClockColor(val label: String) {
    WHITE("White"), YELLOW("Yellow"), GREEN("Green");

    val accent: ClockColor get() = if (this == WHITE) YELLOW else WHITE
}

/** What a digit does when it changes. */
enum class DigitMotion(val label: String) { FADE("Fade"), SLIDE("Slide"), NONE("None") }

object ClockText {
    /** Reads a saved enum name, falling back for names from older or newer versions. */
    inline fun <reified E : Enum<E>> parse(name: String?, default: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: default

    /** Hours as two characters: "09"/"21" in 24-hour mode, " 9"/"12" in 12-hour mode (blank leading digit, like a real LED clock). */
    fun hours(hour24: Int, is24: Boolean): String {
        if (is24) return hour24.toString().padStart(2, '0')
        val h = (hour24 + 11) % 12 + 1
        return h.toString().padStart(2, ' ')
    }

    /**
     * Seven-segment patterns, bit 0..6 = segments a (top), b (top right), c (bottom right), d (bottom),
     * e (bottom left), f (top left), g (middle). A space lights nothing.
     */
    fun segments(ch: Char): Int = when (ch) {
        '0' -> 0b0111111
        '1' -> 0b0000110
        '2' -> 0b1011011
        '3' -> 0b1001111
        '4' -> 0b1100110
        '5' -> 0b1101101
        '6' -> 0b1111101
        '7' -> 0b0000111
        '8' -> 0b1111111
        '9' -> 0b1101111
        '-' -> 0b1000000
        else -> 0
    }
}
