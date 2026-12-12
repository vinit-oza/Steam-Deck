package com.deskdeck.app.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.text.format.DateFormat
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.deskdeck.app.data.ClockStyle
import com.deskdeck.app.data.DisplaySettings
import kotlinx.coroutines.delay
import java.time.LocalDateTime

/** Current time, refreshed each minute (each second when seconds are shown) and when the system time, zone or 12/24-hour setting changes. */
@Stable
class ClockState(now: LocalDateTime, is24: Boolean) {
    var now by mutableStateOf(now)
    var is24 by mutableStateOf(is24)
}

@Composable
fun rememberClockState(everySecond: Boolean = false): ClockState {
    val context = LocalContext.current
    val state = remember { ClockState(LocalDateTime.now(), DateFormat.is24HourFormat(context)) }
    LaunchedEffect(everySecond) {
        val period = if (everySecond) 1_000 else 60_000
        state.now = LocalDateTime.now()
        while (true) {
            val ms = System.currentTimeMillis()
            delay(period - ms % period + 20)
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
 * outline and a "Clock style" button, and tapping it opens the clock editor; otherwise taps do nothing, so the desk
 * clock can't be changed by accident.
 */
@Composable
fun ClockArea(settings: DisplaySettings, editMode: Boolean, onOptions: () -> Unit, modifier: Modifier = Modifier, tag: String = "clock-area") {
    val clock = rememberClockState(everySecond = settings.showSeconds || (settings.clockStyle == ClockStyle.LED && settings.motion))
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
            .testTag(tag),
    ) {
        // The sky only needs the minute; reusing one value per minute lets it skip the per-second updates.
        val skyNow = remember(clock.now.hour, clock.now.minute) { clock.now }
        if (settings.showSky) SkyScene(skyNow, settings.motion, Modifier.matchParentSize())
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (settings.showSky) Spacer(Modifier.weight(0.3f))
            // Tiny shift each minute so a still clock doesn't burn into older OLED screens.
            val shift = ((clock.now.minute % 5) - 2).dp
            ClockFace(
                settings, clock,
                Modifier.fillMaxWidth().weight(if (settings.showSky) 0.7f else 1f).padding(horizontal = 6.dp, vertical = 4.dp).offset(shift, -shift),
                tagged = tag == "clock-area",
            )
        }
        if (editMode) Row(
            Modifier.align(Alignment.TopEnd).padding(8.dp).clip(RoundedCornerShape(50)).background(Palette.yellow)
                .clickable(onClickLabel = "Change the clock", onClick = onOptions)
                .padding(horizontal = 12.dp, vertical = 6.dp).testTag("clock-edit"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Edit, null, tint = Palette.onAccent, modifier = Modifier.size(15.dp))
            Text("Clock style", color = Palette.onAccent, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 5.dp))
        }
    }
}
