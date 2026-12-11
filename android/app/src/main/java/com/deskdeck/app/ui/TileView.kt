package com.deskdeck.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskdeck.app.model.Tile

enum class Flash { None, Good, Bad }

@Composable
fun TileView(
    tile: Tile,
    index: Int,
    pcAvailable: Boolean,
    editMode: Boolean,
    flash: Flash,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val quality = LocalGlassQuality.current
    val shape = RoundedCornerShape(22.dp)
    val tint = Color(tile.color.argb)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, tween(80), label = "press")
    val action = tile.action
    val offline = action != null && action.runsOnPc && !pcAvailable && !editMode
    val flashColor = when (flash) { Flash.Good -> Palette.ok; Flash.Bad -> Palette.bad; Flash.None -> Color.Transparent }
    val title = when {
        action == null && editMode -> "Add a shortcut"
        action == null -> "Empty"
        else -> tile.label.ifBlank { "Untitled" }
    }
    val where = when { action == null -> ""; action.runsOnPc -> "PC"; else -> "PHONE" }

    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .glass(if (action == null) Palette.neutral else tint, shape, quality, strength = if (action == null) 0.4f else 1f)
            .then(if (flash != Flash.None) Modifier.border(2.dp, flashColor, shape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .semantics { contentDescription = "Tile ${index + 1}: $title${if (where.isNotEmpty()) ", runs on $where" else ""}${if (offline) ", PC offline" else ""}" }
            .testTag("tile-$index")
            .padding(14.dp),
    ) {
        Column(Modifier.fillMaxSize().graphicsLayer { alpha = if (offline) 0.45f else 1f }, verticalArrangement = Arrangement.SpaceBetween) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(tint.copy(alpha = if (action == null) 0.15f else 0.35f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (action == null) Icons.Rounded.Add else TileIcons.get(tile.icon), contentDescription = null, tint = Palette.text, modifier = Modifier.size(26.dp))
            }
            Spacer(Modifier.weight(1f))
            Text(title, color = if (action == null) Palette.textDim else Palette.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (where.isNotEmpty()) Text(where, color = Palette.textDim, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            }
        }
        if (offline) {
            Row(
                Modifier.align(Alignment.TopEnd).clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.CloudOff, contentDescription = null, tint = Palette.warn, modifier = Modifier.size(14.dp))
                Text(" Offline", color = Palette.warn, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (editMode) {
            Icon(Icons.Rounded.Edit, contentDescription = null, tint = Palette.text, modifier = Modifier.align(Alignment.TopEnd).size(20.dp))
        }
    }
}
