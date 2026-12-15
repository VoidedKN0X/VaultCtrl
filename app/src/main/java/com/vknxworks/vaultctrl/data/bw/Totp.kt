package com.vknxworks.vaultctrl.data.bw

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Verification codes (TOTP, RFC 6238) from an item's authenticator key, as Bitwarden reads it (totp.service.ts /
 * bitwarden-vault totp.rs): a bare Base32 secret, an `otpauth://totp/…` URI with secret, algorithm (SHA1, SHA256,
 * SHA512), digits (1-10) and period, or `steam://SECRET` (Steam Guard: 5 characters from Steam's alphabet).
 * A port of VaultCtrl-Linux's `bw/totp.rs`.
 */
class Totp(
    val secret: ByteArray,
    val algorithm: String = "SHA1",
    val digits: Int = 6,
    val period: Long = 30,
    val steam: Boolean = false,
    /** From the otpauth label: "Issuer:account". */
    val issuer: String = "",
    val account: String = "",
) {
    /** The code for Unix time [now], and the seconds it stays valid. */
    fun codeAt(now: Long): Pair<String, Long> {
        val counter = now / period
        val msg = ByteArray(8) { (counter ushr (56 - 8 * it)).toByte() }
        val mac = Mac.getInstance("Hmac$algorithm")
        mac.init(SecretKeySpec(secret, "Hmac$algorithm"))
        val h = mac.doFinal(msg)
        val off = h[h.size - 1].toInt() and 0x0f
        val bin = ((h[off].toInt() and 0x7f) shl 24) or ((h[off + 1].toInt() and 0xff) shl 16) or ((h[off + 2].toInt() and 0xff) shl 8) or (h[off + 3].toInt() and 0xff)
        val code = if (steam) {
            var v = bin
            buildString {
                repeat(5) {
                    append(STEAM_CHARS[v % STEAM_CHARS.length])
                    v /= STEAM_CHARS.length
                }
            }
        } else {
            var m = 1L
            repeat(digits) { m *= 10 }
            (bin.toLong() % m).toString().padStart(digits, '0')
        }
        return code to (period - now % period)
    }

    fun code(): Pair<String, Long> = codeAt(Dates.now().coerceAtLeast(0))

    companion object {
        const val STEAM_CHARS = "23456789BCDFGHJKMNPQRTVWXY"

        /** RFC 4648 Base32 without padding requirements; spaces and dashes ignored, case-insensitive. */
        fun base32(s: String): ByteArray? {
            var bits = 0L
            var n = 0
            val out = java.io.ByteArrayOutputStream()
            for (c in s) {
                if (c.isWhitespace() || c == '-' || c == '=') continue
                val v = when (val u = c.uppercaseChar()) {
                    in 'A'..'Z' -> u - 'A'
                    in '2'..'7' -> u - '2' + 26
                    else -> return null
                }
                bits = (bits shl 5) or v.toLong()
                n += 5
                if (n >= 8) {
                    n -= 8
                    out.write((bits ushr n).toInt() and 0xff)
                    bits = bits and ((1L shl n) - 1)
                }
            }
            return out.toByteArray().takeIf { it.isNotEmpty() }
        }

        private fun percentDecode(s: String): String {
            val b = s.toByteArray(Charsets.UTF_8)
            val out = java.io.ByteArrayOutputStream()
            var i = 0
            while (i < b.size) {
                if (b[i] == '%'.code.toByte() && i + 2 < b.size) {
                    val v = String(b, i + 1, 2, Charsets.US_ASCII).toIntOrNull(16)
                    if (v != null) {
                        out.write(v)
                        i += 3
                        continue
                    }
                }
                out.write(if (b[i] == '+'.code.toByte()) ' '.code else b[i].toInt())
                i++
            }
            return out.toByteArray().toString(Charsets.UTF_8)
        }

        fun parse(input: String): Totp? {
            val key = input.trim()
            if (key.isEmpty()) return null
            val lower = key.lowercase()
            if (lower.startsWith("otpauth://")) {
                val rest = key.substring("otpauth://".length)
                val slash = rest.indexOf('/').takeIf { it >= 0 } ?: return null
                val afterKind = rest.substring(slash + 1)
                val q = afterKind.indexOf('?')
                val label = percentDecode(if (q >= 0) afterKind.substring(0, q) else afterKind)
                val query = if (q >= 0) afterKind.substring(q + 1) else ""
                var issuer = ""
                var account: String
                val colon = label.indexOf(':')
                if (colon >= 0) {
                    issuer = label.substring(0, colon).trim()
                    account = label.substring(colon + 1).trim()
                } else {
                    account = label.trim()
                }
                var secret: ByteArray? = null
                var digits = 6
                var period = 30L
                var algorithm = "SHA1"
                for (kv in query.split('&')) {
                    val eq = kv.indexOf('=')
                    val k = if (eq >= 0) kv.substring(0, eq) else kv
                    val v = percentDecode(if (eq >= 0) kv.substring(eq + 1) else "")
                    when (k.lowercase()) {
                        "secret" -> secret = base32(v)
                        "digits" -> digits = v.toIntOrNull()?.takeIf { it in 1..10 } ?: 6
                        "period" -> period = v.toLongOrNull()?.takeIf { it > 0 } ?: 30
                        "algorithm" -> algorithm = when (v.uppercase()) {
                            "SHA256" -> "SHA256"
                            "SHA512" -> "SHA512"
                            else -> "SHA1"
                        }
                        "issuer" -> if (v.isNotEmpty()) issuer = v.trim()
                    }
                }
                val steam = issuer.equals("steam", ignoreCase = true)
                return Totp(secret ?: return null, algorithm, if (steam) 5 else digits, period, steam, issuer, account)
            }
            if (lower.startsWith("steam://")) {
                return Totp(base32(key.substring("steam://".length)) ?: return null, digits = 5, steam = true)
            }
            return Totp(base32(key) ?: return null)
        }

        /** "123 456" for reading; Steam codes stay as they are. */
        fun spaced(code: String): String {
            if (code.length < 6 || !code.all { it.isDigit() }) return code
            val half = code.length / 2
            return code.substring(0, half) + " " + code.substring(half)
        }
    }
}
