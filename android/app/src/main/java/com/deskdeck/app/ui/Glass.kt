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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.graphics.drawscope.translate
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

/** Black first. Yellow and green are small accents only (icons, active states, status). */
object Palette {
    val bgTop = Color(0xFF070707)
    val bgBottom = Color(0xFF000000)
    val text = Color(0xFFF5F5F4)
    val textDim = Color(0xFFA3A3A3)
    val yellow = Color(0xFFFACC15)
    val green = Color(0xFF22C55E)
    val onAccent = Color(0xFF0A0A0A)
    val ok = green
    val warn = yellow
    val bad = yellow
    val neutral = Color(0xFF8A8A8A)
    /** Neutral glass tint. */
    val glass = Color(0xFFFFFFFF)
}

@Composable
fun DeskDeckTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.yellow, onPrimary = Palette.onAccent,
            primaryContainer = Color(0xFF1F1A05), onPrimaryContainer = Palette.yellow,
            secondary = Palette.green, onSecondary = Palette.onAccent,
            tertiary = Palette.green, onTertiary = Palette.onAccent,
            surface = Color(0xFF111111), onSurface = Palette.text,
            surfaceContainer = Color(0xFF141414), surfaceContainerHigh = Color(0xFF1A1A1A), surfaceContainerHighest = Color(0xFF222222),
            surfaceVariant = Color(0xFF1C1C1C), onSurfaceVariant = Palette.textDim,
            outline = Color(0xFF3A3A3A), outlineVariant = Color(0xFF262626),
            background = Palette.bgBottom, onBackground = Palette.text, error = Palette.yellow, onError = Palette.onAccent,
        ),
        content = content,
    )
}

/** Black frosted glass. A coloured tint only shows faintly, so accents stay small. */
fun Modifier.glass(tint: Color, shape: Shape, quality: GlassQuality, strength: Float = 1f): Modifier {
    val base = Color(0xFF0E0E0E).copy(alpha = 0.72f)
    val top = tint.copy(alpha = 0.07f * strength).compositeOver(Color.White.copy(alpha = 0.045f)).compositeOver(base)
    val bottom = tint.copy(alpha = 0.03f * strength).compositeOver(Color.White.copy(alpha = 0.015f)).compositeOver(base)
    return this
        .clip(shape)
        .background(Brush.verticalGradient(listOf(top, bottom)))
        .then(
            if (quality == GlassQuality.High) {
                Modifier.drawWithCache {
                    val hl = Brush.radialGradient(
                        listOf(Color.White.copy(alpha = 0.07f), Color.Transparent),
                        center = Offset(size.width * 0.25f, 0f),
                        radius = size.maxDimension * 0.7f,
                    )
                    onDrawBehind { drawRect(hl) }
                }
            } else Modifier,
        )
        .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.04f))), shape)
}

@Composable
fun GlassBackground(quality: GlassQuality, motion: Boolean = false) {
    // Slow drifting colour glows. The animated value is read only while drawing.
    val drift = if (motion) {
        rememberInfiniteTransition(label = "bg").animateFloat(0f, 1f, infiniteRepeatable(tween(40_000, easing = LinearEasing), RepeatMode.Restart), label = "d")
    } else remember { mutableFloatStateOf(0f) }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Palette.bgTop, Palette.bgBottom)))) {
        // The two glow gradients are built once per screen size; each frame only moves them (no new objects per frame).
        Spacer(Modifier.fillMaxSize().then(if (quality == GlassQuality.High) Modifier.blur(48.dp) else Modifier).drawWithCache {
            val ry = size.minDimension * 0.5f
            val rg = size.minDimension * 0.45f
            val yellow = Brush.radialGradient(listOf(Palette.yellow.copy(alpha = 0.07f), Color.Transparent), center = Offset.Zero, radius = ry)
            val green = Brush.radialGradient(listOf(Palette.green.copy(alpha = 0.07f), Color.Transparent), center = Offset.Zero, radius = rg)
            onDrawBehind {
                val a = drift.value * 2f * PI.toFloat()
                translate(size.width * (0.15f + 0.12f * sin(a)), size.height * (0.15f + 0.08f * cos(a))) { drawCircle(yellow, ry, Offset.Zero) }
                translate(size.width * (0.9f - 0.12f * cos(a)), size.height * (0.45f + 0.10f * sin(a))) { drawCircle(green, rg, Offset.Zero) }
            }
        })
    }
}
