package com.deskdeck.app.net

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Same primitives as the Windows companion: P-256 ECDH, HKDF-SHA256, HMAC-SHA256, AES-256-GCM. */
object DdCrypto {
    private val rng = SecureRandom()

    fun newEphemeral(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), rng) }.generateKeyPair()

    fun publicSpki(kp: KeyPair): ByteArray = kp.public.encoded

    fun agree(mine: PrivateKey, peerSpki: ByteArray): ByteArray {
        val peer = try {
            KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(peerSpki))
        } catch (e: Exception) {
            throw ProtocolError("bad_key", "The PC sent an invalid key")
        }
        return KeyAgreement.getInstance("ECDH").run { init(mine); doPhase(peer, true); generateSecret() }
    }

    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); parts.forEach { update(it) }; doFinal() }

    fun sha256(vararg parts: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").run { parts.forEach { update(it) }; digest() }

    /** RFC 5869 HKDF with SHA-256. */
    fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val prk = hmac(if (salt.isEmpty()) ByteArray(32) else salt, ikm)
        val out = ByteArray(length)
        var t = ByteArray(0)
        var pos = 0
        var counter = 1
        while (pos < length) {
            t = hmac(prk, t, info, byteArrayOf(counter.toByte()))
            val n = minOf(t.size, length - pos)
            System.arraycopy(t, 0, out, pos, n)
            pos += n
            counter++
        }
        return out
    }

    fun equal(a: ByteArray, b: ByteArray) = MessageDigest.isEqual(a, b)

    fun random(n: Int) = ByteArray(n).also { rng.nextBytes(it) }
}

class ProtocolError(val code: String, message: String) : IOException(message)

/** Record layer matching the companion: [8-byte counter][ciphertext+16-byte tag], strictly in-order counters. */
class SecureChannel(sendKey: ByteArray, recvKey: ByteArray, private val sendDir: Byte, private val recvDir: Byte) {
    private val sendKey = SecretKeySpec(sendKey, "AES")
    private val recvKey = SecretKeySpec(recvKey, "AES")
    private var sendCtr = 0L
    private var recvCtr = 0L

    companion object {
        const val DIR_C2S: Byte = 1
        const val DIR_S2C: Byte = 2
        fun forClient(keys64: ByteArray) = SecureChannel(keys64.copyOfRange(0, 32), keys64.copyOfRange(32, 64), DIR_C2S, DIR_S2C)
    }

    private fun nonce(dir: Byte, ctr: Long) = ByteBuffer.allocate(12).put(0, dir).putLong(4, ctr).array()

    @Synchronized
    fun seal(plain: ByteArray): ByteArray {
        val ctr = sendCtr++
        val hdr = ByteBuffer.allocate(8).putLong(ctr).array()
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, sendKey, GCMParameterSpec(128, nonce(sendDir, ctr)))
        c.updateAAD(hdr)
        return hdr + c.doFinal(plain)
    }

    private var encCipher: Cipher? = null
    private var decCipher: Cipher? = null

    /** Seals plain[off, off+len) into out[outOff…] without extra copies. Returns the record length (len + 24). */
    @Synchronized
    fun sealInto(plain: ByteArray, off: Int, len: Int, out: ByteArray, outOff: Int = 0): Int {
        val ctr = sendCtr++
        ByteBuffer.wrap(out, outOff, 8).putLong(ctr)
        // One cipher per channel, re-initialised with a fresh nonce for every record.
        val c = encCipher ?: Cipher.getInstance("AES/GCM/NoPadding").also { encCipher = it }
        c.init(Cipher.ENCRYPT_MODE, sendKey, GCMParameterSpec(128, nonce(sendDir, ctr)))
        c.updateAAD(out, outOff, 8)
        return 8 + c.doFinal(plain, off, len, out, outOff + 8)
    }

    /** Opens record[0, len) into [out]. Returns the plaintext length. Same ordering rules as [open]. */
    @Synchronized
    fun openInto(record: ByteArray, len: Int, out: ByteArray): Int {
        if (len < 24) throw ProtocolError("bad_record", "Record too short")
        val ctr = ByteBuffer.wrap(record, 0, 8).long
        if (ctr != recvCtr) throw ProtocolError("replay", "Out-of-order record")
        val c = decCipher ?: Cipher.getInstance("AES/GCM/NoPadding").also { decCipher = it }
        c.init(Cipher.DECRYPT_MODE, recvKey, GCMParameterSpec(128, nonce(recvDir, ctr)))
        c.updateAAD(record, 0, 8)
        val n = try { c.doFinal(record, 8, len - 8, out, 0) } catch (e: Exception) { throw ProtocolError("bad_record", "Record failed authentication") }
        recvCtr++
        return n
    }

    fun open(record: ByteArray): ByteArray {
        if (record.size < 24) throw ProtocolError("bad_record", "Record too short")
        val ctr = ByteBuffer.wrap(record, 0, 8).long
        if (ctr != recvCtr) throw ProtocolError("replay", "Out-of-order record")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, recvKey, GCMParameterSpec(128, nonce(recvDir, ctr)))
        c.updateAAD(record, 0, 8)
        val pt = try { c.doFinal(record, 8, record.size - 8) } catch (e: Exception) { throw ProtocolError("bad_record", "Record failed authentication") }
        recvCtr++
        return pt
    }
}

object Frames {
    const val MAX = 64 * 1024

    fun write(out: DataOutputStream, payload: ByteArray) {
        if (payload.size > MAX) throw ProtocolError("too_big", "Frame too large")
        synchronized(out) {
            out.writeInt(payload.size)
            out.write(payload)
            out.flush()
        }
    }

    fun read(input: DataInputStream): ByteArray {
        val len = input.readInt()
        if (len < 0 || len > MAX) throw ProtocolError("too_big", "Frame length out of range")
        return ByteArray(len).also { input.readFully(it) }
    }
}
