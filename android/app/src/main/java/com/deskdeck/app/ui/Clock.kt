package com.deskdeck.app.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.deskdeck.app.data.ClockStyle
import com.deskdeck.app.data.DisplaySettings
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.compose.ui.platform.LocalConfiguration

/** Current time, refreshed each minute and when the system time, zone or 12/24-hour setting changes. */
@Stable
class ClockState(now: LocalDateTime, is24: Boolean) {
    var now by mutableStateOf(now)
    var is24 by mutableStateOf(is24)
}

@Composable
fun rememberClockState(): ClockState {
    val context = LocalContext.current
    val state = remember { ClockState(LocalDateTime.now(), DateFormat.is24HourFormat(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            val ms = System.currentTimeMillis()
            delay(60_000 - ms % 60_000 + 20)
            state.now = LocalDateTime.now()
            state.is24 = DateFormat.is24HourFormat(context)
        }
    }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                state.now = LocalDateTime.now()
                state.is24 = DateFormat.is24HourFormat(c)
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    return state
}

/**
 * The clock and the time-of-day sky as one see-through scene (no card behind them). In Edit mode it gets a dashed
 * outline and tapping it opens the clock options; otherwise taps do nothing, so the desk clock can't be changed by accident.
 */
@Composable
fun ClockArea(settings: DisplaySettings, editMode: Boolean, onOptions: () -> Unit, modifier: Modifier = Modifier) {
    val clock = rememberClockState()
    val corner = 24.dp
    Box(
        modifier
            .then(
                if (editMode) Modifier
                    .drawBehind {
                        drawRoundRect(
                            Palette.yellow.copy(alpha = 0.6f), cornerRadius = CornerRadius(corner.toPx()),
                            style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 7.dp.toPx()))),
                        )
                    }
                    .clip(RoundedCornerShape(corner))
                    .clickable(onClickLabel = "Change the clock", onClick = onOptions)
                else Modifier,
            )
            .testTag("clock-area"),
    ) {
        if (settings.showSky) SkyScene(clock.now, settings.motion, Modifier.matchParentSize())
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (settings.showSky) Spacer(Modifier.weight(0.3f))
            val m = Modifier.fillMaxWidth().weight(if (settings.showSky) 0.7f else 1f)
            when (settings.clockStyle) {
                ClockStyle.DIGITAL -> DigitalClock(clock, settings.motion, m)
                ClockStyle.ANALOG -> AnalogClock(clock, settings.motion, m)
                ClockStyle.STACKED -> StackedClock(clock, settings.motion, m)
            }
        }
        if (editMode) Row(
            Modifier.align(Alignment.TopEnd).padding(8.dp).clip(RoundedCornerShape(50)).background(Palette.yellow)
                .padding(horizontal = 10.dp, vertical = 5.dp).testTag("clock-edit"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Edit, null, tint = Palette.onAccent, modifier = Modifier.size(14.dp))
            Text("Clock style", color = Palette.onAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
        }
    }
}

private fun timeText(c: ClockState, locale: Locale) = c.now.format(DateTimeFormatter.ofPattern(if (c.is24) "HH:mm" else "h:mm", locale))
private fun amPm(c: ClockState, locale: Locale) = if (c.is24) null else c.now.format(DateTimeFormatter.ofPattern("a", locale))
private fun dateText(c: ClockState, locale: Locale) = c.now.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"), locale))

/** Each digit slides up when it changes. */
@Composable
private fun RollingText(text: String, style: TextStyle, motion: Boolean) {
    Row {
        text.forEachIndexed { i, ch ->
            if (motion) {
                AnimatedContent(
                    targetState = ch,
                    transitionSpec = { (slideInVertically(tween(450)) { it } + fadeIn(tween(450))) togetherWith (slideOutVertically(tween(450)) { -it } + fadeOut(tween(300))) },
                    label = "digit$i",
                ) { Text(it.toString(), style = style, maxLines = 1) }
            } else {
                Text(ch.toString(), style = style, maxLines = 1)
            }
        }
    }
}

@Composable
private fun DigitalClock(c: ClockState, motion: Boolean, modifier: Modifier) {
    val locale = LocalConfiguration.current.locales.get(0)
    val time = timeText(c, locale)
    val ap = amPm(c, locale)
    // Tiny shift each minute so a static clock doesn't burn into older OLED screens.
    val shift = ((c.now.minute % 5) - 2).dp
    BoxWithConstraints(modifier.padding(4.dp), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val chars = time.length + if (ap != null) 1.4f else 0f
        val size = with(density) { minOf(maxWidth.value / (chars * 0.62f), maxHeight.value * 0.6f).dp.toSp() }
        Column(Modifier.offset(shift, -shift), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.testTag("clock-time")) {
                RollingText(time, TextStyle(fontSize = size, fontWeight = FontWeight.Light, color = Palette.text, fontFeatureSettings = "tnum", letterSpacing = (-1).sp), motion)
                if (ap != null) {
                    Text(ap, modifier = Modifier.padding(start = 6.dp, bottom = (size.value * 0.18f).dp).testTag("clock-ampm"),
                        style = TextStyle(fontSize = size * 0.22f, fontWeight = FontWeight.Medium, color = Palette.textDim))
                }
            }
            Text(dateText(c, locale), style = TextStyle(fontSize = (size.value * 0.16f).coerceIn(14f, 30f).sp, color = Palette.textDim), maxLines = 1)
        }
    }
}

@Composable
private fun StackedClock(c: ClockState, motion: Boolean, modifier: Modifier) {
    val locale = LocalConfiguration.current.locales.get(0)
    val hours = c.now.format(DateTimeFormatter.ofPattern(if (c.is24) "HH" else "hh", locale))
    val minutes = c.now.format(DateTimeFormatter.ofPattern("mm", locale))
    val ap = amPm(c, locale)
    BoxWithConstraints(modifier.padding(4.dp), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val size: TextUnit = with(density) { minOf(maxWidth.value / 2.2f, maxHeight.value * 0.36f).dp.toSp() }
        val gradient = Brush.linearGradient(listOf(Color(0xFFFDE68A), Palette.yellow, Color(0xFFEAB308)))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.testTag("clock-time")) {
                RollingText(hours, TextStyle(fontSize = size, fontWeight = FontWeight.Black, color = Palette.text, fontFeatureSettings = "tnum", lineHeight = size * 0.92f), motion)
                RollingText(minutes, TextStyle(fontSize = size, fontWeight = FontWeight.Black, brush = gradient, fontFeatureSettings = "tnum", lineHeight = size * 0.92f), motion)
            }
            Column(Modifier.padding(start = 14.dp), verticalArrangement = Arrangement.Center) {
                if (ap != null) Text(ap, style = TextStyle(fontSize = size * 0.2f, fontWeight = FontWeight.Bold, color = Palette.text), modifier = Modifier.testTag("clock-ampm"))
                Text(c.now.format(DateTimeFormatter.ofPattern("EEEE", locale)), style = TextStyle(fontSize = size * 0.16f, color = Palette.textDim))
                Text(c.now.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "dMMM"), locale)), style = TextStyle(fontSize = size * 0.16f, color = Palette.textDim))
            }
        }
    }
}

@Composable
private fun AnalogClock(c: ClockState, motion: Boolean, modifier: Modifier) {
    val locale = LocalConfiguration.current.locales.get(0)
    // Read only inside the Canvas draw block, so a ticking second hand redraws without recomposing.
    val millis = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(motion) {
        if (motion) while (true) withFrameMillis { millis.longValue = System.currentTimeMillis() }
        else while (true) { millis.longValue = System.currentTimeMillis(); delay(1000 - System.currentTimeMillis() % 1000) }
    }
    Column(modifier.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Canvas(Modifier.weight(1f).aspectRatio(1f, matchHeightConstraintsFirst = true).testTag("clock-time")) {
            val r = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            drawCircle(Brush.radialGradient(listOf(Color(0x33FFFFFF), Color(0x14FFFFFF)), center, r), r, center)
            drawCircle(Brush.verticalGradient(listOf(Color(0x88FFFFFF), Color(0x14FFFFFF))), r, center, style = Stroke(1.5.dp.toPx()))
            for (i in 0 until 60) {
                val major = i % 5 == 0
                rotate(i * 6f, center) {
                    drawLine(
                        if (major) Palette.text else Palette.textDim.copy(alpha = 0.5f),
                        Offset(center.x, center.y - r * 0.93f), Offset(center.x, center.y - r * (if (major) 0.80f else 0.88f)),
                        (if (major) 3.dp else 1.dp).toPx(), StrokeCap.Round,
                    )
                }
            }
            val now = java.time.Instant.ofEpochMilli(millis.longValue).atZone(java.time.ZoneId.systemDefault())
            val sec = now.second + now.nano / 1e9f
            val min = now.minute + sec / 60f
            val hr = (now.hour % 12) + min / 60f
            rotate(hr * 30f, center) { drawLine(Palette.text, center, Offset(center.x, center.y - r * 0.5f), 7.dp.toPx(), StrokeCap.Round) }
            rotate(min * 6f, center) { drawLine(Palette.text, center, Offset(center.x, center.y - r * 0.74f), 4.dp.toPx(), StrokeCap.Round) }
            rotate((if (motion) sec else now.second.toFloat()) * 6f, center) {
                drawLine(Palette.yellow, Offset(center.x, center.y + r * 0.12f), Offset(center.x, center.y - r * 0.84f), 2.dp.toPx(), StrokeCap.Round)
            }
            drawCircle(Palette.yellow, 5.dp.toPx(), center)
        }
        Spacer(Modifier.height(4.dp))
        Text(timeText(c, locale) + (amPm(c, locale)?.let { " $it" } ?: ""), color = Palette.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(dateText(c, locale), color = Palette.textDim, fontSize = 14.sp, maxLines = 1)
    }
}

