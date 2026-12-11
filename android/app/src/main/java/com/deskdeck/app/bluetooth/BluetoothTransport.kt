package com.deskdeck.app.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.deskdeck.app.net.Link
import com.deskdeck.app.net.Transport
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

data class BtDevice(val address: String, val name: String, val isComputer: Boolean)

/**
 * Bluetooth Classic (RFCOMM) link to DeskDeck Companion. It carries the same encrypted,
 * authenticated protocol as Wi-Fi; Bluetooth pairing alone never grants access.
 */
class BluetoothTransport(private val context: Context) {
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    val isSupported get() = adapter != null
    val isOn get() = runCatching { adapter?.isEnabled == true }.getOrDefault(false)

    fun hasPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /** Devices already paired in Android's Bluetooth settings, computers first. */
    @SuppressLint("MissingPermission")
    fun bondedDevices(): List<BtDevice> {
        if (!hasPermission()) return emptyList()
        val devices = runCatching { adapter?.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        return devices.map { d ->
            val computer = runCatching { d.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.COMPUTER }.getOrDefault(false)
            BtDevice(d.address, runCatching { d.name }.getOrNull() ?: d.address, computer)
        }.sortedWith(compareByDescending<BtDevice> { it.isComputer }.thenBy { it.name.lowercase() })
    }

    /** Opens the link; blocks for up to ~12 s while Android connects. */
    @SuppressLint("MissingPermission")
    fun open(address: String): Link {
        if (!hasPermission()) throw IOException("Allow Nearby devices so DeskDeck can use Bluetooth")
        val a = adapter ?: throw IOException("This phone has no Bluetooth")
        if (!isOn) throw IOException("Bluetooth is off")
        val device = try { a.getRemoteDevice(address) } catch (e: IllegalArgumentException) { throw IOException("Bad Bluetooth address") }
        val socket = device.createRfcommSocketToServiceRecord(SERVICE_UUID)
        try {
            socket.connect()
        } catch (e: IOException) {
            runCatching { socket.close() }
            throw IOException("The PC didn't accept Bluetooth. Is Bluetooth on in DeskDeck Companion?", e)
        }
        return BtLink(socket)
    }

    private class BtLink(private val socket: BluetoothSocket) : Link {
        override val input: InputStream = socket.inputStream
        override val output: OutputStream = socket.outputStream
        override val transport = Transport.BLUETOOTH
        override val supportsReadTimeout get() = false
        override fun setReadTimeout(ms: Int) = Unit // the session's ping watchdog closes a silent link
        override fun close() = socket.close()
    }

    companion object {
        /** Must match BluetoothBridge.ServiceId in DeskDeck Companion. */
        val SERVICE_UUID: UUID = UUID.fromString("6f1d6e1a-3c2b-4f4e-9d7a-5b1e0c9a7d42")
    }
}
