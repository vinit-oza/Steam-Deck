package com.deskdeck.app.data

// Plain Kotlin (no Android types) so the connection code can also be tested on a desktop JVM.

data class PairedPc(
    val pcId: String,
    val pcName: String,
    val hosts: List<String>,
    val port: Int,
    val deviceId: String,
    val psk: ByteArray,
    val pairedAtMs: Long,
    /** Bluetooth address of the PC, if the user chose it as a fallback link. */
    val btAddress: String? = null,
    val btName: String? = null,
)

interface PairingStore {
    fun load(): PairedPc?
    fun save(pc: PairedPc)
    fun clear()
    fun rememberWorkingHost(host: String)
    /** Sets (or clears, with null) the PC's Bluetooth address. */
    fun setBluetooth(address: String?, name: String?)
}

