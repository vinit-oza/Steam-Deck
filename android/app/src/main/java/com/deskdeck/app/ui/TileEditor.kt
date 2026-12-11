package com.deskdeck.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.drawable.toBitmap
import com.deskdeck.app.actions.InstalledApps
import com.deskdeck.app.actions.LaunchableApp
import com.deskdeck.app.model.Hotkeys
import com.deskdeck.app.model.LinkRules
import com.deskdeck.app.model.MediaKey
import com.deskdeck.app.model.OpenLink
import com.deskdeck.app.model.OpenPhoneApp
import com.deskdeck.app.model.PcHotkey
import com.deskdeck.app.model.PcLaunchApp
import com.deskdeck.app.model.PcMedia
import com.deskdeck.app.model.PcMicToggle
import com.deskdeck.app.model.PcOpenUrl
import com.deskdeck.app.model.Tile
import com.deskdeck.app.model.TileAction
import com.deskdeck.app.model.TileColor
import com.deskdeck.app.net.PcStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Kind(val label: String) {
    NONE("Nothing"), PHONE_APP("Phone app"), PHONE_LINK("Phone link"), PC_HOTKEY("PC shortcut"), PC_WEB("PC website"),
    PC_APP("PC app"), PC_MEDIA("PC media"), PC_MIC("PC mic mute")
}

private fun kindOf(a: TileAction?) = when (a) {
    null -> Kind.NONE
    is OpenPhoneApp -> Kind.PHONE_APP
    is OpenLink -> Kind.PHONE_LINK
    is PcHotkey -> Kind.PC_HOTKEY
    is PcLaunchApp -> Kind.PC_APP
    is PcMedia -> Kind.PC_MEDIA
    is PcOpenUrl -> Kind.PC_WEB
    is PcMicToggle -> Kind.PC_MIC
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TileEditor(tile: Tile, index: Int, tileCount: Int, status: PcStatus, onDismiss: () -> Unit, onSave: (Int, Tile) -> Unit) {
    var label by remember { mutableStateOf(tile.label) }
    var icon by remember { mutableStateOf(tile.icon) }
    var color by remember { mutableStateOf(tile.color) }
    var position by remember { mutableStateOf(index) }
    var kind by remember { mutableStateOf(kindOf(tile.action)) }
    var phoneApp by remember { mutableStateOf(tile.action as? OpenPhoneApp) }
    var link by remember { mutableStateOf((tile.action as? OpenLink)?.uri ?: "") }
    var webUrl by remember { mutableStateOf((tile.action as? PcOpenUrl)?.url ?: "") }
    val initialCombo = (tile.action as? PcHotkey)?.combo?.let { Hotkeys.parse(it) as? Hotkeys.Result.Ok }
    var mods by remember { mutableStateOf(initialCombo?.modifiers ?: setOf("Ctrl")) }
    var key by remember { mutableStateOf(initialCombo?.key ?: "") }
    var pcApp by remember { mutableStateOf(tile.action as? PcLaunchApp) }
    var media by remember { mutableStateOf((tile.action as? PcMedia)?.key ?: MediaKey.PLAY_PAUSE) }
    var pickingApp by remember { mutableStateOf(false) }

    val comboResult = Hotkeys.parse(Hotkeys.build(mods, key.trim()).takeIf { key.isNotBlank() } ?: "")
    val linkResult = LinkRules.check(link)
    val webResult = LinkRules.checkWeb(webUrl)
    val action: TileAction? = when (kind) {
        Kind.NONE -> null
        Kind.PHONE_APP -> phoneApp
        Kind.PHONE_LINK -> (linkResult as? LinkRules.Result.Ok)?.let { OpenLink(it.uri) }
        Kind.PC_HOTKEY -> (comboResult as? Hotkeys.Result.Ok)?.let { PcHotkey(it.canonical) }
        Kind.PC_APP -> pcApp
        Kind.PC_MEDIA -> PcMedia(media)
        Kind.PC_WEB -> (webResult as? LinkRules.Result.Ok)?.let { PcOpenUrl(it.uri) }
        Kind.PC_MIC -> PcMicToggle()
    }
    val problem: String? = when (kind) {
        Kind.NONE -> null
        Kind.PHONE_APP -> if (phoneApp == null) "Choose an app" else null
        Kind.PHONE_LINK -> (linkResult as? LinkRules.Result.Invalid)?.message
        Kind.PC_HOTKEY -> if (key.isBlank()) "Type the main key" else (comboResult as? Hotkeys.Result.Invalid)?.message
        Kind.PC_APP -> if (pcApp == null) "Choose an app from your PC" else null
        Kind.PC_MEDIA -> null
        Kind.PC_WEB -> (webResult as? LinkRules.Result.Invalid)?.message
        Kind.PC_MIC -> null
    }
    fun suggestedLabel(): String = when (val a = action) {
        is OpenPhoneApp -> a.appLabel
        is OpenLink -> a.uri.substringAfter("://").substringBefore('/').take(24)
        is PcHotkey -> a.combo
        is PcLaunchApp -> a.appName
        is PcMedia -> a.key.label
        is PcOpenUrl -> a.url.substringAfter("://").removePrefix("www.").substringBefore('/').substringBeforeLast('.').replaceFirstChar { it.uppercase() }.take(24)
        is PcMicToggle -> "Mute PC mic"
        null -> ""
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color(0xFF0D1526)) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Text("Tile ${index + 1}", Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                    Button(
                        enabled = problem == null,
                        modifier = Modifier.testTag("editor-save"),
                        onClick = {
                            val finalLabel = if (action == null) "" else label.trim().ifBlank { suggestedLabel() }
                            onSave(position, Tile(tile.id, finalLabel.take(40), icon, color, action))
                        },
                    ) { Text("Save") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                    Section("What it does")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Kind.entries.forEach { k ->
                            FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k.label) }, modifier = Modifier.testTag("kind-${k.name}"))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    when (kind) {
                        Kind.NONE -> Hint("This tile will be empty.")
                        Kind.PHONE_APP -> {
                            Hint("Opens an app on this phone. Works without the PC.")
                            OutlinedButton(onClick = { pickingApp = true }, modifier = Modifier.testTag("choose-phone-app")) {
                                Text(phoneApp?.let { "App: ${it.appLabel}" } ?: "Choose app…")
                            }
                        }
                        Kind.PHONE_LINK -> {
                            Hint("Opens a web page or app link on this phone, such as https://…, mailto:, tel:, geo: or an app's own link.")
                            OutlinedTextField(link, { link = it }, label = { Text("Link") }, singleLine = true, isError = link.isNotBlank() && problem != null,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth().testTag("link-field"))
                        }
                        Kind.PC_HOTKEY -> {
                            Hint("Presses your own key combination on the PC. It goes to whichever Windows app is active.")
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Hotkeys.modifierOrder.forEach { m ->
                                    FilterChip(selected = m in mods, onClick = { mods = if (m in mods) mods - m else mods + m }, label = { Text(m) }, modifier = Modifier.testTag("mod-$m"))
                                }
                            }
                            OutlinedTextField(
                                key, { key = it.take(16) }, label = { Text("Main key (M, F5, Space, Left, Delete…)") }, singleLine = true,
                                isError = key.isNotBlank() && problem != null,
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                                modifier = Modifier.fillMaxWidth().testTag("key-field"),
                            )
                            val preview = (comboResult as? Hotkeys.Result.Ok)?.canonical
                            Text(preview?.let { "Will send: $it" } ?: (problem ?: ""), color = if (preview != null) Palette.ok else Palette.bad, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
                        }
                        Kind.PC_APP -> {
                            Hint("Starts an app on the PC. For safety, only apps you add in DeskDeck Companion (Apps tab) can be chosen.")
                            val apps = (status as? PcStatus.Connected)?.apps
                            when {
                                apps == null -> Hint("Connect to your PC to see its allowed apps." + (pcApp?.let { " Current: ${it.appName}" } ?: ""))
                                apps.isEmpty() -> Hint("No apps allowed yet. On the PC, open DeskDeck Companion, Apps tab, Add app.")
                                else -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    apps.forEach { a -> FilterChip(selected = pcApp?.appId == a.id, onClick = { pcApp = PcLaunchApp(a.id, a.name) }, label = { Text(a.name) }) }
                                }
                            }
                        }
                        Kind.PC_WEB -> {
                            Hint("Opens a website in the PC's default browser, for example www.youtube.com. Only http and https addresses.")
                            OutlinedTextField(webUrl, { webUrl = it.trim() }, label = { Text("Website, such as www.youtube.com") }, singleLine = true,
                                isError = webUrl.isNotBlank() && problem != null,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth().testTag("web-field"))
                            (webResult as? LinkRules.Result.Ok)?.let { Text("Will open: ${it.uri}", color = Palette.ok, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp)) }
                        }
                        Kind.PC_MIC -> Hint("Mutes or unmutes your PC's default microphone for every app (Teams, Zoom, Discord, browser). " +
                            "The phone shows the state Windows reports afterwards.")
                        Kind.PC_MEDIA -> {
                            Hint("Sends a media key to Windows. Whatever app is playing decides what happens.")
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                MediaKey.entries.forEach { m -> FilterChip(selected = media == m, onClick = { media = m }, label = { Text(m.label) }) }
                            }
                        }
                    }

                    if (kind != Kind.NONE) {
                        Section("Name")
                        OutlinedTextField(label, { label = it.take(40) }, placeholder = { Text(suggestedLabel().ifBlank { "Tile name" }) }, singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("label-field"))
                        Section("Icon")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            TileIcons.all.forEach { (k, v) ->
                                Box(
                                    Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                                        .background(if (k == icon) Color(color.argb).copy(alpha = 0.5f) else Color.White.copy(alpha = 0.06f))
                                        .clickable { icon = k },
                                    contentAlignment = Alignment.Center,
                                ) { Icon(v, contentDescription = k, tint = Palette.text) }
                            }
                        }
                        Section("Colour")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            TileColor.entries.forEach { c ->
                                Box(
                                    Modifier.size(38.dp).clip(CircleShape).background(Color(c.argb))
                                        .then(if (c == color) Modifier.border(3.dp, Color.White, CircleShape) else Modifier)
                                        .clickable { color = c },
                                )
                            }
                        }
                    }

                    Section("Position")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { position = (position - 1).coerceAtLeast(0) }, enabled = position > 0) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Move earlier") }
                        Text("${position + 1} of $tileCount", color = Palette.text)
                        IconButton(onClick = { position = (position + 1).coerceAtMost(tileCount - 1) }, enabled = position < tileCount - 1) { Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Move later") }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { onSave(position, Tile(tile.id)) }, modifier = Modifier.testTag("editor-clear")) { Text("Clear this tile") }
                    Spacer(Modifier.height(32.dp))
                }
            }
        }
    }

    if (pickingApp) {
        AppPicker(onDismiss = { pickingApp = false }, onPick = { app ->
            phoneApp = OpenPhoneApp(app.packageName, app.label)
            pickingApp = false
        })
    }
}

@Composable
private fun Section(title: String) {
    Text(title, color = Palette.textDim, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 18.dp, bottom = 6.dp))
}

@Composable
private fun Hint(text: String) {
    Text(text, color = Palette.textDim, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp))
}

@Composable
fun AppPicker(onDismiss: () -> Unit, onPick: (LaunchableApp) -> Unit) {
    val context = LocalContext.current
    val apps by produceState<List<LaunchableApp>?>(null) { value = withContext(Dispatchers.IO) { InstalledApps.list(context) } }
    var query by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color(0xFF0D1526)) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text("Back") }
                    Text("Choose a phone app", fontSize = 18.sp, color = Palette.text)
                }
                OutlinedTextField(query, { query = it }, label = { Text("Search") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                val list = apps
                if (list == null) {
                    Hint("Loading apps…")
                } else {
                    val filtered = list.filter { query.isBlank() || it.label.contains(query, true) }
                    LazyColumn(Modifier.weight(1f).testTag("app-list")) {
                        items(filtered, key = { it.packageName }) { app ->
                            Row(Modifier.fillMaxWidth().clickable { onPick(app) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                AppIcon(app.packageName)
                                Text(app.label, color = Palette.text, fontSize = 16.sp, modifier = Modifier.padding(start = 12.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppIcon(packageName: String) {
    val context = LocalContext.current
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, packageName) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(packageName).toBitmap(96, 96).asImageBitmap() }.getOrNull()
        }
    }
    Box(Modifier.size(36.dp)) {
        bmp?.let { androidx.compose.foundation.Image(it, contentDescription = null, modifier = Modifier.size(36.dp)) }
    }
}
