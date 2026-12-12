package com.deskdeck.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskdeck.app.model.Tile
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class Flash { None, Good, Bad }

/**
 * One shortcut tile. Interaction effects: springy press, icon pop and a light sweep on tap,
 * a coloured glow ring for the result, a gentle wiggle in Edit mode, and a staggered entrance.
 * All per-frame values are read in graphicsLayer/draw lambdas so they don't recompose the tile.
 */
@Composable
fun TileView(
    tile: Tile,
    index: Int,
    pcAvailable: Boolean,
    editMode: Boolean,
    flash: Flash,
    flashId: Long,
    motion: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Live state from the PC (mic muted, playing…) or the last tap's result, shown under the name. */
    state: com.deskdeck.app.model.TileState? = null,
) {
    val quality = LocalGlassQuality.current
    val shape = RoundedCornerShape(22.dp)
    // One look for every tile: black glass, with a small yellow (PC) or green (phone) accent.
    val tint = when { tile.action == null -> Palette.neutral; tile.action.runsOnPc -> Palette.yellow; else -> Palette.green }
    val scope = rememberCoroutineScope()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.93f else 1f, spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMedium), label = "press")
    val iconPop = remember { Animatable(1f) }
    val sweep = remember { Animatable(-1f) }
    val glow = remember { Animatable(0f) }
    val enter = remember { Animatable(if (motion) 0f else 1f) }
    val wiggle = if (editMode && motion) {
        rememberInfiniteTransition(label = "wiggle").animateFloat(-1.3f, 1.3f, infiniteRepeatable(tween(260 + index * 23, easing = LinearEasing), RepeatMode.Reverse), label = "w")
    } else remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        if (enter.value < 1f) { delay(70L * index); enter.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessLow)) }
    }
    LaunchedEffect(flashId) {
        if (flash != Flash.None) { glow.snapTo(1f); glow.animateTo(0f, tween(1100)) }
    }

    val action = tile.action
    val offline = action != null && action.runsOnPc && !pcAvailable && !editMode
    val ringColor = when (flash) { Flash.Good -> Palette.ok; Flash.Bad -> Palette.bad; Flash.None -> Color.Transparent }
    val title = when {
        action == null && editMode -> "Add a shortcut"
        action == null -> "Empty"
        else -> tile.label.ifBlank { "Untitled" }
    }
    val where = when { action == null -> ""; action.runsOnPc -> "PC"; else -> "PHONE" }
    val live = state?.takeIf { !editMode && !offline }
    val stateColor = when (live?.on) { true -> Palette.ok; false -> Palette.bad; null -> tint }
    val iconTint = if (live?.on != null) stateColor else tint

    Box(
        modifier
            .graphicsLayer {
                val e = enter.value
                scaleX = scale * (0.9f + 0.1f * e); scaleY = scaleX
                alpha = e
                translationY = (1f - e) * 40.dp.toPx()
                rotationZ = wiggle.value
            }
            .drawWithContent {
                drawContent()
                val g = glow.value
                if (g > 0.01f) {
                    val w = 3.dp.toPx()
                    drawRoundRect(ringColor.copy(alpha = g), Offset(w / 2, w / 2), size.copy(size.width - w, size.height - w),
                        androidx.compose.ui.geometry.CornerRadius(22.dp.toPx()), style = Stroke(w))
                }
            }
            .glass(Palette.glass, shape, quality, strength = if (action == null) 0.5f else 1f)
            .drawWithContent {
                drawContent()
                val s = sweep.value
                if (s > -1f && s < 2f) {
                    val x = s * size.width
                    drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.14f), Color.Transparent), Offset(x - size.width * 0.35f, 0f), Offset(x + size.width * 0.35f, size.height)))
                }
            }
            .clickable(interactionSource = interaction, indication = null) {
                if (motion) {
                    scope.launch { iconPop.snapTo(1.28f); iconPop.animateTo(1f, spring(dampingRatio = 0.35f, stiffness = Spring.StiffnessMediumLow)) }
                    scope.launch { sweep.snapTo(-0.4f); sweep.animateTo(1.6f, tween(520)); sweep.snapTo(-1f) }
                }
                onClick()
            }
            .semantics { contentDescription = "Tile ${index + 1}: $title${if (where.isNotEmpty()) ", runs on $where" else ""}${if (offline) ", PC offline" else ""}${live?.let { ", ${it.text}" } ?: ""}" }
            .testTag("tile-$index"),
    ) {
      // Smaller cells (3×4 grids, small phones) get a tighter layout so labels stay readable.
      BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 118.dp || maxWidth < 110.dp
        Column(Modifier.fillMaxSize().padding(if (compact) 10.dp else 14.dp).graphicsLayer { alpha = if (offline) 0.45f else 1f }, verticalArrangement = Arrangement.SpaceBetween) {
            Box(
                Modifier.size(if (compact) 34.dp else 46.dp).graphicsLayer { scaleX = iconPop.value; scaleY = iconPop.value }
                    .clip(CircleShape)
                    .background(iconTint.copy(alpha = if (action == null) 0.08f else if (live?.on != null) 0.20f else 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (action == null) Icons.Rounded.Add else TileIcons.get(live?.icon ?: tile.icon), contentDescription = null, tint = if (action == null) Palette.textDim else iconTint, modifier = Modifier.size(if (compact) 20.dp else 26.dp))
            }
            Spacer(Modifier.weight(1f))
            Text(title, color = if (action == null) Palette.textDim else Palette.text, fontSize = if (compact) 14.sp else 17.sp, lineHeight = if (compact) 16.sp else 20.sp, fontWeight = FontWeight.SemiBold, maxLines = if (compact && live != null) 1 else 2, overflow = TextOverflow.Ellipsis)
            if (live != null) {
                // Live state (e.g. "Mic muted", "Playing", the current song) or "Sent" after a tap.
                Row(Modifier.fillMaxWidth().padding(top = if (compact) 2.dp else 4.dp).testTag("tile-state-$index"), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(stateColor))
                    Text(live.text, color = if (live.on == null) Palette.textDim else stateColor, fontSize = if (compact) 11.sp else 12.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp))
                }
            } else if (!compact) Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (where.isNotEmpty()) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(if (where == "PC") (if (pcAvailable) Palette.ok else Palette.warn) else tint))
                    Text("  $where", color = Palette.textDim, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                }
            }
        }
      }
        if (offline) {
            Row(
                Modifier.align(Alignment.TopEnd).padding(8.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.CloudOff, contentDescription = null, tint = Palette.warn, modifier = Modifier.size(14.dp))
                Text(" Offline", color = Palette.warn, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (editMode) {
            Icon(Icons.Rounded.Edit, contentDescription = null, tint = Palette.text, modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).size(20.dp))
        }
    }
}
