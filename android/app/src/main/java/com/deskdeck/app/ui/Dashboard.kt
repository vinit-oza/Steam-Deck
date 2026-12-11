package com.deskdeck.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.ui.draw.alpha
import com.deskdeck.app.data.DisplaySettingsRepository
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskdeck.app.actions.Outcome
import com.deskdeck.app.actions.PhoneActions
import com.deskdeck.app.data.LayoutRepository
import com.deskdeck.app.model.Tile
import com.deskdeck.app.net.ConnectionManager
import com.deskdeck.app.net.PcStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A short message after a tap. */
data class Feedback(val id: Long, val outcome: Outcome, val tileIndex: Int?)

@Composable
fun DeskDeckRoot(layouts: LayoutRepository, connection: ConnectionManager, display: DisplaySettingsRepository, requestLocalNetwork: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val layout by layouts.layout.collectAsState()
    val status by connection.status.collectAsState()
    val settings by display.settings.collectAsState()
    var showClockOptions by rememberSaveable { mutableStateOf(false) }
    var editMode by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    var showPc by rememberSaveable { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<Feedback?>(null) }
    val pcAvailable = status is PcStatus.Connected

    fun show(outcome: Outcome, tile: Int?) { feedback = Feedback(System.nanoTime(), outcome, tile) }

    fun onTap(index: Int, tile: Tile) {
        if (editMode) { editing = index; return }
        val action = tile.action
        when {
            action == null -> show(Outcome.Info("Empty tile. Tap Edit to give it a shortcut."), index)
            !action.runsOnPc -> show(PhoneActions.run(context, action), index)
            !pcAvailable -> show(Outcome.Failed("PC not connected. Nothing was sent."), index)
            else -> scope.launch {
                val r = connection.send(action)
                show(
                    when {
                        r.accepted -> Outcome.Done(r.detail.ifBlank { "Sent to PC" })
                        r.status == "duplicate" -> Outcome.Info(r.detail)
                        else -> Outcome.Failed(r.detail.ifBlank { "The PC couldn't run it" })
                    },
                    index,
                )
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        GlassBackground(LocalGlassQuality.current, settings.motion)
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(14.dp)) {
            val landscape = maxWidth > maxHeight
            val topBar: @Composable () -> Unit = {
                TopBar(status, editMode, onStatus = { showPc = true }, onEdit = { editMode = !editMode }, onReset = { confirmReset = true })
            }
            val grid: @Composable (Modifier) -> Unit = { m ->
                TileGrid(layout.tiles, if (landscape) 3 else 2, pcAvailable, editMode, feedback, settings.motion, ::onTap, m)
            }
            if (landscape) {
                Row(Modifier.fillMaxSize()) {
                    Column(Modifier.weight(0.46f).fillMaxHeight()) {
                        topBar()
                        ClockArea(settings, { showClockOptions = true }, Modifier.weight(1f).fillMaxWidth())
                    }
                    Spacer(Modifier.width(12.dp))
                    grid(Modifier.weight(0.54f).fillMaxHeight())
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    topBar()
                    ClockArea(settings, { showClockOptions = true }, Modifier.weight(0.42f).fillMaxWidth())
                    grid(Modifier.weight(0.58f).fillMaxWidth())
                }
            }
        }
        FeedbackBar(feedback, onDone = { if (feedback?.id == it) feedback = null }, Modifier.align(Alignment.BottomCenter))
    }

    editing?.let { index ->
        TileEditor(
            tile = layout.tiles[index],
            index = index,
            tileCount = layout.tiles.size,
            status = status,
            onDismiss = { editing = null },
            onSave = { newIndex, newTile ->
                layouts.update { it.move(index, newIndex, newTile) }
                editing = null
            },
        )
    }
    if (showClockOptions) ClockOptionsDialog(settings, onChange = { n -> display.update { n } }, onClose = { showClockOptions = false })
    if (showPc) PcPanel(connection, status, requestLocalNetwork, onClose = { showPc = false })
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Restore starter tiles?") },
            text = { Text("This replaces all six tiles with the starter set. Your PC pairing is kept.") },
            confirmButton = { TextButton(onClick = { layouts.resetToDefaults(); confirmReset = false }) { Text("Restore") } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun TopBar(status: PcStatus, editMode: Boolean, onStatus: () -> Unit, onEdit: () -> Unit, onReset: () -> Unit) {
    val quality = LocalGlassQuality.current
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val (dot, text) = statusLine(status)
        Row(
            Modifier.weight(1f, fill = false).glass(dot, RoundedCornerShape(50), quality, 0.5f).clickable(onClick = onStatus)
                .testTag("pc-status").padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(dot, busy = status is PcStatus.Connecting || status is PcStatus.Pairing, live = status is PcStatus.Connected)
            AnimatedContent(text, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(200)) }, label = "status") {
                Text(it, color = Palette.text, fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.weight(0.01f).width(8.dp))
        if (editMode) {
            PillButton(Icons.Rounded.RestartAlt, "Starter tiles", onReset, Modifier.padding(end = 8.dp))
        }
        PillButton(if (editMode) Icons.Rounded.Check else Icons.Rounded.Edit, if (editMode) "Done" else "Edit", onEdit, Modifier.testTag("edit-toggle"))
    }
}

@Composable
fun PillButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.glass(Color(0xFF7DD3FC), RoundedCornerShape(50), LocalGlassQuality.current, 0.6f).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Palette.text, modifier = Modifier.size(18.dp))
        Text(label, color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp))
    }
}

fun statusLine(s: PcStatus): Pair<Color, String> = when (s) {
    PcStatus.NotPaired -> Palette.neutral to "PC: not paired"
    is PcStatus.Pairing -> Palette.warn to "Pairing with ${s.target}…"
    is PcStatus.Connecting -> Palette.warn to "Connecting to ${s.pcName}…"
    is PcStatus.Connected -> Palette.ok to "${s.pcName} connected"
    is PcStatus.Disconnected -> Palette.bad to "${s.pcName} disconnected"
    is PcStatus.Error -> Palette.bad to "${s.pcName}: needs attention"
}

@Composable
private fun TileGrid(tiles: List<Tile>, columns: Int, pcAvailable: Boolean, editMode: Boolean, feedback: Feedback?, motion: Boolean, onTap: (Int, Tile) -> Unit, modifier: Modifier) {
    val rows = tiles.chunked(columns)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        rows.forEachIndexed { r, row ->
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEachIndexed { c, tile ->
                    val index = r * columns + c
                    val flash = if (feedback?.tileIndex == index) when (feedback.outcome) {
                        is Outcome.Done -> Flash.Good
                        is Outcome.Failed -> Flash.Bad
                        is Outcome.Info -> Flash.None
                    } else Flash.None
                    TileView(tile, index, pcAvailable, editMode, flash, if (feedback?.tileIndex == index) feedback.id else 0L, motion,
                        onClick = { onTap(index, tile) }, modifier = Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
    }
}

@Composable
private fun FeedbackBar(feedback: Feedback?, onDone: (Long) -> Unit, modifier: Modifier) {
    LaunchedEffect(feedback?.id) {
        val id = feedback?.id ?: return@LaunchedEffect
        delay(if (feedback.outcome is Outcome.Failed) 4_500 else 3_000)
        onDone(id)
    }
    AnimatedVisibility(
        feedback != null, modifier.padding(16.dp),
        enter = slideInVertically(spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow)) { it } + fadeIn(),
        exit = slideOutVertically(tween(250)) { it } + fadeOut(),
    ) {
        val o = feedback?.outcome ?: return@AnimatedVisibility
        val (color, icon) = when (o) {
            is Outcome.Done -> Palette.ok to Icons.Rounded.Check
            is Outcome.Failed -> Palette.bad to Icons.Rounded.ErrorOutline
            is Outcome.Info -> Palette.neutral to Icons.Rounded.Info
        }
        Row(
            Modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xF0101828)).glass(color, RoundedCornerShape(16.dp), LocalGlassQuality.current, 0.5f)
                .padding(horizontal = 16.dp, vertical = 12.dp).testTag("feedback"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
            Text(o.message, color = Palette.text, fontSize = 15.sp, modifier = Modifier.padding(start = 10.dp), maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Pulses while connecting, breathes softly while connected. */
@Composable
private fun StatusDot(color: Color, busy: Boolean, live: Boolean) {
    val t = rememberInfiniteTransition(label = "dot")
    val p by t.animateFloat(0f, 1f, infiniteRepeatable(tween(if (busy) 900 else 2400, easing = LinearEasing), RepeatMode.Restart), label = "p")
    Canvas(Modifier.size(18.dp)) {
        val c = center
        val r = size.minDimension / 2f
        if (busy || live) {
            val ring = r * (0.45f + 0.55f * p)
            drawCircle(color.copy(alpha = (1f - p) * if (busy) 0.6f else 0.35f), ring, c)
        }
        drawCircle(color, r * 0.42f, c)
    }
}
