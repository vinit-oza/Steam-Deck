package com.deskdeck.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.deskdeck.app.data.ClockStyle
import com.deskdeck.app.data.DisplaySettings

/** Opened by tapping the clock in Edit mode. Changes apply immediately and are saved on the phone. */
@Composable
fun ClockOptionsDialog(settings: DisplaySettings, onChange: (DisplaySettings) -> Unit, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose) {
        Surface(shape = RoundedCornerShape(24.dp), color = Color(0xF0101010)) {
            Column(Modifier.padding(20.dp).testTag("clock-options")) {
                Text("Clock", color = Palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Text("Style", color = Palette.textDim, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ClockStyle.entries.forEach { s ->
                        FilterChip(selected = settings.clockStyle == s, onClick = { onChange(settings.copy(clockStyle = s)) }, label = { Text(s.label) },
                            modifier = Modifier.testTag("style-${s.name}"))
                    }
                }
                SwitchRow("Sky above the clock", "Sun by day, sunset colours, moon and stars at night.", settings.showSky, "toggle-sky") { onChange(settings.copy(showSky = it)) }
                SwitchRow("Motion effects", "Drifting glow, animated sky and digits, tile wiggle. Turn off for the oldest phones or to save battery.", settings.motion, "toggle-motion") { onChange(settings.copy(motion = it)) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { TextButton(onClick = onClose) { Text("Done") } }
            }
        }
    }
}

@Composable
private fun SwitchRow(title: String, hint: String, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = Palette.text, fontSize = 16.sp)
            Text(hint, color = Palette.textDim, fontSize = 13.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag(tag))
    }
}
