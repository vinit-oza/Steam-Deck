package com.deskdeck.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.deskdeck.app.DeskDeckApp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.deskdeck.app.net.ConnectionManager
import com.deskdeck.app.net.Transport
import com.deskdeck.app.data.PairedPc
import androidx.compose.foundation.clickable
import com.deskdeck.app.net.PairingPayload
import com.deskdeck.app.net.PcStatus
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** Pairing, connection status, and forgetting the PC. */
@Composable
fun PcPanel(connection: ConnectionManager, status: PcStatus, requestLocalNetwork: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf(PairingPayload.DEFAULT_PORT.toString()) }
    var code by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var confirmForget by remember { mutableStateOf(false) }
    val paired = connection.pairedPc()
    val busy = status is PcStatus.Pairing

    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) scanning = true else message = false to "Camera access was refused. You can type the address and code instead."
    }

    var pendingPair by remember { mutableStateOf<PairingPayload?>(null) }
    var showSettingsHint by remember { mutableStateOf(false) }

    fun doPair(payload: PairingPayload) {
        message = null
        showSettingsHint = false
        scope.launch {
            val r = connection.pair(payload)
            message = r.fold({ true to "Paired with $it." }, { false to (it.message ?: "Pairing failed") })
            if (r.isSuccess) code = ""
        }
    }

    // Android 17+: ask for local network access right when it's needed, then continue pairing.
    val localNetworkPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val p = pendingPair
        pendingPair = null
        // Without the permission, pairing can still work over a USB cable, so try anyway.
        if (p != null) doPair(p)
        if (!granted) showSettingsHint = true
    }

    fun pair(payload: PairingPayload) {
        if (connection.hasLocalNetworkAccess() || Build.VERSION.SDK_INT < DeskDeckApp.LOCAL_NETWORK_SDK) {
            doPair(payload)
        } else {
            pendingPair = payload
            localNetworkPermission.launch(DeskDeckApp.LOCAL_NETWORK_PERMISSION)
        }
    }

    fun openAppSettings() {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color(0xFF0A0A0A)) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onClose) { Text("Back") }
                    Text("Windows PC", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                    val (dot, line) = statusLine(status)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.glass(dot, RoundedCornerShape(16.dp), LocalGlassQuality.current, 0.5f).fillMaxWidth().padding(14.dp)) {
                        Column {
                            Text(line, color = Palette.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("panel-status"))
                            val detail = when (status) {
                                is PcStatus.Connected -> when (status.transport) {
                                    Transport.WIFI -> "Over Wi-Fi at ${status.host}."
                                    Transport.USB -> "Over the USB cable."
                                    Transport.BLUETOOTH -> "Over Bluetooth."
                                } + " PC tiles are available. A tap shows \"sent\" when Windows accepted it; the app on the PC decides what happens next."
                                is PcStatus.Disconnected -> status.reason + if (status.retryAtMs != Long.MAX_VALUE) ". Retrying automatically." else ""
                                is PcStatus.Error -> status.reason
                                is PcStatus.Connecting -> "Trying the PC's saved address."
                                is PcStatus.Pairing -> "Checking the code with the PC."
                                PcStatus.NotPaired -> "Phone tiles work without a PC. Pair to use PC tiles."
                            }
                            Text(detail, color = Palette.textDim, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row {
                        if (status is PcStatus.Error && status.needsPermission) {
                            Button(onClick = requestLocalNetwork) { Text("Allow local network") }
                            Spacer(Modifier.width(8.dp))
                        }
                        if (paired != null && (status is PcStatus.Disconnected || status is PcStatus.Error)) {
                            OutlinedButton(onClick = { connection.retryNow() }) { Text("Retry now") }
                        }
                    }

                    if (paired != null) {
                        Section2("Paired PC")
                        Text(paired.pcName, color = Palette.text, fontSize = 18.sp)
                        Text("Paired ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(paired.pairedAtMs))}", color = Palette.textDim, fontSize = 14.sp)
                        Text("Address: ${paired.hosts.joinToString(", ")}  Port: ${paired.port}", color = Palette.textDim, fontSize = 14.sp)
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(onClick = { confirmForget = true }, modifier = Modifier.testTag("forget-pc")) { Text("Forget this PC") }
                        ConnectionOptions(paired, connection, onMessage = { message = it })
                        Section2("Pair a different PC")
                        Text("Pairing again replaces the PC above.", color = Palette.textDim, fontSize = 14.sp)
                    } else {
                        Section2("Pair with your PC")
                        Text("1. On Windows, open DeskDeck Companion and click Start pairing.\n2. Scan the QR code, or type the address and code it shows.", color = Palette.textDim, fontSize = 14.sp)
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(enabled = !busy, onClick = {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) scanning = true
                        else cameraPermission.launch(Manifest.permission.CAMERA)
                    }) { Text("Scan QR code") }
                    Spacer(Modifier.height(12.dp))
                    Text("Or type it in", color = Palette.textDim, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    OutlinedTextField(host, { host = it.trim() }, label = { Text("PC address, such as 192.168.1.20") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth().testTag("host-field"))
                    OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, label = { Text("Port") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(code, { code = it.take(14) }, label = { Text("Pairing code (XXXXX-XXXXX)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters), modifier = Modifier.fillMaxWidth().testTag("code-field"))
                    Spacer(Modifier.height(8.dp))
                    Button(enabled = !busy, modifier = Modifier.testTag("pair-button"), onClick = {
                        PairingPayload.manual(host, port, code).fold(::pair) { message = false to (it.message ?: "Check the details") }
                    }) { Text(if (busy) "Pairing…" else "Pair") }
                    message?.let { (ok, text) ->
                        Text(text, color = if (ok) Palette.ok else Palette.bad, fontSize = 15.sp, modifier = Modifier.padding(top = 10.dp).testTag("pair-message"))
                    }
                    if (showSettingsHint || (status is PcStatus.Error && status.needsPermission)) {
                        OutlinedButton(onClick = ::openAppSettings, modifier = Modifier.padding(top = 8.dp)) { Text("Open settings") }
                    }
                    Spacer(Modifier.height(32.dp))
                }
            }
        }
    }

    if (scanning) {
        QrScannerDialog(
            onDismiss = { scanning = false },
            onResult = { text ->
                scanning = false
                PairingPayload.fromQr(text).fold(::pair) { message = false to (it.message ?: "Unreadable QR code") }
            },
        )
    }
    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text("Forget ${paired?.pcName ?: "this PC"}?") },
            text = { Text("The pairing key is deleted from this phone. If the PC is connected it also removes this phone; otherwise revoke it in DeskDeck Companion, Paired phones.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmForget = false
                    scope.launch {
                        val told = connection.forget()
                        message = true to if (told) "Forgotten on both the phone and the PC." else "Forgotten on this phone. The PC wasn't reachable, so revoke this phone in DeskDeck Companion too."
                    }
                }) { Text("Forget") }
            },
            dismissButton = { TextButton(onClick = { confirmForget = false }) { Text("Cancel") } },
        )
    }
}

/**
 * How the phone reaches the PC. It tries the USB cable first, then Wi-Fi, then Bluetooth,
 * and uses the first that answers. All three carry the same encrypted, paired connection.
 */
@Composable
private fun ConnectionOptions(paired: PairedPc, connection: ConnectionManager, onMessage: (Pair<Boolean, String>) -> Unit) {
    val context = LocalContext.current
    val bt = (context.applicationContext as DeskDeckApp).bluetooth
    var picking by remember { mutableStateOf(false) }
    var btAddress by remember { mutableStateOf(paired.btAddress) }
    var btName by remember { mutableStateOf(paired.btName) }
    val btPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) picking = true else onMessage(false to "Bluetooth needs the Nearby devices permission. You can allow it in Settings, Apps, DeskDeck, Permissions.")
    }

    Section2("Ways to connect")
    Text("DeskDeck tries these in order and uses the first that works. Each one uses the same pairing and encryption.", color = Palette.textDim, fontSize = 14.sp)
    OptionCard("1. USB cable", "Works without Wi-Fi. On the phone, turn on Developer options, then USB debugging, and plug it into the PC. On the PC, open DeskDeck Companion, Settings, and turn on USB cable (it needs Android platform-tools, adb). Then allow the prompt on the phone.")
    OptionCard("2. Wi-Fi", "Uses ${paired.hosts.joinToString(", ").ifBlank { "the address from pairing" }} on port ${paired.port}. Both devices must be on the same network.")
    OptionCard(
        "3. Bluetooth",
        when {
            !bt.isSupported -> "This phone has no Bluetooth."
            btAddress != null -> "Using ${btName ?: btAddress}. Turn on Bluetooth in DeskDeck Companion, Settings. Slower than Wi-Fi, but works when Wi-Fi is down."
            else -> "First pair the PC in Android's Bluetooth settings, then turn on Bluetooth in DeskDeck Companion, Settings, and choose the PC here."
        },
    ) {
        if (bt.isSupported) Row {
            OutlinedButton(onClick = {
                if (bt.hasPermission()) picking = true
                else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) btPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
            }, modifier = Modifier.testTag("choose-bt")) { Text(if (btAddress == null) "Choose PC…" else "Change…") }
            if (btAddress != null) {
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { connection.setBluetooth(null, null); btAddress = null; btName = null }) { Text("Turn off") }
            }
        }
    }

    if (picking) {
        val devices = remember { bt.bondedDevices() }
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Choose your PC") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (!bt.isOn) Text("Bluetooth is off on this phone.", color = Palette.warn, fontSize = 14.sp)
                    if (devices.isEmpty()) Text("No paired Bluetooth devices. Pair the PC in Android's Bluetooth settings first.", fontSize = 14.sp)
                    devices.forEach { d ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                connection.setBluetooth(d.address, d.name)
                                btAddress = d.address; btName = d.name; picking = false
                                onMessage(true to "Bluetooth set to ${d.name}.")
                            }.padding(vertical = 10.dp),
                        ) {
                            Column {
                                Text(d.name, fontSize = 16.sp)
                                Text(if (d.isComputer) "Computer" else d.address, fontSize = 12.sp, color = Palette.textDim)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("Close") } },
        )
    }
}

@Composable
private fun OptionCard(title: String, body: String, actions: @Composable () -> Unit = {}) {
    Column(
        Modifier.padding(top = 10.dp).fillMaxWidth().glass(Palette.neutral, RoundedCornerShape(14.dp), LocalGlassQuality.current, 0.35f).padding(12.dp),
    ) {
        Text(title, color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(body, color = Palette.textDim, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
        actions()
    }
}

@Composable
private fun Section2(title: String) {
    Text(title, color = Palette.textDim, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 22.dp, bottom = 6.dp))
}
