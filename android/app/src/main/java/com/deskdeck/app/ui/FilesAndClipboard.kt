package com.deskdeck.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.deskdeck.app.files.UriFile
import com.deskdeck.app.files.openSavedFile
import com.deskdeck.app.net.Transfer
import com.deskdeck.app.net.TransferState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Clipboard sync: one switch, a button to send now, and what the PC sent last. */
@Composable
fun ClipboardSheet(on: Boolean, connected: Boolean, fromPc: String?, onToggle: (Boolean) -> Unit, onSendNow: suspend () -> String?, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier.width(460.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xF0101010))
                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(24.dp)).verticalScroll(rememberScrollState()).padding(22.dp).testTag("clipboard-sheet"),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.ContentPaste, null, tint = if (on) Palette.yellow else Palette.textDim)
                Text("Clipboard sync", color = Palette.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 10.dp).weight(1f))
                Switch(
                    on, onToggle, modifier = Modifier.testTag("clipboard-switch"),
                    colors = SwitchDefaults.colors(checkedThumbColor = Palette.onAccent, checkedTrackColor = Palette.yellow, uncheckedThumbColor = Palette.textDim, uncheckedTrackColor = Color(0xFF1C1C1C), uncheckedBorderColor = Color(0xFF3A3A3A)),
                )
            }
            Text(
                if (on) "On. Copy on the PC, paste here. Text copied on the phone goes to the PC when you return to DeskDeck (Android lets apps read the clipboard only while open)."
                else "Off. Nothing is shared. Turn it on to copy on one device and paste on the other.",
                color = Palette.textDim, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp),
            )
            if (on) {
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier.clip(RoundedCornerShape(50)).background(if (connected) Palette.yellow else Color.White.copy(alpha = 0.06f))
                        .clickable(enabled = connected) { scope.launch { message = onSendNow() } }.padding(horizontal = 16.dp, vertical = 10.dp).testTag("clipboard-send"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.ArrowUpward, null, tint = if (connected) Palette.onAccent else Palette.textDim, modifier = Modifier.size(18.dp))
                    Text("Send phone clipboard to PC", color = if (connected) Palette.onAccent else Palette.textDim, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp))
                }
                message?.let { Text(it, color = Palette.textDim, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)) }
                if (!fromPc.isNullOrEmpty()) {
                    Text("LAST FROM PC", color = Palette.textDim, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
                    Text(
                        fromPc, color = Palette.text, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.05f)).padding(12.dp),
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) { TextButton(onClick = onClose) { Text("Close") } }
        }
    }
}

/** File transfer with the PC: a big + to pick files, progress with speed, and files received from the PC. */
@Composable
fun FilesSheet(
    transfers: List<Transfer>, blocker: String?, onSend: (List<com.deskdeck.app.net.OutgoingFile>) -> String?, onClear: () -> Unit, onClose: () -> Unit,
    controls: TransferControls = TransferControls.None, wifi: String? = null,
    speed: com.deskdeck.app.net.SpeedTestState = com.deskdeck.app.net.SpeedTestState(), onSpeedTest: (() -> String?)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val files = withContext(Dispatchers.IO) { uris.mapNotNull { UriFile.of(context, it) } }
            message = when {
                files.isEmpty() -> "Couldn't read those files."
                else -> onSend(files) ?: if (files.size < uris.size) "${uris.size - files.size} file(s) couldn't be read and were skipped." else null
            }
        }
    }
    Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color(0xFF050505))) {
            GlassBackground(LocalGlassQuality.current)
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp).testTag("files-sheet")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onClose) { Text("Back") }
                    Text("Files", color = Palette.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (transfers.any { !it.active }) TextButton(onClick = onClear) { Text("Clear finished") }
                }
                val add: @Composable (Modifier, Boolean) -> Unit = { am, small ->
                    Column(
                        am.clip(RoundedCornerShape(24.dp))
                            .background(if (blocker == null) Palette.yellow.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.03f))
                            .border(1.5.dp, if (blocker == null) Palette.yellow.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.10f), RoundedCornerShape(24.dp))
                            .clickable(enabled = blocker == null) { message = null; picker.launch(arrayOf("*/*")) }
                            .padding(if (small) 14.dp else 20.dp).testTag("files-add"),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) {
                        Box(Modifier.size(if (small) 48.dp else 72.dp).clip(CircleShape).background(if (blocker == null) Palette.yellow else Color.White.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
                            Icon(if (blocker == null) Icons.Rounded.Add else Icons.Rounded.WifiOff, "Send files", tint = if (blocker == null) Palette.onAccent else Palette.textDim, modifier = Modifier.size(if (small) 26.dp else 38.dp))
                        }
                        Text(if (blocker == null) "Send files to PC" else "Can't send right now", color = Palette.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = if (small) 8.dp else 14.dp))
                        Text(
                            blocker ?: if (small) "Any files. Saved in Downloads\\DeskDeck on the PC; files you drop on the PC window arrive here."
                            else "Photos, videos, PDFs, documents, anything. They're saved in Downloads\\DeskDeck on the PC. Files you drop on the PC window arrive here.",
                            color = Palette.textDim, fontSize = 13.sp, modifier = Modifier.padding(top = if (small) 4.dp else 6.dp),
                        )
                        message?.let { Text(it, color = Palette.yellow, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)) }
                    }
                }
                // Landscape: a shorter, side-by-side + button so the speed test fits under it.
                val addRow: @Composable (Modifier) -> Unit = { am ->
                    Row(
                        am.clip(RoundedCornerShape(24.dp))
                            .background(if (blocker == null) Palette.yellow.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.03f))
                            .border(1.5.dp, if (blocker == null) Palette.yellow.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.10f), RoundedCornerShape(24.dp))
                            .clickable(enabled = blocker == null) { message = null; picker.launch(arrayOf("*/*")) }
                            .padding(horizontal = 14.dp, vertical = 10.dp).testTag("files-add"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(46.dp).clip(CircleShape).background(if (blocker == null) Palette.yellow else Color.White.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
                            Icon(if (blocker == null) Icons.Rounded.Add else Icons.Rounded.WifiOff, "Send files", tint = if (blocker == null) Palette.onAccent else Palette.textDim, modifier = Modifier.size(26.dp))
                        }
                        Column(Modifier.padding(start = 14.dp)) {
                            Text(if (blocker == null) "Send files to PC" else "Can't send right now", color = Palette.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Text(blocker ?: "Saved in Downloads\\DeskDeck on the PC.", color = Palette.textDim, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                            message?.let { Text(it, color = Palette.yellow, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)) }
                        }
                    }
                }
                val list: @Composable (Modifier) -> Unit = { lm ->
                    Column(lm.glass(Palette.glass, RoundedCornerShape(24.dp), LocalGlassQuality.current).padding(16.dp)) {
                        Text("TRANSFERS", color = Palette.textDim, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        if (transfers.isEmpty()) {
                            Text("Nothing yet. Files from the PC are saved in Downloads/DeskDeck on this phone.", color = Palette.textDim, fontSize = 14.sp, modifier = Modifier.padding(top = 12.dp))
                        }
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            transfers.forEach { t -> TransferRow(t, controls, onOpen = { f -> openSavedFile(context, f)?.let { message = it } }) }
                        }
                    }
                }
                val test: @Composable (Modifier) -> Unit = { tm -> SpeedCard(wifi, speed, onSpeedTest, tm) }
                BoxWithConstraints(Modifier.fillMaxSize().padding(top = 8.dp)) {
                    if (maxWidth > maxHeight) {
                        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Column(Modifier.weight(0.42f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                addRow(Modifier.fillMaxWidth())
                                test(Modifier.weight(1f).fillMaxWidth())
                            }
                            list(Modifier.weight(0.58f).fillMaxHeight())
                        }
                    } else {
                        // Phone upright: the + card on top, then the speed test, then the transfers.
                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            add(Modifier.fillMaxWidth(), true)
                            test(Modifier.fillMaxWidth())
                            list(Modifier.weight(1f).fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
}

/** Pause, resume and stop for a transfer in the list (by its id). */
/**
 * The phone's Wi-Fi link and the speed test: measures the network alone (nothing is saved) with one and four
 * connections each way; transfers then use whichever was faster. Kept short so it fits beside the + card.
 */
@Composable
private fun SpeedCard(wifi: String?, speed: com.deskdeck.app.net.SpeedTestState, onRun: (() -> String?)?, modifier: Modifier) {
    var note by remember { mutableStateOf<String?>(null) }
    Column(modifier.glass(Palette.glass, RoundedCornerShape(20.dp), LocalGlassQuality.current).verticalScroll(rememberScrollState()).padding(start = 14.dp, end = 6.dp, bottom = 10.dp).testTag("speed-card")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Wifi, null, tint = Palette.green, modifier = Modifier.size(16.dp))
            Text("WI-FI SPEED", color = Palette.textDim, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.padding(start = 6.dp).weight(1f))
            if (onRun != null) {
                if (speed.running) Text("Testing…", color = Palette.yellow, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp))
                else TextButton(onClick = { note = onRun() }, modifier = Modifier.testTag("speed-test")) { Text(if (speed.result?.complete == true) "Test again" else "Test speed") }
            }
        }
        val dim = Modifier.padding(end = 8.dp)
        wifi?.let { Text(it.replace("\n", " · "), color = Palette.textDim, fontSize = 12.sp, modifier = dim.testTag("wifi-link")) }
        val r = speed.result
        when {
            speed.running -> Text(
                "${speed.step ?: ""}${if (speed.live > 0) " · " + mbps(speed.live) else ""}",
                color = Palette.text, fontSize = 13.sp, modifier = dim.padding(top = 4.dp),
            )
            r != null && r.complete -> {
                Text(
                    "Phone → PC ${mb(maxOf(r.up1, r.up4))} · PC → phone ${mb(maxOf(r.down1, r.down4))} MB/s",
                    color = Palette.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = dim.padding(top = 4.dp).testTag("speed-result"),
                )
                Text(
                    "Uses ${conn(r.upLanes)} to send, ${r.downLanes} to receive.",
                    color = Palette.textDim, fontSize = 12.sp, modifier = dim,
                )
                if (maxOf(r.up1, r.up4, r.down1, r.down4) < 20e6) Text(
                    "Under 20 MB/s: often 2.4 GHz Wi-Fi, a far router, or the PC on Wi-Fi.",
                    color = Palette.textDim, fontSize = 12.sp, modifier = dim.padding(top = 2.dp),
                )
            }
            speed.error == null -> Text(
                "Test once (about 20 s, nothing is saved) so transfers use the fastest setting for your Wi-Fi.",
                color = Palette.textDim, fontSize = 12.sp, modifier = dim.padding(top = 2.dp),
            )
        }
        (speed.error ?: note)?.let { Text(it, color = Palette.yellow, fontSize = 12.sp, modifier = dim.padding(top = 4.dp)) }
    }
}

private fun mb(bps: Double) = String.format(Locale.US, "%.1f", bps / 1e6)
private fun conn(n: Int) = if (n == 1) "1 connection" else "$n connections"
private fun mbps(bps: Double) = String.format(Locale.US, "%.1f MB/s (%d Mbps)", bps / 1e6, (bps * 8 / 1e6).toInt())

interface TransferControls {
    fun pause(id: String): Boolean
    fun resume(id: String): Boolean
    fun cancel(id: String): Boolean

    object None : TransferControls {
        override fun pause(id: String) = false
        override fun resume(id: String) = false
        override fun cancel(id: String) = false
    }
}

@Composable
private fun TransferRow(t: Transfer, controls: TransferControls, onOpen: (com.deskdeck.app.net.SavedFile) -> Unit) {
    val pct = if (t.total > 0) (t.bytes.toFloat() / t.total).coerceIn(0f, 1f) else if (t.state == TransferState.DONE) 1f else 0f
    val color = when (t.state) { TransferState.DONE -> Palette.green; TransferState.FAILED, TransferState.CANCELLED -> Palette.textDim; else -> Palette.yellow }
    Column(Modifier.fillMaxWidth().padding(top = 12.dp).testTag("transfer-${t.id}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                when (t.state) {
                    TransferState.DONE -> Icons.Rounded.CheckCircle
                    TransferState.FAILED -> Icons.Rounded.ErrorOutline
                    TransferState.CANCELLED -> Icons.Rounded.Block
                    TransferState.PAUSED -> Icons.Rounded.Pause
                    else -> if (t.incoming) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward
                },
                null, tint = color, modifier = Modifier.size(20.dp),
            )
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(
                    (if (t.count > 1) "${t.name} (${(t.index + 1).coerceAtMost(t.count)} of ${t.count})" else t.name),
                    color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                val line = when (t.state) {
                    TransferState.RUNNING -> t.detail ?: listOf("${size(t.bytes)} of ${size(t.total)}", speed(t.bytesPerSec), eta(t)).filter { it.isNotEmpty() }.joinToString(" · ")
                    TransferState.PAUSED -> "${t.detail ?: "Paused"} · ${size(t.bytes)} of ${size(t.total)}"
                    TransferState.DONE -> listOf(t.detail ?: "Done", size(t.total), speed(t.bytesPerSec)).filter { it.isNotEmpty() }.joinToString(" · ")
                    TransferState.FAILED -> t.detail ?: "Failed"
                    TransferState.CANCELLED -> t.detail ?: "Cancelled"
                }
                Text((if (t.incoming) "From PC · " else "To PC · ") + line, color = Palette.textDim, fontSize = 12.sp, maxLines = 2)
            }
            if (t.active) {
                if (t.detail == null || t.state == TransferState.PAUSED) {
                    val paused = t.state == TransferState.PAUSED
                    IconButton(onClick = { if (paused) controls.resume(t.id) else controls.pause(t.id) }, modifier = Modifier.size(40.dp).testTag("transfer-pause-${t.id}")) {
                        Icon(if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, if (paused) "Resume" else "Pause", tint = Palette.yellow)
                    }
                }
                IconButton(onClick = { controls.cancel(t.id) }, modifier = Modifier.size(40.dp).testTag("transfer-cancel-${t.id}")) {
                    Icon(Icons.Rounded.Close, "Stop", tint = Palette.textDim)
                }
            }
        }
        Box(Modifier.padding(start = 30.dp, top = 6.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = 0.08f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(pct).background(color))
        }
        if (t.incoming && t.saved.isNotEmpty()) {
            Row(Modifier.padding(start = 30.dp, top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                t.saved.take(3).forEach { f ->
                    Text(
                        "Open ${f.name}", color = Palette.yellow, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.06f)).clickable { onOpen(f) }.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
}

private fun size(b: Long): String {
    var v = b.toDouble(); var i = 0
    val u = listOf("B", "KB", "MB", "GB", "TB")
    while (v >= 1024 && i < u.size - 1) { v /= 1024; i++ }
    return if (i == 0) "$b B" else String.format(Locale.US, if (v < 10) "%.1f %s" else "%.0f %s", v, u[i])
}

/** "48.2 MB/s (386 Mbps)": megabytes per second first, network-style bits per second after. */
internal fun speed(bps: Double): String = when {
    bps <= 0 -> ""
    else -> String.format(Locale.US, if (bps >= 100e6) "%.0f MB/s" else "%.1f MB/s", bps / 1e6) + " (" +
        (if (bps * 8 >= 1e9) String.format(Locale.US, "%.2f Gbps", bps * 8 / 1e9) else String.format(Locale.US, "%.0f Mbps", bps * 8 / 1e6)) + ")"
}

private fun eta(t: Transfer): String {
    if (t.bytesPerSec <= 0 || t.total <= t.bytes) return ""
    val s = ((t.total - t.bytes) / t.bytesPerSec).toLong()
    return when {
        s < 5 -> "almost done"
        s < 60 -> "${s}s left"
        s < 3600 -> "${s / 60}m ${s % 60}s left"
        else -> "${s / 3600}h ${(s % 3600) / 60}m left"
    }
}
