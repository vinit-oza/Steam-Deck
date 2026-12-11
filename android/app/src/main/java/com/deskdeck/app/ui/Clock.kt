package com.deskdeck.app.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.text.format.DateFormat
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Large local clock. Follows the phone's 12/24-hour setting (re-read every minute and when the
 * system announces a time/format change). Redraws once a minute only, which is cheap on old phones.
 */
@Composable
fun ClockFace(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    var is24 by remember { mutableStateOf(DateFormat.is24HourFormat(context)) }

    LaunchedEffect(Unit) {
        while (true) {
            val ms = System.currentTimeMillis()
            delay(60_000 - ms % 60_000 + 20)
            now = LocalDateTime.now()
            is24 = DateFormat.is24HourFormat(context)
        }
    }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                now = LocalDateTime.now()
                is24 = DateFormat.is24HourFormat(c)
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

    val locale = Locale.getDefault()
    val time = now.format(DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h:mm", locale))
    val amPm = if (is24) null else now.format(DateTimeFormatter.ofPattern("a", locale))
    val date = now.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"), locale))
    // Tiny shift each minute so a static clock doesn't burn into older OLED screens.
    val shift = ((now.minute % 5) - 2).dp

    BoxWithConstraints(modifier.padding(8.dp), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val chars = time.length + if (amPm != null) 1.4f else 0f
        val byWidth = maxWidth.value / (chars * 0.60f)
        val byHeight = maxHeight.value * 0.55f
        val size = with(density) { minOf(byWidth, byHeight).dp.toSp() }
        Column(Modifier.offset(shift, -shift), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    time,
                    modifier = Modifier.testTag("clock-time"),
                    style = TextStyle(fontSize = size, fontWeight = FontWeight.Light, color = Palette.text, fontFeatureSettings = "tnum", letterSpacing = (-1).sp),
                    maxLines = 1,
                )
                if (amPm != null) {
                    Text(
                        amPm,
                        modifier = Modifier.padding(start = 6.dp, bottom = (size.value * 0.18f).dp).testTag("clock-ampm"),
                        style = TextStyle(fontSize = size * 0.22f, fontWeight = FontWeight.Medium, color = Palette.textDim),
                    )
                }
            }
            Text(date, style = TextStyle(fontSize = (size.value * 0.16f).coerceIn(14f, 30f).sp, color = Palette.textDim), maxLines = 1)
        }
    }
}
