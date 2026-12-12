package com.deskdeck.app.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskdeck.app.net.NowPlaying
import com.deskdeck.app.net.PcLive
import kotlinx.coroutines.delay

private val Cream = Palette.yellow
private val CreamInk = Palette.onAccent

/** Decodes the PC's album art once per track. */
@Composable
fun rememberArt(art: Pair<String, ByteArray>?): ImageBitmap? = remember(art?.first) {
    art?.second?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() }
}

/**
 * Now-playing card for whatever plays on the PC (browser tabs such as YouTube and YouTube Music,
 * Spotify, media players). Album art fills the card; controls go straight to that player.
 */
@Composable
fun MediaCard(
    live: PcLive?,
    art: ImageBitmap?,
    pcName: String?,
    connected: Boolean,
    onMedia: (String) -> Unit,
    onSeek: (Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    val media = live?.media
    val shape = RoundedCornerShape(28.dp)
    Box(
        modifier.clip(shape).background(Color(0xFF101010)).border(1.dp, Color.White.copy(alpha = 0.10f), shape).testTag("media-card"),
    ) {
        Crossfade(art, animationSpec = tween(600), label = "art") { a ->
            if (a != null) Image(a, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF1C1C1C), Color(0xFF0E0E0E), Color(0xFF161616)))))
        }
        // Darken for legibility, warmer at the bottom where the controls are.
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.25f), Color(0x66000000), Color.Black.copy(alpha = 0.62f)))))

        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 18.dp)) {
            val compact = maxHeight < 230.dp
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(30.dp).clip(CircleShape).background(Cream), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.PlayCircle, null, tint = CreamInk, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    Row(
                        Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.55f)).border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Computer, null, tint = Palette.yellow, modifier = Modifier.size(16.dp))
                        Text(
                            listOfNotNull(pcName, media?.app?.takeIf { it.isNotBlank() }).joinToString(" · ").ifBlank { "PC" },
                            color = Palette.text, fontSize = 13.sp, modifier = Modifier.padding(start = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        AnimatedContent(
                            Triple(media?.title, media?.artist, connected),
                            transitionSpec = { (fadeIn(tween(350)) togetherWith fadeOut(tween(200))) },
                            label = "track",
                        ) { (title, artist, isConnected) ->
                            Column {
                                Text(
                                    when { !isConnected -> "PC not connected"; title.isNullOrBlank() -> "Nothing playing"; else -> title },
                                    color = Color.White, fontSize = if (compact) 22.sp else 28.sp, fontWeight = FontWeight.Medium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("media-title"),
                                )
                                Text(
                                    when { !isConnected -> "Connect to control music on your PC"; artist.isNullOrBlank() && title.isNullOrBlank() -> "Play something on the PC: YouTube, Spotify…"; else -> artist ?: "" },
                                    color = Color.White.copy(alpha = 0.85f), fontSize = if (compact) 14.sp else 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(16.dp))
                    PlayButton(media?.playing == true, enabled = connected, size = if (compact) 54.dp else 76.dp) { onMedia("play_pause") }
                }

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RoundIcon(Icons.Rounded.SkipPrevious, "Previous", enabled = connected && media != null, tag = "media-prev") { onMedia("previous") }
                    Progress(media, Modifier.weight(1f).padding(horizontal = 10.dp), onSeek)
                    RoundIcon(Icons.Rounded.SkipNext, "Next", enabled = connected && media != null && media.canNext, tag = "media-next") { onMedia("next") }
                }
            }
        }
    }
}

@Composable
private fun PlayButton(playing: Boolean, enabled: Boolean, size: Dp, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) 0.9f else 1f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium), label = "play")
    Box(
        Modifier.scale(s).size(width = size * 1.35f, height = size).clip(RoundedCornerShape(size * 0.34f))
            .background(if (enabled) Cream else Cream.copy(alpha = 0.4f))
            .clickable(interaction, null, enabled = enabled, onClick = onClick).testTag("media-play"),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(playing, transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(150)) }, label = "pp") { p ->
            Icon(if (p) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (p) "Pause" else "Play", tint = CreamInk, modifier = Modifier.size(size * 0.48f))
        }
    }
}

@Composable
private fun RoundIcon(icon: ImageVector, label: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).clickable(enabled = enabled, onClick = onClick).testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = Color.White.copy(alpha = if (enabled) 1f else 0.35f), modifier = Modifier.size(30.dp))
    }
}

/** Track progress. Moves smoothly between PC updates; drag to jump when the player allows it. */
@Composable
private fun Progress(media: NowPlaying?, modifier: Modifier, onSeek: (Double) -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(media?.playing, media?.receivedAtMs) {
        while (media?.playing == true) { now = System.currentTimeMillis(); delay(500) }
        now = System.currentTimeMillis()
    }
    var dragging by remember { mutableStateOf<Float?>(null) }
    val dur = media?.durationSec ?: 0.0
    val frac = if (dur > 0) (media!!.positionAt(now) / dur).toFloat() else 0f
    ThinSlider(
        value = dragging ?: frac,
        onValueChange = { dragging = it },
        onValueChangeFinished = { dragging?.let { onSeek(it * dur) }; dragging = null },
        enabled = media?.canSeek == true,
        active = Color.White,
        modifier = modifier.testTag("media-progress"),
    )
}

/**
 * PC volume and screen brightness. Sliders send at most a few updates per second while dragging,
 * then the final value; the shown value follows what the PC reports back.
 */
@Composable
fun PcControlsCard(
    live: PcLive?,
    connected: Boolean,
    onVolume: (Float) -> Unit,
    onBrightness: (Int) -> Unit,
    onMute: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val quality = LocalGlassQuality.current
    Column(
        modifier.glass(Palette.glass, RoundedCornerShape(24.dp), quality, 0.5f).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.SpaceEvenly,
    ) {
        val vol = live?.volume
        ControlRow(
            icon = if (live?.muted == true || vol == 0f) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
            onIcon = onMute,
            value = vol, enabled = connected && vol != null, steps = 0.05f,
            label = { "${(it * 100).toInt()}%" }, tag = "volume",
            onChange = onVolume,
        )
        val br = live?.brightness
        ControlRow(
            icon = Icons.Rounded.BrightnessHigh, onIcon = null,
            value = br?.div(100f), enabled = connected && br != null, steps = 0.1f,
            label = { "${(it * 100).toInt()}%" }, tag = "brightness",
            disabledText = if (connected) "PC brightness not adjustable" else null,
            onChange = { onBrightness((it * 100).toInt()) },
        )
    }
}

@Composable
private fun ControlRow(
    icon: ImageVector,
    onIcon: (() -> Unit)?,
    value: Float?,
    enabled: Boolean,
    steps: Float,
    label: (Float) -> String,
    tag: String,
    disabledText: String? = null,
    onChange: (Float) -> Unit,
) {
    var local by remember { mutableStateOf<Float?>(null) }
    var lastSent by remember { mutableLongStateOf(0L) }
    // Once the PC reports a new value, stop showing our local drag value.
    LaunchedEffect(value) { if (local != null) { delay(400); local = null } }
    val shown = local ?: value ?: 0f
    fun send(v: Float, force: Boolean) {
        val t = System.currentTimeMillis()
        if (force || t - lastSent > 150) { lastSent = t; onChange(v.coerceIn(0f, 1f)) }
    }
    Row(Modifier.fillMaxWidth().testTag("$tag-row"), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(CircleShape).then(if (onIcon != null && enabled) Modifier.clickable(onClick = onIcon) else Modifier), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Palette.text.copy(alpha = if (enabled) 1f else 0.4f), modifier = Modifier.size(22.dp))
        }
        SmallButton(false, enabled, "$tag-down") { val v = (shown - steps).coerceAtLeast(0f); local = v; send(v, true) }
        if (!enabled && disabledText != null) {
            Text(disabledText, color = Palette.textDim, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else {
            ThinSlider(
                value = shown, onValueChange = { local = it; send(it, false) }, onValueChangeFinished = { local?.let { send(it, true) } },
                enabled = enabled, active = Palette.yellow, modifier = Modifier.weight(1f).padding(horizontal = 8.dp).testTag("$tag-slider"),
            )
        }
        SmallButton(true, enabled, "$tag-up") { val v = (shown + steps).coerceAtMost(1f); local = v; send(v, true) }
        Text(if (enabled) label(shown) else "—", color = Palette.textDim, fontSize = 13.sp, modifier = Modifier.width(42.dp).padding(start = 4.dp))
    }
}

@Composable
private fun SmallButton(plus: Boolean, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Box(
        Modifier.size(36.dp).clip(CircleShape).background(Color.White.copy(alpha = if (enabled) 0.08f else 0.03f))
            .clickable(enabled = enabled, onClick = onClick).testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (plus) Icons.Rounded.Add else Icons.Rounded.Remove, if (plus) "Up" else "Down", tint = Palette.text.copy(alpha = if (enabled) 1f else 0.35f), modifier = Modifier.size(18.dp))
    }
}

/** A slim slider (4 dp track, round thumb) that suits the glass cards better than the stock one. */
@Composable
fun ThinSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    enabled: Boolean,
    active: Color,
    modifier: Modifier = Modifier,
) {
    var width by remember { mutableStateOf(1f) }
    val v = value.coerceIn(0f, 1f)
    Box(
        modifier.height(32.dp)
            .onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) }
            .then(
                if (!enabled) Modifier else Modifier
                    .pointerInput(Unit) {
                        detectTapGestures { o -> onValueChange((o.x / width).coerceIn(0f, 1f)); onValueChangeFinished() }
                    }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragStart = { o -> onValueChange((o.x / width).coerceIn(0f, 1f)) },
                            onDragEnd = onValueChangeFinished,
                            onDragCancel = onValueChangeFinished,
                        ) { change, _ -> change.consume(); onValueChange((change.position.x / width).coerceIn(0f, 1f)) }
                    },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Canvas(Modifier.fillMaxWidth().height(32.dp)) {
            val r = 8.dp.toPx()
            val y = size.height / 2
            val track = 4.dp.toPx()
            val x = r + (size.width - 2 * r) * v
            val alpha = if (enabled) 1f else 0.4f
            drawLine(Color.White.copy(alpha = 0.22f * alpha), Offset(r, y), Offset(size.width - r, y), track, StrokeCap.Round)
            drawLine(active.copy(alpha = alpha), Offset(r, y), Offset(x, y), track, StrokeCap.Round)
            if (enabled) drawCircle(Color.White, r, Offset(x, y))
        }
    }
}
