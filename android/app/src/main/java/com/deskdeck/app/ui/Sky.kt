package com.deskdeck.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDateTime
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

enum class SkyPhase(val greeting: String) { NIGHT("Good night"), DAWN("Good morning"), DAY("Good day"), DUSK("Good evening") }

fun skyPhaseFor(hour: Int): SkyPhase = when (hour) {
    in 5..6 -> SkyPhase.DAWN
    in 7..16 -> SkyPhase.DAY
    in 17..19 -> SkyPhase.DUSK
    else -> SkyPhase.NIGHT
}

/**
 * An animated sky that follows the local time, drawn straight onto the page behind the clock (no card, no
 * background of its own): a glowing sun that moves across the top with turning rays and drifting clouds, a low
 * orange sun at dawn and dusk, and a moon with twinkling stars at night. Sun, moon and clouds stay in the top
 * [band] of the area so the clock below stays readable; stars spread further and fade towards the bottom.
 * Animated values are read only while drawing, so nothing recomposes per frame.
 */
@Composable
fun SkyScene(now: LocalDateTime, motion: Boolean, modifier: Modifier = Modifier, band: Float = 0.42f) {
    val phase = skyPhaseFor(now.hour)
    val anim: State<Float> = if (motion) {
        rememberInfiniteTransition(label = "sky").animateFloat(0f, 1f, infiniteRepeatable(tween(24_000, easing = LinearEasing), RepeatMode.Restart), label = "t")
    } else remember { mutableFloatStateOf(0.15f) }
    val quality = LocalGlassQuality.current
    val stars = remember { val r = Random(7); List(if (quality == GlassQuality.High) 30 else 16) { Triple(r.nextFloat(), r.nextFloat() * 0.9f, r.nextFloat()) } }
    // Where the sun sits along its arc: 0 at 6:00, 1 at 18:00.
    val dayFrac = ((now.hour + now.minute / 60f) - 6f) / 12f

    Box(modifier.testTag("sky-${phase.name.lowercase()}")) {
        if (phase == SkyPhase.NIGHT) Canvas(Modifier.fillMaxSize()) {
            val t = anim.value
            stars.forEachIndexed { i, (sx, sy, seed) ->
                val twinkle = 0.25f + 0.75f * abs(sin((t * 6f + seed * 6.28f + i) * PI.toFloat()))
                val fade = 1f - 0.75f * sy // dimmer behind the clock
                drawCircle(Color.White.copy(alpha = twinkle * fade * 0.85f), (1.1f + seed * 1.5f).dp.toPx(), Offset(sx * size.width, sy * size.height))
            }
        }
        // Gradients and the moon's outline are built once per size and position (the sun moves once a minute);
        // each frame only moves and scales them, so the always-on sky allocates nothing per frame.
        Spacer(Modifier.fillMaxWidth().fillMaxHeight(band).drawWithCache {
            val md = size.minDimension
            when (phase) {
                SkyPhase.DAY -> {
                    val sun = SunPaint(sunCenter(size, dayFrac), md * 0.17f, Color(0xFFFDE68A), Palette.yellow)
                    onDrawBehind {
                        val t = anim.value
                        drawSun(sun, t)
                        drawCloud(Offset(((t * 1.0f + 0.1f) % 1.3f - 0.15f) * size.width, size.height * 0.62f), md * 0.15f, 0.75f)
                        drawCloud(Offset(((t * 0.6f + 0.65f) % 1.3f - 0.15f) * size.width, size.height * 0.34f), md * 0.11f, 0.5f)
                    }
                }
                SkyPhase.DAWN, SkyPhase.DUSK -> {
                    val x = if (phase == SkyPhase.DAWN) 0.2f else 0.8f
                    val sun = SunPaint(Offset(size.width * x, size.height * 0.8f), md * 0.2f, Color(0xFFFDE68A), Color(0xFFEAB308))
                    onDrawBehind { drawSun(sun, anim.value) }
                }
                SkyPhase.NIGHT -> {
                    val moon = MoonPaint(Offset(size.width * 0.82f, size.height * 0.45f), md * 0.18f)
                    onDrawBehind { drawMoon(moon, anim.value) }
                }
            }
        })
        Text(
            phase.greeting, color = Palette.textDim, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.align(Alignment.TopStart).padding(horizontal = 6.dp, vertical = 4.dp),
        )
    }
}

private fun sunCenter(size: Size, dayFrac: Float): Offset {
    val f = dayFrac.coerceIn(0.05f, 0.95f)
    val arc = sin(f * PI).toFloat()
    return Offset(size.width * (0.1f + 0.8f * f), size.height * (0.85f - 0.55f * arc))
}

private class SunPaint(val c: Offset, val r: Float, val core: Color, edge: Color) {
    val glow = Brush.radialGradient(listOf(core.copy(alpha = 0.55f), Color.Transparent), c, r * 3.2f)
    val body = Brush.radialGradient(listOf(core, edge), c, r)
}

private fun DrawScope.drawSun(sun: SunPaint, t: Float) {
    val c = sun.c
    val r = sun.r
    val pulse = 1f + 0.08f * sin(t * 2f * PI.toFloat() * 4f)
    scale(pulse, c) { drawCircle(sun.glow, r * 3.2f, c) }
    rotate(t * 360f, c) {
        for (i in 0 until 12) {
            rotate(i * 30f, c) {
                drawLine(sun.core.copy(alpha = 0.8f), Offset(c.x, c.y - r * 1.35f), Offset(c.x, c.y - r * (1.7f + 0.15f * (i % 2))), r * 0.14f, StrokeCap.Round)
            }
        }
    }
    drawCircle(sun.body, r, c)
}

private fun DrawScope.drawCloud(c: Offset, r: Float, alpha: Float) {
    val col = Color.White.copy(alpha = alpha * 0.22f)
    drawCircle(col, r, c)
    drawCircle(col, r * 0.8f, Offset(c.x - r * 1.0f, c.y + r * 0.25f))
    drawCircle(col, r * 0.85f, Offset(c.x + r * 1.0f, c.y + r * 0.2f))
    drawRoundRect(col, Offset(c.x - r * 1.7f, c.y + r * 0.1f), Size(r * 3.4f, r * 0.9f), androidx.compose.ui.geometry.CornerRadius(r * 0.45f))
}

private class MoonPaint(val c: Offset, val r: Float) {
    val glow = Brush.radialGradient(listOf(Color(0x33F5F5F4), Color.Transparent), c, r * 2.4f)
    val crescent = Path().apply {
        val full = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, r)) }
        val bite = Path().apply { addOval(androidx.compose.ui.geometry.Rect(Offset(c.x - r * 0.45f, c.y - r * 0.25f), r * 0.9f)) }
        op(full, bite, PathOperation.Difference)
    }
    val body = Brush.linearGradient(listOf(Color(0xFFFAFAF9), Color(0xFFD6D3D1)), Offset(c.x - r, c.y - r), Offset(c.x + r, c.y + r))
}

private fun DrawScope.drawMoon(moon: MoonPaint, t: Float) {
    val glow = 2.4f + 0.3f * sin(t * 2f * PI.toFloat() * 3f)
    scale(glow / 2.4f, moon.c) { drawCircle(moon.glow, moon.r * 2.4f, moon.c) }
    drawPath(moon.crescent, moon.body)
}
