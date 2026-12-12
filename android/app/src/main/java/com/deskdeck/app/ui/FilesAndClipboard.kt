package com.deskdeck.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.Icon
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
fun FilesSheet(transfers: List<Transfer>, blocker: String?, onSend: (List<com.deskdeck.app.net.OutgoingFile>) -> String?, onClear: () -> Unit, onClose: () -> Unit) {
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
                    if (transfers.any { it.state != TransferState.RUNNING }) TextButton(onClick = onClear) { Text("Clear finished") }
                }
                Row(Modifier.fillMaxSize().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    // The + card
                    Column(
                        Modifier.weight(0.42f).fillMaxHeight().clip(RoundedCornerShape(24.dp))
                            .background(if (blocker == null) Palette.yellow.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.03f))
                            .border(1.5.dp, if (blocker == null) Palette.yellow.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.10f), RoundedCornerShape(24.dp))
                            .clickable(enabled = blocker == null) { message = null; picker.launch(arrayOf("*/*")) }
                            .padding(20.dp).testTag("files-add"),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) {
                        Box(Modifier.size(72.dp).clip(CircleShape).background(if (blocker == null) Palette.yellow else Color.White.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
                            Icon(if (blocker == null) Icons.Rounded.Add else Icons.Rounded.WifiOff, "Send files", tint = if (blocker == null) Palette.onAccent else Palette.textDim, modifier = Modifier.size(38.dp))
                        }
                        Text(if (blocker == null) "Send files to PC" else "Can't send right now", color = Palette.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp))
                        Text(
                            blocker ?: "Photos, videos, PDFs, documents, anything. They're saved in Downloads\\DeskDeck on the PC. Files you drop on the PC window arrive here.",
                            color = Palette.textDim, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp),
                        )
                        message?.let { Text(it, color = Palette.yellow, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)) }
                    }
                    // Transfers
                    Column(Modifier.weight(0.58f).fillMaxHeight().glass(Palette.glass, RoundedCornerShape(24.dp), LocalGlassQuality.current).padding(16.dp)) {
                        Text("TRANSFERS", color = Palette.textDim, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        if (transfers.isEmpty()) {
                            Text("Nothing yet. Files from the PC are saved in Downloads/DeskDeck on this phone.", color = Palette.textDim, fontSize = 14.sp, modifier = Modifier.padding(top = 12.dp))
                        }
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            transfers.forEach { t -> TransferRow(t, onOpen = { f -> openSavedFile(context, f)?.let { message = it } }) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TransferRow(t: Transfer, onOpen: (com.deskdeck.app.net.SavedFile) -> Unit) {
    val pct = if (t.total > 0) (t.bytes.toFloat() / t.total).coerceIn(0f, 1f) else if (t.state == TransferState.DONE) 1f else 0f
    val color = when (t.state) { TransferState.DONE -> Palette.green; TransferState.FAILED -> Palette.textDim; else -> Palette.yellow }
    Column(Modifier.fillMaxWidth().padding(top = 12.dp).testTag("transfer-${t.id}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                when (t.state) { TransferState.DONE -> Icons.Rounded.CheckCircle; TransferState.FAILED -> Icons.Rounded.ErrorOutline; else -> if (t.incoming) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward },
                null, tint = color, modifier = Modifier.size(20.dp),
            )
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(
                    (if (t.count > 1) "${t.name} (${(t.index + 1).coerceAtMost(t.count)} of ${t.count})" else t.name),
                    color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                val line = when (t.state) {
                    TransferState.RUNNING -> t.detail ?: "${size(t.bytes)} of ${size(t.total)} · ${speed(t.bytesPerSec)}"
                    TransferState.DONE -> "${t.detail ?: "Done"} · ${size(t.total)} · ${speed(t.bytesPerSec)}"
                    TransferState.FAILED -> t.detail ?: "Failed"
                }
                Text((if (t.incoming) "From PC · " else "To PC · ") + line, color = Palette.textDim, fontSize = 12.sp, maxLines = 2)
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

private fun speed(bps: Double): String = when {
    bps <= 0 -> ""
    bps * 8 >= 1e9 -> String.format(Locale.US, "%.2f Gbps", bps * 8 / 1e9)
    else -> String.format(Locale.US, "%.0f Mbps", bps * 8 / 1e6)
}
