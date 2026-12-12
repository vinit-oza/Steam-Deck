package com.deskdeck.app.ui

import android.text.format.DateFormat
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.deskdeck.app.R
import com.deskdeck.app.data.ClockStyle
import com.deskdeck.app.data.DisplaySettings
import com.deskdeck.app.model.ClockColor
import com.deskdeck.app.model.ClockFont
import com.deskdeck.app.model.ClockText
import com.deskdeck.app.model.DigitMotion
import kotlinx.coroutines.delay
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.min

// ---- Fonts and colours -------------------------------------------------------------------------------------------

private val condensedFamily = FontFamily(Font(R.font.clock_condensed))
private val roundedFamily = FontFamily(Font(R.font.clock_rounded))
private val monoFamily = FontFamily(Font(R.font.clock_mono, FontWeight.Normal), Font(R.font.clock_mono_bold, FontWeight.Bold))
private val serifFamily = FontFamily(Font(R.font.clock_serif))
private val techFamily = FontFamily(Font(R.font.clock_tech))

val ClockFont.family: FontFamily
    get() = when (this) {
        ClockFont.DEFAULT -> FontFamily.Default
        ClockFont.CONDENSED -> condensedFamily
        ClockFont.ROUNDED -> roundedFamily
        ClockFont.MONO -> monoFamily
        ClockFont.SERIF -> serifFamily
        ClockFont.TECH -> techFamily
    }

val ClockColor.color: Color
    get() = when (this) {
        ClockColor.WHITE -> Palette.text
        ClockColor.YELLOW -> Palette.yellow
        ClockColor.GREEN -> Palette.green
    }

/** The bundled fonts come in one weight (Mono in two), so they are never faked bold or thin. */
private fun ClockFont.weight(wanted: FontWeight): FontWeight = when (this) {
    ClockFont.DEFAULT -> wanted
    ClockFont.MONO -> if (wanted >= FontWeight.SemiBold) FontWeight.Bold else FontWeight.Normal
    else -> FontWeight.Normal
}

/** Digits: one line exactly 1em tall, centred, so sizes can be worked out before drawing. */
fun clockDigitStyle(font: ClockFont, weight: FontWeight, color: Color, size: TextUnit = 100.sp): TextStyle = TextStyle(
    color = color,
    fontSize = size,
    fontFamily = font.family,
    fontWeight = font.weight(weight),
    fontSynthesis = if (font == ClockFont.DEFAULT) FontSynthesis.All else FontSynthesis.None,
    fontFeatureSettings = "tnum",
    lineHeight = 1.em,
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    letterSpacing = if (font == ClockFont.DEFAULT && weight >= FontWeight.Bold) (-0.02).em else 0.em,
)

/** Small words (date, AM/PM) in the clock's font. The tall font is capitals only, so it gets wider spacing. */
fun clockLabelStyle(font: ClockFont, color: Color, size: TextUnit, weight: FontWeight = FontWeight.Medium, spacing: Float = 0f): TextStyle = TextStyle(
    color = color,
    fontSize = size,
    fontFamily = font.family,
    fontWeight = font.weight(weight),
    fontSynthesis = if (font == ClockFont.DEFAULT) FontSynthesis.All else FontSynthesis.None,
    letterSpacing = (spacing + if (font == ClockFont.CONDENSED) 0.1f else 0f).em,
)

/** What one face needs to draw itself. [mini] is the small live sample in the clock editor (time only). */
@Immutable
class FaceSpec(
    val font: ClockFont,
    val ink: Color,
    val accent: Color,
    val digits: DigitMotion,
    val animate: Boolean,
    val seconds: Boolean,
    val mini: Boolean,
    val tagged: Boolean,
) {
    companion object {
        fun of(s: DisplaySettings, mini: Boolean, tagged: Boolean) = FaceSpec(
            font = s.clockFont,
            ink = s.clockColor.color,
            accent = s.clockColor.accent.color,
            digits = if (s.motion && !mini) s.digitMotion else DigitMotion.NONE,
            animate = s.motion && !mini,
            seconds = s.showSeconds && !mini,
            mini = mini,
            tagged = tagged,
        )
    }
}

/** Draws the clock in the chosen style. Sizes itself to fill [modifier]'s space. */
@Composable
fun ClockFace(settings: DisplaySettings, clock: ClockState, modifier: Modifier = Modifier, mini: Boolean = false, tagged: Boolean = !mini) {
    val s = FaceSpec.of(settings, mini, tagged)
    when (settings.clockStyle) {
        ClockStyle.DIGITAL -> ClassicFace(clock, s, modifier)
        ClockStyle.BOLD -> BoldFace(clock, s, modifier)
        ClockStyle.FLIP -> FlipFace(clock, s, modifier)
        ClockStyle.LED -> LedFace(clock, s, modifier)
        ClockStyle.ANALOG -> AnalogFace(clock, s, modifier)
        ClockStyle.STACKED -> StackedFace(clock, s, modifier)
    }
}

// ---- Shared helpers ----------------------------------------------------------------------------------------------

@Composable
private fun locale(): Locale = LocalConfiguration.current.locales.get(0)

private fun Modifier.tagIf(on: Boolean, tag: String) = if (on) testTag(tag) else this

private val bestPatterns = java.util.concurrent.ConcurrentHashMap<String, String>()

/** Formatters are built once per pattern and language instead of on every tick. */
private val formatters = java.util.concurrent.ConcurrentHashMap<String, DateTimeFormatter>()
private fun formatter(pattern: String, locale: Locale): DateTimeFormatter =
    formatters.getOrPut(pattern + "|" + locale.toLanguageTag()) { DateTimeFormatter.ofPattern(pattern, locale) }
private fun fmt(c: ClockState, pattern: String, locale: Locale) = c.now.format(formatter(pattern, locale))
private fun amPm(c: ClockState, locale: Locale) = if (c.is24) null else fmt(c, "a", locale)
private fun dateText(c: ClockState, locale: Locale, font: ClockFont, skeleton: String = "EEEEdMMMM"): String {
    val pattern = bestPatterns.getOrPut(skeleton + "|" + locale.toLanguageTag()) { DateFormat.getBestDateTimePattern(locale, skeleton) }
    val d = fmt(c, pattern, locale)
    return if (font == ClockFont.CONDENSED) d.uppercase(locale) else d
}

/** Size of [text] at 100sp, in pixels. Faces scale everything from this, so the clock fills its space on any screen. */
private fun TextMeasurer.at100(text: String, style: TextStyle): IntSize =
    measure(text, style.copy(fontSize = 100.sp), softWrap = false, maxLines = 1).size

/** Wall-clock milliseconds for drawing: every frame when [smooth], otherwise every second. Read it only while drawing. */
@Composable
private fun rememberMillis(smooth: Boolean): LongState {
    val millis = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(smooth) {
        if (smooth) while (true) withFrameMillis { millis.longValue = System.currentTimeMillis() }
        else while (true) {
            millis.longValue = System.currentTimeMillis()
            delay(1000 - System.currentTimeMillis() % 1000)
        }
    }
    return millis
}

/**
 * Text whose characters change gently: Fade (the old digit dissolves while the new one settles in), Slide (a short
 * roll upwards) or None. Characters are matched from the right, so "9:59" to "10:00" only changes the digits that changed.
 */
@Composable
fun AnimatedClockText(text: String, style: TextStyle, motion: DigitMotion, modifier: Modifier = Modifier) {
    if (motion == DigitMotion.NONE) {
        Text(text, modifier, style = style, maxLines = 1, softWrap = false)
        return
    }
    Row(modifier) {
        text.forEachIndexed { i, ch -> key(text.length - i) { AnimatedChar(ch, style, motion) } }
    }
}

@Composable
private fun AnimatedChar(ch: Char, style: TextStyle, motion: DigitMotion) {
    var shown by remember { mutableStateOf(ch) }
    var old by remember { mutableStateOf<Char?>(null) }
    val p = remember { Animatable(1f) }
    LaunchedEffect(ch) {
        if (ch == shown) return@LaunchedEffect
        old = shown
        shown = ch
        p.snapTo(0f)
        p.animateTo(1f, tween(if (motion == DigitMotion.FADE) 800 else 520, easing = FastOutSlowInEasing))
        old = null
    }
    val slide = motion == DigitMotion.SLIDE
    // Travel as a share of the line height: a short roll for Slide, a barely-there drift for Fade.
    val travel = if (slide) 0.42f else 0.07f
    Box(Modifier.then(if (slide) Modifier.clipToBounds() else Modifier).animateContentSize(tween(300)), contentAlignment = Alignment.Center) {
        old?.let { o ->
            Text(o.toString(), style = style, maxLines = 1, softWrap = false, modifier = Modifier.graphicsLayer {
                val v = p.value
                alpha = (1f - v / 0.6f).coerceIn(0f, 1f)
                translationY = -size.height * travel * v
            })
        }
        Text(shown.toString(), style = style, maxLines = 1, softWrap = false, modifier = Modifier.graphicsLayer {
            val v = p.value
            alpha = if (old == null) 1f else ((v - 0.25f) / 0.75f).coerceIn(0f, 1f)
            translationY = size.height * travel * (1f - v)
        })
    }
}

// ---- Classic: light digits, seconds and AM/PM beside the minutes, date below ---------------------------------------

@Composable
private fun ClassicFace(c: ClockState, s: FaceSpec, modifier: Modifier) {
    val locale = locale()
    val time = fmt(c, if (c.is24) "HH:mm" else "h:mm", locale)
    val ap = if (s.mini) null else amPm(c, locale)
    val secs = if (s.seconds) fmt(c, "ss", locale) else null
    val main = clockDigitStyle(s.font, FontWeight.Light, s.ink)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val t = measurer.at100("00:00", main)
        val secW = if (secs != null) measurer.at100("00", main).width * SIDE_DIGITS else 0f
        val apW = if (ap != null) measurer.at100(ap, clockLabelStyle(s.font, s.ink, 100.sp)).width * SIDE_LABEL else 0f
        val side = maxOf(secW, apW).let { if (it > 0f) it + t.height * 0.06f else 0f }
        val w = t.width * s.font.digitWidth + side
        val h = t.height * (if (s.mini) 1f else 1.24f)
        val r = with(density) { min(maxWidth.toPx() * 0.96f / w, maxHeight.toPx() * 0.96f / h) }
        val size = (100f * r).sp
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AnimatedClockText(time, main.copy(fontSize = size), s.digits, Modifier.tagIf(s.tagged, "clock-time"))
                if (side > 0f) Column(Modifier.padding(start = with(density) { (size * 0.06f).toDp() })) {
                    if (ap != null) Text(ap, style = clockLabelStyle(s.font, Palette.textDim, size * SIDE_LABEL, FontWeight.SemiBold), maxLines = 1,
                        modifier = Modifier.tagIf(s.tagged, "clock-ampm"))
                    if (secs != null) AnimatedClockText(secs, clockDigitStyle(s.font, FontWeight.Light, s.ink.copy(alpha = 0.6f), size * SIDE_DIGITS), s.digits,
                        Modifier.tagIf(s.tagged, "clock-seconds"))
                }
            }
            if (!s.mini) Text(dateText(c, locale, s.font), style = clockLabelStyle(s.font, Palette.textDim, (100f * r * 0.13f).coerceIn(13f, 30f).sp), maxLines = 1)
        }
    }
}

private const val SIDE_DIGITS = 0.34f
private const val SIDE_LABEL = 0.22f

// ---- Bold: heavy two-colour digits, date in capitals above, a bar that fills over each minute --------------------

@Composable
private fun BoldFace(c: ClockState, s: FaceSpec, modifier: Modifier) {
    val locale = locale()
    val hours = fmt(c, if (c.is24) "HH" else "h", locale)
    val minutes = fmt(c, "mm", locale)
    val ap = if (s.mini) null else amPm(c, locale)
    val secs = if (s.seconds) fmt(c, "ss", locale) else null
    val heavy = clockDigitStyle(s.font, FontWeight.Black, s.ink)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val t = measurer.at100("00:00", heavy)
        val secW = if (secs != null) measurer.at100("00", heavy).width * SIDE_DIGITS else 0f
        val apW = if (ap != null) measurer.at100(ap, clockLabelStyle(s.font, s.ink, 100.sp)).width * SIDE_LABEL else 0f
        val side = maxOf(secW, apW).let { if (it > 0f) it + t.height * 0.05f else 0f }
        val w = t.width * s.font.digitWidth + side
        val h = t.height * (if (s.mini) 1f else 1.36f)
        val r = with(density) { min(maxWidth.toPx() * 0.96f / w, maxHeight.toPx() * 0.96f / h) }
        val size = (100f * r).sp
        val style = heavy.copy(fontSize = size)
        Column(horizontalAlignment = Alignment.Start) {
            if (!s.mini) Text(
                dateText(c, locale, s.font).uppercase(locale),
                style = clockLabelStyle(s.font, Palette.textDim, (100f * r * 0.105f).coerceIn(12f, 26f).sp, FontWeight.Bold, spacing = 0.16f),
                maxLines = 1, modifier = Modifier.padding(start = with(density) { (size * 0.04f).toDp() }),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.tagIf(s.tagged, "clock-time")) {
                    AnimatedClockText(hours, style, s.digits)
                    Text(":", style = style.copy(color = s.accent), maxLines = 1)
                    AnimatedClockText(minutes, style.copy(color = s.accent), s.digits)
                }
                if (side > 0f) Column(Modifier.padding(start = with(density) { (size * 0.05f).toDp() })) {
                    if (ap != null) Text(ap, style = clockLabelStyle(s.font, s.accent, size * SIDE_LABEL, FontWeight.Bold), maxLines = 1,
                        modifier = Modifier.tagIf(s.tagged, "clock-ampm"))
                    if (secs != null) AnimatedClockText(secs, clockDigitStyle(s.font, FontWeight.Black, s.ink.copy(alpha = 0.55f), size * SIDE_DIGITS), s.digits,
                        Modifier.tagIf(s.tagged, "clock-seconds"))
                }
            }
            if (!s.mini) {
                val barW = with(density) { (t.width * s.font.digitWidth * r).toDp() }
                MinuteBar(s.accent, Modifier.padding(top = with(density) { (size * 0.06f).toDp() }).width(barW).height(4.dp))
            }
        }
    }
}

/** Fills over each minute. One step a second is smooth enough for a bar this slow, and far cheaper than every frame. */
@Composable
private fun MinuteBar(color: Color, modifier: Modifier) {
    val millis = rememberMillis(smooth = false)
    Canvas(modifier) {
        val f = (millis.longValue % 60_000) / 60_000f
        val h = size.height
        drawLine(Color.White.copy(alpha = 0.12f), Offset(h / 2, h / 2), Offset(size.width - h / 2, h / 2), h, StrokeCap.Round)
        drawLine(color, Offset(h / 2, h / 2), Offset(h / 2 + (size.width - h) * f, h / 2), h, StrokeCap.Round)
    }
}

// ---- Flip: split-flap cards; the top flap falls and the new bottom half lands ------------------------------------

@Composable
private fun FlipFace(c: ClockState, s: FaceSpec, modifier: Modifier) {
    val locale = locale()
    val hours = fmt(c, if (c.is24) "HH" else "h", locale)
    val minutes = fmt(c, "mm", locale)
    val secs = if (s.seconds) fmt(c, "ss", locale) else null
    val ap = if (s.mini) null else amPm(c, locale)
    val digits = clockDigitStyle(s.font, FontWeight.Bold, s.ink)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val fontPx100 = with(density) { 100.sp.toPx() }
        val w00 = measurer.at100("00", digits).width * s.font.digitWidth
        val cardH = fontPx100 * s.font.capHeight / 0.56f // the digits fill 56% of the card's height
        val cardW = w00 + cardH * 0.24f
        val gap = cardH * 0.07f
        val secK = 0.5f
        val totalW = cardW * 2 + gap + if (secs != null) gap + cardW * secK else 0f
        val totalH = cardH * (if (s.mini) 1f else 1.25f)
        val r = with(density) { min(maxWidth.toPx() * 0.97f / totalW, maxHeight.toPx() * 0.97f / totalH) }
        val style = digits.copy(fontSize = (100f * r).sp)
        val wDp = with(density) { (cardW * r).toDp() }
        val hDp = with(density) { (cardH * r).toDp() }
        val gapDp = with(density) { (gap * r).toDp() }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.tagIf(s.tagged, "clock-time")) {
                FlipCard(hours, style, s.font.capHeight, wDp, hDp, s.animate) {
                    if (ap != null) Text(
                        ap, style = clockLabelStyle(s.font, s.ink.copy(alpha = 0.7f), with(density) { (hDp * 0.1f).toSp() }, FontWeight.Bold),
                        modifier = Modifier.align(Alignment.BottomStart).padding(start = hDp * 0.07f, bottom = hDp * 0.05f).tagIf(s.tagged, "clock-ampm"),
                    )
                }
                Spacer(Modifier.width(gapDp))
                FlipCard(minutes, style, s.font.capHeight, wDp, hDp, s.animate)
                if (secs != null) {
                    Spacer(Modifier.width(gapDp))
                    FlipCard(secs, style.copy(fontSize = style.fontSize * secK), s.font.capHeight, wDp * secK, hDp * secK, s.animate,
                        Modifier.tagIf(s.tagged, "clock-seconds"))
                }
            }
            if (!s.mini) Text(
                dateText(c, locale, s.font), style = clockLabelStyle(s.font, Palette.textDim, (100f * r * 0.12f).coerceIn(13f, 28f).sp),
                maxLines = 1, modifier = Modifier.padding(top = hDp * 0.07f),
            )
        }
    }
}

private val flipTop = Color(0xFF1F1F1F)
private val flipBottom = Color(0xFF181818)

@Composable
private fun FlipCard(
    value: String, style: TextStyle, cap: Float, w: Dp, h: Dp, animate: Boolean,
    modifier: Modifier = Modifier, overlay: @Composable BoxScope.() -> Unit = {},
) {
    val measurer = rememberTextMeasurer()
    var shown by remember { mutableStateOf(value) }
    var old by remember { mutableStateOf(value) }
    val p = remember { Animatable(1f) }
    LaunchedEffect(value) {
        if (value == shown) return@LaunchedEffect
        old = shown
        shown = value
        if (animate) {
            p.snapTo(0f)
            p.animateTo(1f, tween(760, easing = LinearEasing))
        } else p.snapTo(1f)
    }
    val newText = remember(shown, style) { measurer.measure(shown, style, softWrap = false, maxLines = 1) }
    val oldText = remember(old, style) { measurer.measure(old, style, softWrap = false, maxLines = 1) }
    val fontPx = with(LocalDensity.current) { style.fontSize.toPx() }
    Box(modifier.size(w, h)) {
        Column(Modifier.matchParentSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                // Behind the falling flap: the top of the new value.
                Canvas(Modifier.matchParentSize()) { flipHalf(top = true, newText, cap, fontPx, flipTop) }
                // The flap with the old value, falling towards the viewer and darkening as it turns.
                Canvas(Modifier.matchParentSize().graphicsLayer {
                    val v = p.value
                    alpha = if (v < 0.5f) 1f else 0f
                    transformOrigin = TransformOrigin(0.5f, 1f)
                    rotationX = -90f * easeIn(v * 2f)
                    cameraDistance = 9f * density
                }) { if (p.value < 0.5f) flipHalf(top = true, oldText, cap, fontPx, flipTop, shade = 0.45f * easeIn(p.value * 2f)) }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                // The old bottom stays until the new flap has landed over it.
                Canvas(Modifier.matchParentSize()) { flipHalf(top = false, if (p.value < 1f) oldText else newText, cap, fontPx, flipBottom) }
                Canvas(Modifier.matchParentSize().graphicsLayer {
                    val v = p.value
                    alpha = if (v >= 0.5f && v < 1f) 1f else 0f
                    transformOrigin = TransformOrigin(0.5f, 0f)
                    rotationX = 90f * (1f - easeOut((v - 0.5f) * 2f))
                    cameraDistance = 9f * density
                }) {
                    val v = p.value
                    if (v >= 0.5f && v < 1f) flipHalf(top = false, newText, cap, fontPx, flipBottom, shade = 0.35f * (1f - easeOut((v - 0.5f) * 2f)))
                }
            }
        }
        // The split between the two halves.
        Canvas(Modifier.matchParentSize()) {
            val y = size.height / 2
            drawLine(Color.Black.copy(alpha = 0.75f), Offset(0f, y), Offset(size.width, y), (size.height * 0.012f).coerceAtLeast(1.5f))
        }
        overlay()
    }
}

private fun easeIn(t: Float): Float { val x = t.coerceIn(0f, 1f); return x * x }
private fun easeOut(t: Float): Float { val x = 1f - t.coerceIn(0f, 1f); return 1f - x * x * x }

/** One half of a flip card, drawn in a box that is half the card's height. The digits' middle sits on the split. */
private fun DrawScope.flipHalf(top: Boolean, text: TextLayoutResult, cap: Float, fontPx: Float, fill: Color, shade: Float = 0f) {
    val corner = size.width * 0.07f
    clipRect {
        drawRoundRect(fill, Offset(0f, if (top) 0f else -corner), Size(size.width, size.height + corner), CornerRadius(corner))
        val inkCentre = if (top) size.height else 0f
        drawText(text, topLeft = Offset((size.width - text.size.width) / 2f, inkCentre - (text.firstBaseline - cap * fontPx / 2f)))
        if (shade > 0f) drawRect(Color.Black.copy(alpha = shade))
    }
}

// ---- LED: seven-segment digits with unlit segments faintly visible and a soft glow --------------------------------

@Composable
private fun LedFace(c: ClockState, s: FaceSpec, modifier: Modifier) {
    val locale = locale()
    val hh = ClockText.hours(c.now.hour, c.is24)
    val mm = c.now.minute.toString().padStart(2, '0')
    val ss = if (s.seconds) c.now.second.toString().padStart(2, '0') else null
    val ap = if (s.mini) null else amPm(c, locale)
    val colon by animateFloatAsState(if (!s.animate || c.now.second % 2 == 0) 1f else 0.2f, tween(260), label = "colon")
    val density = LocalDensity.current
    val ink = s.ink
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        // Widths in digit heights.
        val secK = 0.46f
        val units = LED_PAIR * 2 + LED_COLON + LED_SLANT + if (ss != null) LED_GAP + LED_PAIR * secK else 0f
        val apUnits = if (ap != null) 0.42f else 0f
        val heightUnits = if (s.mini) 1f else 1.3f
        val dh = with(density) { min(maxWidth.toPx() * 0.96f / (units + apUnits), maxHeight.toPx() * 0.96f / heightUnits) }
        val dhDp = with(density) { dh.toDp() }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.Top) {
                // The segment shapes are built once per size and reused; the digits are read while drawing, so a new
                // second or minute only redraws, without allocating anything.
                val digits = rememberUpdatedState(hh + mm + (ss ?: ""))
                val colonAlpha = rememberUpdatedState { colon }
                val hasSeconds = ss != null
                Spacer(Modifier.width(dhDp * units).height(dhDp).tagIf(s.tagged, "clock-time").drawWithCache {
                    val h = size.height
                    val big = SegmentShapes(h)
                    val small = SegmentShapes(h * secK)
                    onDrawBehind {
                        val d = digits.value
                        val a = colonAlpha.value()
                        drawContext.canvas.save()
                        drawContext.canvas.translate(LED_SLANT * h, 0f)
                        drawContext.canvas.skew(-LED_SLANT, 0f)
                        var x = 0f
                        sevenSegment(d[0], x, 0f, big, ink); x += h * (LED_W + LED_SPACE)
                        sevenSegment(d[1], x, 0f, big, ink); x += h * LED_W
                        val cx = x + h * LED_COLON / 2
                        val t = h * LED_T
                        for (k in 0..1) {
                            val cy = h * (if (k == 0) 0.32f else 0.68f)
                            drawCircle(ink.copy(alpha = 0.07f), t * 0.55f, Offset(cx, cy))
                            drawCircle(ink.copy(alpha = 0.22f * a), t * 0.95f, Offset(cx, cy))
                            drawCircle(ink.copy(alpha = a), t * 0.55f, Offset(cx, cy))
                        }
                        x += h * LED_COLON
                        sevenSegment(d[2], x, 0f, big, ink); x += h * (LED_W + LED_SPACE)
                        sevenSegment(d[3], x, 0f, big, ink); x += h * LED_W
                        if (hasSeconds && d.length >= 6) {
                            val sh = h * secK
                            x += h * LED_GAP
                            sevenSegment(d[4], x, h - sh, small, ink); x += sh * (LED_W + LED_SPACE)
                            sevenSegment(d[5], x, h - sh, small, ink)
                        }
                        drawContext.canvas.restore()
                    }
                })
                if (ap != null) Text(
                    ap, style = clockLabelStyle(s.font, ink.copy(alpha = 0.75f), with(density) { (dh * 0.16f).toSp() }, FontWeight.Bold),
                    maxLines = 1, modifier = Modifier.padding(start = dhDp * 0.06f).tagIf(s.tagged, "clock-ampm"),
                )
            }
            if (!s.mini) Text(
                dateText(c, locale, s.font), style = clockLabelStyle(s.font, Palette.textDim, with(density) { (dh * 0.15f).toSp() }.value.coerceIn(13f, 28f).sp),
                maxLines = 1, modifier = Modifier.padding(top = dhDp * 0.08f),
            )
        }
    }
}

private const val LED_W = 0.54f // digit width
private const val LED_T = 0.115f // segment thickness
private const val LED_SPACE = 0.16f // between the two digits of a pair
private const val LED_PAIR = LED_W * 2 + LED_SPACE
private const val LED_COLON = 0.34f
private const val LED_GAP = 0.26f
private const val LED_SLANT = 0.1f

/** The seven segment outlines of one digit of height [h], at the origin, plus the glow stroke. Built once per size. */
private class SegmentShapes(h: Float) {
    val paths: Array<Path>
    val glow = Stroke(h * LED_T * 0.9f, join = StrokeJoin.Round)

    init {
        val w = h * LED_W
        val t = h * LED_T
        val g = h * 0.014f
        val l = t / 2
        val r = w - t / 2
        val top = t / 2
        val mid = h / 2
        val bot = h - t / 2
        paths = arrayOf(
            hSeg(l + g, r - g, top, t), vSeg(r, top + g, mid - g, t), vSeg(r, mid + g, bot - g, t), hSeg(l + g, r - g, bot, t),
            vSeg(l, mid + g, bot - g, t), vSeg(l, top + g, mid - g, t), hSeg(l + g, r - g, mid, t),
        )
    }
}

private fun DrawScope.sevenSegment(ch: Char, x: Float, y: Float, shapes: SegmentShapes, on: Color) {
    val bits = ClockText.segments(ch)
    translate(x, y) {
        for (i in 0 until 7) {
            val path = shapes.paths[i]
            if ((bits shr i) and 1 == 1) {
                drawPath(path, on.copy(alpha = 0.2f), style = shapes.glow)
                drawPath(path, on)
            } else {
                drawPath(path, on.copy(alpha = 0.07f))
            }
        }
    }
}

private fun hSeg(x0: Float, x1: Float, yc: Float, t: Float) = Path().apply {
    moveTo(x0, yc); lineTo(x0 + t / 2, yc - t / 2); lineTo(x1 - t / 2, yc - t / 2)
    lineTo(x1, yc); lineTo(x1 - t / 2, yc + t / 2); lineTo(x0 + t / 2, yc + t / 2); close()
}

private fun vSeg(xc: Float, y0: Float, y1: Float, t: Float) = Path().apply {
    moveTo(xc, y0); lineTo(xc + t / 2, y0 + t / 2); lineTo(xc + t / 2, y1 - t / 2)
    lineTo(xc, y1); lineTo(xc - t / 2, y1 - t / 2); lineTo(xc - t / 2, y0 + t / 2); close()
}

// ---- Analog: open dial, numerals at 12/3/6/9 in the chosen font, optional sweeping second hand -------------------

@Composable
private fun AnalogFace(c: ClockState, s: FaceSpec, modifier: Modifier) {
    val locale = locale()
    val millis = if (s.seconds) rememberMillis(s.animate) else null
    // Read the zone offset when the clock ticks (and on zone changes), not on every frame.
    val zoneOffset = remember(c.now) { java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()).toLong() }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val dateH = if (s.mini) 0f else with(density) { 30.dp.toPx() }
        val dial = with(density) { min(maxWidth.toPx(), maxHeight.toPx() - dateH) * 0.96f }
        val rad = dial / 2f
        val numStyle = clockDigitStyle(s.font, FontWeight.Medium, s.ink, with(density) { (rad * 0.2f).toSp() })
        val numerals = remember(numStyle, s.mini) {
            if (s.mini) emptyList() else listOf("12", "3", "6", "9").map { measurer.measure(it, numStyle, softWrap = false, maxLines = 1) }
        }
        val ink = s.ink
        val accent = s.accent
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.size(with(density) { dial.toDp() }).tagIf(s.tagged, "clock-time")) {
                val r = size.minDimension / 2f
                val ctr = center
                drawCircle(Color.White.copy(alpha = 0.035f), r, ctr)
                drawCircle(Color.White.copy(alpha = 0.16f), r, ctr, style = Stroke(1.5.dp.toPx()))
                for (i in 0 until 60) {
                    val quarter = i % 15 == 0
                    if (quarter && numerals.isNotEmpty()) continue
                    rotate(i * 6f, ctr) {
                        if (i % 5 == 0) drawLine(ink.copy(alpha = 0.85f), Offset(ctr.x, ctr.y - r * 0.92f), Offset(ctr.x, ctr.y - r * 0.82f), r * 0.028f, StrokeCap.Round)
                        else drawCircle(Palette.textDim.copy(alpha = 0.45f), r * 0.009f + 0.5f, Offset(ctr.x, ctr.y - r * 0.9f))
                    }
                }
                numerals.forEachIndexed { i, t ->
                    val a = Math.toRadians(i * 90.0 - 90.0)
                    val p = Offset(ctr.x + (r * 0.78f * kotlin.math.cos(a)).toFloat(), ctr.y + (r * 0.78f * kotlin.math.sin(a)).toFloat())
                    drawText(t, topLeft = Offset(p.x - t.size.width / 2f, p.y - t.size.height / 2f))
                }
                // Plain arithmetic on milliseconds: nothing is allocated, even when the second hand redraws every frame.
                val ms = if (millis != null) Math.floorMod(millis.longValue + zoneOffset, 86_400_000L)
                else (c.now.hour * 3_600_000L + c.now.minute * 60_000L)
                val sec = (ms % 60_000) / 1000f
                val min = (ms / 60_000 % 60) + (if (millis != null) sec else 0f) / 60f
                val hr = (ms / 3_600_000 % 12) + min / 60f
                rotate(hr * 30f, ctr) { drawLine(ink, Offset(ctr.x, ctr.y + r * 0.08f), Offset(ctr.x, ctr.y - r * 0.5f), r * 0.06f, StrokeCap.Round) }
                rotate(min * 6f, ctr) { drawLine(ink, Offset(ctr.x, ctr.y + r * 0.1f), Offset(ctr.x, ctr.y - r * 0.78f), r * 0.038f, StrokeCap.Round) }
                if (millis != null) rotate((if (s.animate) sec else kotlin.math.floor(sec)) * 6f, ctr) {
                    drawLine(accent, Offset(ctr.x, ctr.y + r * 0.18f), Offset(ctr.x, ctr.y - r * 0.86f), r * 0.014f + 1f, StrokeCap.Round)
                }
                drawCircle(ink, r * 0.055f, ctr)
                drawCircle(accent, r * 0.028f, ctr)
            }
            if (!s.mini) Text(dateText(c, locale, s.font), style = clockLabelStyle(s.font, Palette.textDim, 15.sp), maxLines = 1, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

// ---- Stacked: hours over minutes, day and date beside them --------------------------------------------------------

@Composable
private fun StackedFace(c: ClockState, s: FaceSpec, modifier: Modifier) {
    val locale = locale()
    val hours = fmt(c, if (c.is24) "HH" else "hh", locale)
    val minutes = fmt(c, "mm", locale)
    val ap = if (s.mini) null else amPm(c, locale)
    val weekday = dateText(c, locale, s.font, "EEEE")
    val day = dateText(c, locale, s.font, "dMMM")
    val heavy = clockDigitStyle(s.font, FontWeight.Black, s.ink).copy(lineHeight = 0.9.em)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val d = measurer.at100("00", heavy)
        val label = clockLabelStyle(s.font, Palette.textDim, 100.sp)
        val sideW = if (s.mini) 0f else maxOf(measurer.at100(weekday, label).width, measurer.at100(day, label).width) * STACK_LABEL + d.height * 0.14f
        val w = d.width * s.font.digitWidth + sideW
        val h = d.height * 2f
        val r = with(density) { min(maxWidth.toPx() * 0.96f / w, maxHeight.toPx() * 0.96f / h) }
        val size = (100f * r).sp
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.tagIf(s.tagged, "clock-time")) {
                AnimatedClockText(hours, heavy.copy(fontSize = size), s.digits)
                AnimatedClockText(minutes, heavy.copy(fontSize = size, color = s.accent), s.digits)
            }
            if (!s.mini) Column(Modifier.padding(start = with(density) { (size * 0.14f).toDp() }), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (ap != null) Text(ap, style = clockLabelStyle(s.font, s.ink, size * STACK_LABEL * 1.1f, FontWeight.Bold), modifier = Modifier.tagIf(s.tagged, "clock-ampm"))
                Text(weekday, style = clockLabelStyle(s.font, Palette.text, size * STACK_LABEL, FontWeight.SemiBold), maxLines = 1)
                Text(day, style = clockLabelStyle(s.font, Palette.textDim, size * STACK_LABEL), maxLines = 1)
                if (s.seconds) AnimatedClockText(fmt(c, "ss", locale), clockDigitStyle(s.font, FontWeight.Black, s.accent.copy(alpha = 0.7f), size * STACK_LABEL * 1.4f), s.digits,
                    Modifier.tagIf(s.tagged, "clock-seconds"))
            }
        }
    }
}

private const val STACK_LABEL = 0.17f
