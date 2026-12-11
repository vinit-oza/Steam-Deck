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
)

interface PairingStore {
    fun load(): PairedPc?
    fun save(pc: PairedPc)
    fun clear()
    fun rememberWorkingHost(host: String)
}

