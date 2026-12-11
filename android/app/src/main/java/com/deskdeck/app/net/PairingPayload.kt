package com.deskdeck.app.net

import java.net.URLDecoder

/** What the phone needs to pair: from the QR code, or typed by hand. */
data class PairingPayload(val hosts: List<String>, val port: Int, val code: String, val pcName: String?) {
    companion object {
        const val DEFAULT_PORT = 47821
        private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

        /** Same normalization as the companion: case-insensitive, ignores dashes/spaces, O→0, I/L→1. */
        fun normalizeCode(input: String): String = buildString {
            for (ch in input.uppercase()) {
                val c = when (ch) { 'O' -> '0'; 'I', 'L' -> '1'; else -> ch }
                if (c in ALPHABET) append(c)
            }
        }

        private val hostRe = Regex("^[A-Za-z0-9.-]{1,253}$")

        fun manual(host: String, port: String, code: String): Result<PairingPayload> {
            val h = host.trim()
            if (!hostRe.matches(h)) return Result.failure(IllegalArgumentException("Enter the PC address shown in DeskDeck Companion, such as 192.168.1.20"))
            val p = port.trim().ifEmpty { DEFAULT_PORT.toString() }.toIntOrNull()
            if (p == null || p !in 1..65535) return Result.failure(IllegalArgumentException("Port must be a number from 1 to 65535"))
            val c = normalizeCode(code)
            if (c.length != 10) return Result.failure(IllegalArgumentException("The pairing code has 10 letters and numbers"))
            return Result.success(PairingPayload(listOf(h), p, c, null))
        }

        fun fromQr(text: String): Result<PairingPayload> {
            val prefix = "deskdeck://pair?"
            if (!text.startsWith(prefix)) return Result.failure(IllegalArgumentException("That QR code isn't a DeskDeck pairing code"))
            val params = text.removePrefix(prefix).split('&').mapNotNull {
                val i = it.indexOf('=')
                if (i <= 0) null else it.substring(0, i) to URLDecoder.decode(it.substring(i + 1), "UTF-8")
            }.toMap()
            if (params["v"] != "1") return Result.failure(IllegalArgumentException("This QR code is from a different DeskDeck version"))
            val hosts = params["h"].orEmpty().split(',').map { it.trim() }.filter { hostRe.matches(it) }
            val port = params["p"]?.toIntOrNull()?.takeIf { it in 1..65535 }
            val code = normalizeCode(params["c"].orEmpty())
            if (hosts.isEmpty() || port == null || code.length != 10) return Result.failure(IllegalArgumentException("The QR code is incomplete. Start pairing again on the PC."))
            return Result.success(PairingPayload(hosts, port, code, params["n"]))
        }
    }
}
