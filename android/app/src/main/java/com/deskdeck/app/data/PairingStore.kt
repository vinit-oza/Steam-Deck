package com.deskdeck.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts small secrets. On devices this uses a non-exportable Android Keystore key. */
interface SecretBox {
    fun seal(plain: ByteArray): ByteArray
    fun open(sealed: ByteArray): ByteArray
}

class KeystoreSecretBox(private val alias: String = "deskdeck.pairing.v1") : SecretBox {
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    override fun seal(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        return c.iv + c.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, 12))
        return c.doFinal(sealed, 12, sealed.size - 12)
    }

    fun deleteKey() {
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias) }
    }
}

/**
 * Stores the paired PC. The pairing secret is kept only in Keystore-encrypted form.
 * App backup is disabled in the manifest so it never leaves the phone.
 */
class SharedPrefsPairingStore(context: Context, private val box: SecretBox) : PairingStore {
    private val prefs = context.getSharedPreferences("pc_pairing", Context.MODE_PRIVATE)

    override fun load(): PairedPc? {
        val sealed = prefs.getString("psk", null) ?: return null
        val psk = try {
            box.open(Base64.decode(sealed, Base64.NO_WRAP))
        } catch (e: Exception) {
            return null // key lost (e.g. lock screen reset): user must pair again
        }
        return PairedPc(
            pcId = prefs.getString("pcId", "")!!,
            pcName = prefs.getString("pcName", "PC")!!,
            hosts = prefs.getString("hosts", "")!!.split(',').filter { it.isNotBlank() },
            port = prefs.getInt("port", 47821),
            deviceId = prefs.getString("deviceId", "")!!,
            psk = psk,
            pairedAtMs = prefs.getLong("pairedAt", 0),
            btAddress = prefs.getString("btAddress", null),
            btName = prefs.getString("btName", null),
        )
    }

    override fun save(pc: PairedPc) {
        prefs.edit()
            .putString("pcId", pc.pcId)
            .putString("pcName", pc.pcName)
            .putString("hosts", pc.hosts.joinToString(","))
            .putInt("port", pc.port)
            .putString("deviceId", pc.deviceId)
            .putString("psk", Base64.encodeToString(box.seal(pc.psk), Base64.NO_WRAP))
            .putLong("pairedAt", pc.pairedAtMs)
            .putString("btAddress", pc.btAddress)
            .putString("btName", pc.btName)
            .commit()
    }

    override fun clear() {
        prefs.edit().clear().commit()
        (box as? KeystoreSecretBox)?.deleteKey()
    }

    override fun rememberWorkingHost(host: String) {
        val hosts = prefs.getString("hosts", "")!!.split(',').filter { it.isNotBlank() }
        if (hosts.firstOrNull() == host) return
        prefs.edit().putString("hosts", (listOf(host) + hosts.filter { it != host }).joinToString(",")).apply()
    }

    override fun setBluetooth(address: String?, name: String?) {
        prefs.edit().putString("btAddress", address).putString("btName", name).commit()
    }
}
