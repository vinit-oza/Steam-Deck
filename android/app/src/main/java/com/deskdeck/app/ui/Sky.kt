package com.deskdeck.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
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
 * A small animated sky that follows the local time: a glowing sun that moves across the day with
 * turning rays and drifting clouds, a low orange sun at dawn and dusk, and a moon with twinkling
 * stars at night. Animated values are read only while drawing, so nothing recomposes per frame.
 */
@Composable
fun SkyScene(now: LocalDateTime, motion: Boolean, modifier: Modifier = Modifier) {
    val phase = skyPhaseFor(now.hour)
    val anim: State<Float> = if (motion) {
        rememberInfiniteTransition(label = "sky").animateFloat(0f, 1f, infiniteRepeatable(tween(24_000, easing = LinearEasing), RepeatMode.Restart), label = "t")
    } else remember { mutableFloatStateOf(0.15f) }
    val quality = LocalGlassQuality.current
    val stars = remember { val r = Random(7); List(if (quality == GlassQuality.High) 26 else 14) { Triple(r.nextFloat(), r.nextFloat() * 0.8f, r.nextFloat()) } }
    // Where the sun sits along its arc: 0 at 6:00, 1 at 18:00.
    val dayFrac = ((now.hour + now.minute / 60f) - 6f) / 12f
    val shape = RoundedCornerShape(22.dp)

    Box(modifier.clip(shape).glass(Color.White, shape, quality, 0.15f).testTag("sky-${phase.name.lowercase()}")) {
        Canvas(Modifier.fillMaxSize()) {
            val t = anim.value
            drawRect(Brush.verticalGradient(skyColors(phase)))
            when (phase) {
                SkyPhase.DAY -> {
                    val c = sunCenter(dayFrac)
                    drawSun(c, size.minDimension * 0.2f, t, Color(0xFFFDE68A), Palette.yellow)
                    drawCloud(Offset(((t * 1.0f + 0.1f) % 1.3f - 0.15f) * size.width, size.height * 0.62f), size.minDimension * 0.17f, 0.75f)
                    drawCloud(Offset(((t * 0.6f + 0.65f) % 1.3f - 0.15f) * size.width, size.height * 0.36f), size.minDimension * 0.12f, 0.5f)
                }
                SkyPhase.DAWN, SkyPhase.DUSK -> {
                    val x = if (phase == SkyPhase.DAWN) 0.22f else 0.78f
                    val c = Offset(size.width * x, size.height * 0.88f)
                    drawSun(c, size.minDimension * 0.26f, t, Color(0xFFFDE68A), Color(0xFFEAB308))
                    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Palette.yellow.copy(alpha = 0.10f)), startY = size.height * 0.6f))
                }
                SkyPhase.NIGHT -> {
                    stars.forEachIndexed { i, (sx, sy, seed) ->
                        val twinkle = 0.25f + 0.75f * abs(sin((t * 6f + seed * 6.28f + i) * PI.toFloat()))
                        drawCircle(Color.White.copy(alpha = twinkle), (1.2f + seed * 1.6f).dp.toPx(), Offset(sx * size.width, sy * size.height))
                    }
                    drawMoon(Offset(size.width * 0.8f, size.height * 0.42f), size.minDimension * 0.2f, t)
                }
            }
        }
        Text(
            phase.greeting, color = Color.White.copy(alpha = 0.92f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.align(Alignment.TopStart).padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

private fun skyColors(p: SkyPhase) = when (p) {
    // Black glass skies; only the sun brings a touch of yellow.
    SkyPhase.DAY -> listOf(Color(0xCC1A1A1A), Color(0x99141414), Color(0x660F0F0F))
    SkyPhase.DAWN -> listOf(Color(0xCC121212), Color(0xAA141414), Color(0x99211C0A))
    SkyPhase.DUSK -> listOf(Color(0xCC121212), Color(0xAA141414), Color(0x99211C0A))
    SkyPhase.NIGHT -> listOf(Color(0xDD050505), Color(0xBB0A0A0A), Color(0x99101010))
}

private fun DrawScope.sunCenter(dayFrac: Float): Offset {
    val f = dayFrac.coerceIn(0.05f, 0.95f)
    val arc = sin(f * PI).toFloat()
    return Offset(size.width * (0.1f + 0.8f * f), size.height * (0.85f - 0.55f * arc))
}

private fun DrawScope.drawSun(c: Offset, r: Float, t: Float, core: Color, edge: Color) {
    val pulse = 1f + 0.08f * sin(t * 2f * PI.toFloat() * 4f)
    drawCircle(Brush.radialGradient(listOf(core.copy(alpha = 0.55f), Color.Transparent), c, r * 3.2f * pulse), r * 3.2f * pulse, c)
    rotate(t * 360f, c) {
        for (i in 0 until 12) {
            rotate(i * 30f, c) {
                drawLine(core.copy(alpha = 0.8f), Offset(c.x, c.y - r * 1.35f), Offset(c.x, c.y - r * (1.7f + 0.15f * (i % 2))), r * 0.14f, StrokeCap.Round)
            }
        }
    }
    drawCircle(Brush.radialGradient(listOf(core, edge), c, r), r, c)
}

private fun DrawScope.drawCloud(c: Offset, r: Float, alpha: Float) {
    val col = Color.White.copy(alpha = alpha * 0.22f)
    drawCircle(col, r, c)
    drawCircle(col, r * 0.8f, Offset(c.x - r * 1.0f, c.y + r * 0.25f))
    drawCircle(col, r * 0.85f, Offset(c.x + r * 1.0f, c.y + r * 0.2f))
    drawRoundRect(col, Offset(c.x - r * 1.7f, c.y + r * 0.1f), Size(r * 3.4f, r * 0.9f), androidx.compose.ui.geometry.CornerRadius(r * 0.45f))
}

private fun DrawScope.drawMoon(c: Offset, r: Float, t: Float) {
    val glow = 2.4f + 0.3f * sin(t * 2f * PI.toFloat() * 3f)
    drawCircle(Brush.radialGradient(listOf(Color(0x33F5F5F4), Color.Transparent), c, r * glow), r * glow, c)
    val full = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, r)) }
    val bite = Path().apply { addOval(androidx.compose.ui.geometry.Rect(Offset(c.x - r * 0.45f, c.y - r * 0.25f), r * 0.9f)) }
    val crescent = Path().apply { op(full, bite, PathOperation.Difference) }
    drawPath(crescent, Brush.linearGradient(listOf(Color(0xFFFAFAF9), Color(0xFFD6D3D1)), Offset(c.x - r, c.y - r), Offset(c.x + r, c.y + r)))
}
