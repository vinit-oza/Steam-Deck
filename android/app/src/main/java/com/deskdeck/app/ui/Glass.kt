package com.deskdeck.app.ui

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp

/**
 * Glass look without per-tile blur: tinted translucent fills, a light rim and a soft highlight.
 * "High" quality (Android 12+ and not a low-RAM phone) adds one static blurred glow layer behind everything.
 */
enum class GlassQuality { Lite, High }

val LocalGlassQuality = staticCompositionLocalOf { GlassQuality.Lite }

fun glassQualityFor(context: Context): GlassQuality {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    return if (Build.VERSION.SDK_INT >= 31 && !am.isLowRamDevice) GlassQuality.High else GlassQuality.Lite
}

object Palette {
    val bgTop = Color(0xFF0A1022)
    val bgBottom = Color(0xFF0C2233)
    val text = Color(0xFFF5F8FF)
    val textDim = Color(0xFFB8C4D9)
    val ok = Color(0xFF34D399)
    val warn = Color(0xFFFBBF24)
    val bad = Color(0xFFF87171)
    val neutral = Color(0xFF94A3B8)
}

@Composable
fun DeskDeckTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFF7DD3FC), onPrimary = Color(0xFF04263A),
            secondary = Color(0xFF5EEAD4), surface = Color(0xFF111B2E), onSurface = Palette.text,
            surfaceVariant = Color(0xFF1B2740), onSurfaceVariant = Palette.textDim,
            background = Palette.bgTop, onBackground = Palette.text, error = Palette.bad,
        ),
        content = content,
    )
}

fun Modifier.glass(tint: Color, shape: Shape, quality: GlassQuality, strength: Float = 1f): Modifier {
    val top = tint.copy(alpha = 0.30f * strength).compositeOver(Color.White.copy(alpha = 0.10f))
    val bottom = tint.copy(alpha = 0.18f * strength).compositeOver(Color.White.copy(alpha = 0.04f))
    return this
        .clip(shape)
        .background(Brush.verticalGradient(listOf(top, bottom)))
        .then(
            if (quality == GlassQuality.High) {
                Modifier.drawWithCache {
                    val hl = Brush.radialGradient(
                        listOf(Color.White.copy(alpha = 0.16f), Color.Transparent),
                        center = Offset(size.width * 0.25f, 0f),
                        radius = size.maxDimension * 0.7f,
                    )
                    onDrawBehind { drawRect(hl) }
                }
            } else Modifier,
        )
        .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.40f), Color.White.copy(alpha = 0.06f))), shape)
}

@Composable
fun GlassBackground(quality: GlassQuality, motion: Boolean = false) {
    // Slow drifting colour glows. The animated value is read only while drawing.
    val drift = if (motion) {
        rememberInfiniteTransition(label = "bg").animateFloat(0f, 1f, infiniteRepeatable(tween(40_000, easing = LinearEasing), RepeatMode.Restart), label = "d")
    } else remember { mutableFloatStateOf(0f) }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Palette.bgTop, Palette.bgBottom)))) {
        Canvas(Modifier.fillMaxSize().then(if (quality == GlassQuality.High) Modifier.blur(48.dp) else Modifier)) {
            val a = drift.value * 2f * PI.toFloat()
            val glows = listOf(
                Triple(Offset(size.width * (0.15f + 0.12f * sin(a)), size.height * (0.15f + 0.08f * cos(a))), Color(0xFF2563EB), 0.55f),
                Triple(Offset(size.width * (0.9f - 0.12f * cos(a)), size.height * (0.45f + 0.10f * sin(a))), Color(0xFF0D9488), 0.5f),
                Triple(Offset(size.width * (0.35f + 0.15f * sin(a + 2f)), size.height * (0.95f - 0.06f * cos(a))), Color(0xFF7C3AED), 0.45f),
            )
            for ((c, col, r) in glows) {
                val radius = size.minDimension * r
                drawCircle(Brush.radialGradient(listOf(col.copy(alpha = 0.45f), Color.Transparent), center = c, radius = radius), radius, c)
            }
        }
    }
}
