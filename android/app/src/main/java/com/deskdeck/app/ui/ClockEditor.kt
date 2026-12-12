package com.deskdeck.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.deskdeck.app.data.ClockStyle
import com.deskdeck.app.data.DisplaySettings
import com.deskdeck.app.model.ClockColor
import com.deskdeck.app.model.ClockFont
import com.deskdeck.app.model.DigitMotion

/**
 * Full-screen clock editor, opened from the "Clock style" button in Edit mode. A live preview sits beside (or above)
 * the choices; every change applies at once and is saved on the phone.
 */
@Composable
fun ClockEditor(settings: DisplaySettings, onChange: (DisplaySettings) -> Unit, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color(0xFF0A0A0A)) {
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().testTag("clock-options")) {
                val landscape = maxWidth > maxHeight
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Clock style", color = Palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                            Text("Changes show straight away and are saved on this phone.", color = Palette.textDim, fontSize = 13.sp)
                        }
                        Button(onClick = onClose, modifier = Modifier.testTag("clock-done")) { Text("Done", fontWeight = FontWeight.Bold) }
                    }
                    val clock = rememberClockState()
                    if (landscape) {
                        Row(Modifier.weight(1f).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                            Preview(settings, Modifier.weight(0.44f).fillMaxHeight())
                            Spacer(Modifier.width(16.dp))
                            Choices(settings, clock, onChange, Modifier.weight(0.56f).fillMaxHeight())
                        }
                    } else {
                        Column(Modifier.weight(1f).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                            Preview(settings, Modifier.fillMaxWidth().weight(0.36f))
                            Spacer(Modifier.height(12.dp))
                            Choices(settings, clock, onChange, Modifier.fillMaxWidth().weight(0.64f))
                        }
                    }
                }
            }
        }
    }
}

/** The clock as it will look on the home screen, sky included. */
@Composable
private fun Preview(settings: DisplaySettings, modifier: Modifier) {
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier.clip(shape).background(Brush.verticalGradient(listOf(Color(0xFF111111), Palette.bgBottom)))
            .border(1.dp, Color.White.copy(alpha = 0.10f), shape),
    ) {
        ClockArea(settings, editMode = false, onOptions = {}, Modifier.fillMaxSize().padding(10.dp), tag = "clock-preview")
    }
}

@Composable
private fun Choices(settings: DisplaySettings, clock: ClockState, onChange: (DisplaySettings) -> Unit, modifier: Modifier) {
    Column(modifier.verticalScroll(rememberScrollState())) {
        Section("Style")
        Grid(ClockStyle.entries, columns = 3) { style, m ->
            Choice(settings.clockStyle == style, "style-${style.name}", m.height(92.dp), onClick = { onChange(settings.copy(clockStyle = style)) }) {
                ClockFace(settings.copy(clockStyle = style, showSky = false), clock, Modifier.weight(1f).fillMaxWidth().padding(4.dp), mini = true)
                ChoiceLabel(style.label, settings.clockStyle == style)
            }
        }

        Section("Font")
        Grid(ClockFont.entries, columns = 3) { font, m ->
            Choice(settings.clockFont == font, "font-${font.name}", m.height(70.dp), onClick = { onChange(settings.copy(clockFont = font)) }) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("12:45", style = clockDigitStyle(font, FontWeight.Normal, settings.clockColor.color, 26.sp), maxLines = 1)
                }
                ChoiceLabel(font.label, settings.clockFont == font)
            }
        }
        if (settings.clockStyle == ClockStyle.LED) Hint("LED digits are drawn as lit segments; the font is used for the date.")

        Section("Colour")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ClockColor.entries.forEach { c ->
                val selected = settings.clockColor == c
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                        .background(if (selected) Palette.yellow.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.04f))
                        .border(if (selected) 2.dp else 1.dp, if (selected) Palette.yellow else Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                        .selectable(selected, role = Role.RadioButton, onClick = { onChange(settings.copy(clockColor = c)) })
                        .padding(vertical = 10.dp).testTag("color-${c.name}"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.size(30.dp).clip(CircleShape).background(c.color), contentAlignment = Alignment.Center) {
                        if (selected) Icon(Icons.Rounded.Check, null, tint = Palette.onAccent, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.height(6.dp))
                    ChoiceLabel(c.label, selected)
                }
            }
        }

        Section("When the numbers change")
        val canAnimate = settings.motion && settings.clockStyle != ClockStyle.FLIP && settings.clockStyle != ClockStyle.ANALOG && settings.clockStyle != ClockStyle.LED
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.alpha(if (canAnimate) 1f else 0.45f)) {
            DigitMotion.entries.forEach { d ->
                val selected = settings.digitMotion == d
                Box(
                    Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(14.dp))
                        .background(if (selected) Palette.yellow else Color.White.copy(alpha = 0.06f))
                        .selectable(selected, role = Role.RadioButton, onClick = { onChange(settings.copy(digitMotion = d)) })
                        .testTag("digits-${d.name}"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(d.label, color = if (selected) Palette.onAccent else Palette.text, fontSize = 15.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
        Hint(
            when {
                !settings.motion -> "Motion effects are off, so the numbers change without animation."
                settings.clockStyle == ClockStyle.FLIP -> "Flip cards always flip over."
                settings.clockStyle == ClockStyle.ANALOG -> "Analog hands move on their own."
                settings.clockStyle == ClockStyle.LED -> "LED segments switch like a real LED clock."
                else -> "Fade is the calmest. Slide rolls each changed digit up."
            },
        )

        Section("More")
        SwitchRow("Show seconds", "Seconds beside the minutes, a small card on Flip, a second hand on Analog.", settings.showSeconds, "toggle-seconds") {
            onChange(settings.copy(showSeconds = it))
        }
        SwitchRow("Sky behind the clock", "Sun by day, sunset colours, moon and stars at night.", settings.showSky, "toggle-sky") {
            onChange(settings.copy(showSky = it))
        }
        SwitchRow("Motion effects", "Moving sky, number changes, tile wiggle. Turn off for the oldest phones or to save battery.", settings.motion, "toggle-motion") {
            onChange(settings.copy(motion = it))
        }
        Text(
            "Fonts: Bebas Neue, Varela Round, Space Mono, DM Serif Display and Audiowide, under the SIL Open Font License.",
            color = Palette.textDim.copy(alpha = 0.7f), fontSize = 11.sp, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
        )
    }
}

@Composable
private fun Section(title: String) {
    Text(title.uppercase(), color = Palette.textDim, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp,
        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
}

@Composable
private fun Hint(text: String) {
    Text(text, color = Palette.textDim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun <T> Grid(items: List<T>, columns: Int, cell: @Composable (T, Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { cell(it, Modifier.weight(1f)) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Choice(selected: Boolean, tag: String, modifier: Modifier, onClick: () -> Unit, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.clip(shape)
            .background(if (selected) Palette.yellow.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.04f))
            .border(if (selected) 2.dp else 1.dp, if (selected) Palette.yellow else Color.White.copy(alpha = 0.08f), shape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(6.dp).testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

@Composable
private fun ChoiceLabel(text: String, selected: Boolean) {
    Text(text, color = if (selected) Palette.yellow else Palette.textDim, fontSize = 12.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        textAlign = TextAlign.Center, maxLines = 1)
}

@Composable
private fun SwitchRow(title: String, hint: String, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = Palette.text, fontSize = 16.sp)
            Text(hint, color = Palette.textDim, fontSize = 13.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag(tag))
    }
}
