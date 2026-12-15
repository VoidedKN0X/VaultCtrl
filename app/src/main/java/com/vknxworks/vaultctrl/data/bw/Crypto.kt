package com.vknxworks.vaultctrl.data.bw

import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

/**
 * Bitwarden's cryptography, as the official clients and the Bitwarden SDK do it (a port of VaultCtrl-Linux's
 * `bw/crypto.rs`, which follows bitwarden-crypto: master_key.rs, kdf.rs, enc_string/, shareable_key.rs):
 *
 * - **KDF**: the master key is PBKDF2-HMAC-SHA256(password, lower-cased e-mail, iterations), or
 *   Argon2id(password, SHA-256(lower-cased e-mail), m, t, p), with the parameters the server gives, checked
 *   against Bitwarden's minimums and maximums first.
 * - **Master password hash** sent to the server: PBKDF2-HMAC-SHA256(master key, password, 1 round).
 * - **Stretched master key**: HKDF-Expand-SHA256(master key, "enc") ‖ HKDF-Expand(…, "mac").
 * - **Cipher strings**: `2.iv|data|mac` is AES-256-CBC (PKCS#7) with HMAC-SHA256(mac key, iv ‖ data), checked in
 *   constant time before anything is decrypted; `0.iv|data` is the old AES-256-CBC without a MAC, accepted only
 *   with an AES-only (32-byte) key, as in the SDK, so a normal key can never be made to decrypt unauthenticated
 *   data; `3`/`4` (and the old `5`/`6`) are RSA-2048-OAEP with SHA-256/SHA-1, for organisation keys; type 7
 *   (Bitwarden's "v2" COSE encryption) is refused with a clear message.
 * - **Encrypted files** (attachments, Send files): one byte type 2, 16 bytes IV, 32 bytes MAC, data.
 * - **Send keys**: HKDF-Expand(HMAC-SHA256("bitwarden-send", 16-byte secret), "send", 64).
 *
 * Every key lives in [SymKey], which can be wiped ([SymKey.wipe]); temporary key material is wiped after use.
 * Nothing here logs anything. No Android imports: tested on the JVM with the SDK's vectors.
 */
class CryptoException(val kind: Kind) : Exception(kind.message) {
    enum class Kind(val message: String) {
        /** Not a cipher string we understand. */
        PARSE("unreadable encrypted value"),
        /** The MAC didn't match: wrong key or the data was changed. */
        MAC("wrong key or changed data (MAC mismatch)"),
        /** AES or padding failed. */
        DECRYPT("decryption failed"),
        /** The cipher string type doesn't fit the key (e.g. type 0 with a MAC key). */
        WRONG_KEY("encrypted value doesn't match the key type"),
        /** Bitwarden's "v2" account encryption (COSE, type 7), which VaultCtrl doesn't support. */
        UNSUPPORTED("this account uses Bitwarden's new (v2) encryption, which VaultCtrl doesn't support yet"),
        /** KDF parameters below Bitwarden's minimums or absurdly high. */
        BAD_KDF("the server's key derivation settings are outside Bitwarden's limits"),
        RSA("RSA decryption failed"),
    }
}

private fun fail(kind: CryptoException.Kind): Nothing = throw CryptoException(kind)

object B64 {
    fun enc(b: ByteArray): String = Base64.getEncoder().encodeToString(b)
    fun dec(s: String): ByteArray = try {
        Base64.getDecoder().decode(s.trim())
    } catch (e: IllegalArgumentException) {
        fail(CryptoException.Kind.PARSE)
    }
    fun url(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    fun unurl(s: String): ByteArray = try {
        Base64.getUrlDecoder().decode(s.trim().trimEnd('='))
    } catch (e: IllegalArgumentException) {
        fail(CryptoException.Kind.PARSE)
    }
}

object Rand {
    private val rng = SecureRandom()
    fun bytes(n: Int): ByteArray = ByteArray(n).also(rng::nextBytes)
    fun int(bound: Int): Int = rng.nextInt(bound)
}

/** Compares in constant time (the length isn't secret). */
fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
    if (a.size != b.size) return false
    var d = 0
    for (i in a.indices) d = d or (a[i].toInt() xor b[i].toInt())
    return d == 0
}

fun constantTimeEquals(a: String, b: String): Boolean =
    constantTimeEquals(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

// ---------------------------------------------------------------------------------------- keys

/** A symmetric key: AES-256 key plus (for every key made since 2017) an HMAC-SHA256 key. */
class SymKey private constructor(val enc: ByteArray, val mac: ByteArray?) {
    /** enc ‖ mac, the form keys are encrypted in. The caller wipes the copy. */
    fun toBytes(): ByteArray = if (mac == null) enc.copyOf() else enc + mac

    fun copy(): SymKey = SymKey(enc.copyOf(), mac?.copyOf())

    /** Overwrites the key bytes (locking). The key can't be used afterwards. */
    fun wipe() {
        enc.fill(0)
        mac?.fill(0)
    }

    override fun toString(): String = "SymKey(…)"

    companion object {
        /** 64 bytes (enc ‖ mac) or 32 bytes (the old AES-only keys). Longer ones are COSE keys (v2). */
        fun fromBytes(b: ByteArray): SymKey = when {
            b.size == 64 -> SymKey(b.copyOfRange(0, 32), b.copyOfRange(32, 64))
            b.size == 32 -> SymKey(b.copyOf(), null)
            b.size > 64 -> fail(CryptoException.Kind.UNSUPPORTED)
            else -> fail(CryptoException.Kind.WRONG_KEY)
        }

        /** A new random 64-byte key (item keys, attachment keys, tests). */
        fun generate(): SymKey {
            val b = Rand.bytes(64)
            return fromBytes(b).also { b.fill(0) }
        }

        /** HKDF-Expand the 32-byte KDF output into an enc and a mac key (stretch_key). */
        fun stretch(master: ByteArray): SymKey {
            require(master.size == 32)
            return SymKey(Hkdf.expand(master, "enc".toByteArray(), 32), Hkdf.expand(master, "mac".toByteArray(), 32))
        }

        /** A Send's or a shareable key: HKDF-Expand(HMAC-SHA256("bitwarden-{name}", secret), info, 64). */
        fun shareable(secret: ByteArray, name: String, info: String?): SymKey {
            val prk = Hkdf.hmacSha256("bitwarden-$name".toByteArray(), secret)
            val out = Hkdf.expand(prk, (info ?: "").toByteArray(), 64)
            prk.fill(0)
            return fromBytes(out).also { out.fill(0) }
        }
    }
}

object Hkdf {
    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(key, "HmacSHA256"))
        return m.doFinal(data)
    }

    /** RFC 5869 HKDF-Expand with SHA-256 (the PRK is used as is, as the SDK does). */
    fun expand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(prk, "HmacSHA256"))
        val out = ByteArray(length)
        var t = ByteArray(0)
        var pos = 0
        var i = 1
        while (pos < length) {
            m.update(t)
            m.update(info)
            m.update(i.toByte())
            val block = m.doFinal()
            t.fill(0)
            t = block
            val n = minOf(block.size, length - pos)
            System.arraycopy(block, 0, out, pos, n)
            pos += n
            i++
        }
        t.fill(0)
        return out
    }
}

// ---------------------------------------------------------------------------------------- KDF

sealed class Kdf {
    data class Pbkdf2(val iterations: Int) : Kdf()
    /** Memory in MiB, as Bitwarden counts it. */
    data class Argon2id(val iterations: Int, val memory: Int, val parallelism: Int) : Kdf()

    /**
     * Bitwarden's minimums (so a hostile server can't make the hash easy to crack) and maximums (so it can't make
     * the phone run out of memory or time). The SDK's limits.
     */
    fun check() {
        val ok = when (this) {
            is Pbkdf2 -> iterations in 5_000..2_000_000
            is Argon2id -> iterations in 2..10 && memory in 16..1024 && parallelism in 1..16
        }
        if (!ok) fail(CryptoException.Kind.BAD_KDF)
    }

    /** Derives 32 bytes from [secret] and [salt] (slow on purpose: call it off the main thread). */
    fun derive(secret: ByteArray, salt: ByteArray): ByteArray {
        check()
        return when (this) {
            is Pbkdf2 -> Pbkdf2Sha256.derive(secret, salt, iterations, 32)
            is Argon2id -> {
                val s = MessageDigest.getInstance("SHA-256").digest(salt)
                Argon2.argon2id(secret, s, iterations, memory * 1024, parallelism, 32)
            }
        }
    }

    /** The numbers the server and the official clients use: kdf 0 = PBKDF2, 1 = Argon2id. */
    val type: Int get() = if (this is Argon2id) 1 else 0

    companion object {
        /** From the server's numbers; missing values take Bitwarden's defaults. */
        fun fromServer(kind: Long, iterations: Long?, memory: Long?, parallelism: Long?): Kdf {
            fun n(v: Long?, d: Int): Int = v?.takeIf { it in 0..Int.MAX_VALUE }?.toInt() ?: d
            return if (kind == 1L) Argon2id(n(iterations, 3), n(memory, 64), n(parallelism, 4))
            else Pbkdf2(n(iterations, 600_000))
        }
    }
}

/** The master key: the KDF of the master password with the trimmed, lower-cased e-mail as salt. */
fun masterKey(password: String, email: String, kdf: Kdf): ByteArray = kdfKey(password, email.trim().lowercase(), kdf)

/** The KDF of [secret] (master password or PIN) with [salt] exactly as given (the account's salt). */
fun kdfKey(secret: String, salt: String, kdf: Kdf): ByteArray {
    val p = secret.toByteArray(Charsets.UTF_8)
    try {
        return kdf.derive(p, salt.toByteArray(Charsets.UTF_8))
    } finally {
        p.fill(0)
    }
}

/**
 * The master password hash: base64(PBKDF2-SHA256(master key, password, rounds)). 1 round for the server, 2 for a
 * copy kept to check the password on this device.
 */
fun masterPasswordHash(masterKey: ByteArray, password: String, rounds: Int = 1): String {
    val p = password.toByteArray(Charsets.UTF_8)
    val h = Pbkdf2Sha256.derive(masterKey, p, rounds, 32)
    p.fill(0)
    return B64.enc(h).also { h.fill(0) }
}

/** Decrypts the user key with the master (or PIN) key: type 2 with the stretched key, the old type 0 with the key itself. */
fun decryptUserKey(master: ByteArray, protected: String): SymKey {
    val es = EncString.parse(protected)
    val bytes = when (es) {
        is EncString.AesCbc -> {
            val k = SymKey.fromBytes(master)
            try { es.decryptBytes(k) } finally { k.wipe() }
        }
        is EncString.AesCbcHmac -> {
            val k = SymKey.stretch(master)
            try { es.decryptBytes(k) } finally { k.wipe() }
        }
        is EncString.Rsa -> fail(CryptoException.Kind.WRONG_KEY)
    }
    return try { SymKey.fromBytes(bytes) } finally { bytes.fill(0) }
}

/** Encrypts the user key with a key derived from a KDF (the master key or a PIN key), type 2. */
fun protectUserKey(kdfKey: ByteArray, userKey: SymKey): String {
    val k = SymKey.stretch(kdfKey)
    val b = userKey.toBytes()
    try {
        return EncString.encrypt(b, k).toString()
    } finally {
        b.fill(0)
        k.wipe()
    }
}

// ---------------------------------------------------------------------------------------- cipher strings

sealed class EncString {
    /** Type 0: AES-256-CBC, no MAC (very old data). */
    class AesCbc(val iv: ByteArray, val data: ByteArray) : EncString()
    /** Type 2: AES-256-CBC with HMAC-SHA256. */
    class AesCbcHmac(val iv: ByteArray, val mac: ByteArray, val data: ByteArray) : EncString()
    /** Types 3-6: RSA-2048-OAEP (3, 5: SHA-256; 4, 6: SHA-1). 5 and 6 carry an unused MAC. */
    class Rsa(val type: Int, val data: ByteArray) : EncString()

    fun decryptBytes(key: SymKey): ByteArray = when {
        this is AesCbcHmac && key.mac != null -> {
            val m = Mac.getInstance("HmacSHA256")
            m.init(SecretKeySpec(key.mac, "HmacSHA256"))
            m.update(iv)
            m.update(data)
            // Checked in constant time, before anything is decrypted.
            if (!constantTimeEquals(m.doFinal(), mac)) fail(CryptoException.Kind.MAC)
            aesCbcDecrypt(key.enc, iv, data)
        }
        // The SDK only accepts the MAC-less type 0 with an AES-only key, so a type-2 key can't be tricked into
        // decrypting unauthenticated data.
        this is AesCbc && key.mac == null -> aesCbcDecrypt(key.enc, iv, data)
        else -> fail(CryptoException.Kind.WRONG_KEY)
    }

    fun decryptString(key: SymKey): String {
        val b = decryptBytes(key)
        try {
            val dec = Charsets.UTF_8.newDecoder()
            return dec.decode(java.nio.ByteBuffer.wrap(b)).toString()
        } catch (e: java.nio.charset.CharacterCodingException) {
            fail(CryptoException.Kind.DECRYPT)
        } finally {
            b.fill(0)
        }
    }

    fun decryptRsa(private: PrivateKey): ByteArray {
        if (this !is Rsa) fail(CryptoException.Kind.WRONG_KEY)
        return try {
            val c = if (type == 3 || type == 5) {
                Cipher.getInstance("RSA/ECB/OAEPPadding").apply {
                    init(Cipher.DECRYPT_MODE, private, OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT))
                }
            } else {
                Cipher.getInstance("RSA/ECB/OAEPPadding").apply {
                    init(Cipher.DECRYPT_MODE, private, OAEPParameterSpec("SHA-1", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT))
                }
            }
            c.doFinal(data)
        } catch (e: Exception) {
            fail(CryptoException.Kind.RSA)
        }
    }

    override fun toString(): String = when (this) {
        is AesCbc -> "0.${B64.enc(iv)}|${B64.enc(data)}"
        is AesCbcHmac -> "2.${B64.enc(iv)}|${B64.enc(data)}|${B64.enc(mac)}"
        is Rsa -> "$type.${B64.enc(data)}"
    }

    companion object {
        fun parse(input: String): EncString {
            val s = input.trim()
            val dot = s.indexOf('.')
            val (type, rest) = if (dot == 1) {
                (s.substring(0, 1).toIntOrNull() ?: fail(CryptoException.Kind.PARSE)) to s.substring(2)
            } else {
                // Headerless strings from very old clients: 2 parts are type 0, 3 parts type 2.
                (if (s.split('|').size == 3) 2 else 0) to s
            }
            val parts = rest.split('|')
            fun iv16(p: String): ByteArray = B64.dec(p).takeIf { it.size == 16 } ?: fail(CryptoException.Kind.PARSE)
            return when {
                type == 0 && parts.size == 2 -> AesCbc(iv16(parts[0]), B64.dec(parts[1]))
                type == 2 && parts.size == 3 -> AesCbcHmac(iv16(parts[0]), B64.dec(parts[2]).takeIf { it.size == 32 } ?: fail(CryptoException.Kind.PARSE), B64.dec(parts[1]))
                (type == 3 || type == 4) && parts.size == 1 -> Rsa(type, B64.dec(parts[0]))
                (type == 5 || type == 6) && parts.size == 2 -> Rsa(type, B64.dec(parts[0]))
                type == 7 -> fail(CryptoException.Kind.UNSUPPORTED)
                else -> fail(CryptoException.Kind.PARSE)
            }
        }

        /** Encrypts with a fresh random IV (always type 2). */
        fun encrypt(plain: ByteArray, key: SymKey): AesCbcHmac {
            val macKey = key.mac ?: fail(CryptoException.Kind.WRONG_KEY)
            val iv = Rand.bytes(16)
            val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
            c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.enc, "AES"), IvParameterSpec(iv))
            val data = c.doFinal(plain)
            val m = Mac.getInstance("HmacSHA256")
            m.init(SecretKeySpec(macKey, "HmacSHA256"))
            m.update(iv)
            m.update(data)
            return AesCbcHmac(iv, m.doFinal(), data)
        }

        private fun aesCbcDecrypt(key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray = try {
            val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            c.doFinal(data)
        } catch (e: Exception) {
            fail(CryptoException.Kind.DECRYPT)
        }
    }
}

/** Decrypts a cipher string to text. */
fun dec(s: String, key: SymKey): String = EncString.parse(s).decryptString(key)

/** Decrypts a cipher string to bytes (keys, Send secrets). The caller wipes them. */
fun decBytes(s: String, key: SymKey): ByteArray = EncString.parse(s).decryptBytes(key)

/** Encrypts text to a cipher string. */
fun enc(s: String, key: SymKey): String {
    val b = s.toByteArray(Charsets.UTF_8)
    return EncString.encrypt(b, key).toString().also { b.fill(0) }
}

// ---------------------------------------------------------------------------------------- files

/** Encrypts a file (attachment, Send file): [2][iv 16][mac 32][data]. */
fun encryptBuffer(plain: ByteArray, key: SymKey): ByteArray {
    val e = EncString.encrypt(plain, key)
    return byteArrayOf(2) + e.iv + e.mac + e.data
}

fun decryptBuffer(buf: ByteArray, key: SymKey): ByteArray = when {
    buf.isNotEmpty() && buf[0] == 2.toByte() && buf.size > 1 + 16 + 32 ->
        EncString.AesCbcHmac(buf.copyOfRange(1, 17), buf.copyOfRange(17, 49), buf.copyOfRange(49, buf.size)).decryptBytes(key)
    buf.isNotEmpty() && buf[0] == 0.toByte() && buf.size > 1 + 16 ->
        EncString.AesCbc(buf.copyOfRange(1, 17), buf.copyOfRange(17, buf.size)).decryptBytes(key)
    buf.isNotEmpty() && buf[0] == 7.toByte() -> fail(CryptoException.Kind.UNSUPPORTED)
    else -> fail(CryptoException.Kind.PARSE)
}

// ---------------------------------------------------------------------------------------- RSA

/** The account's RSA private key (PKCS#8 DER, decrypted with the user key). */
fun privateKey(der: ByteArray): PrivateKey = try {
    KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(der))
} catch (e: Exception) {
    fail(CryptoException.Kind.RSA)
}

// ---------------------------------------------------------------------------------------- Send

const val SEND_PASSWORD_ITERATIONS = 100_000

/** The password hash a Send is protected with: base64(PBKDF2-SHA256(password, Send secret, 100 000)). */
fun sendPasswordHash(password: String, secret: ByteArray): String {
    val p = password.toByteArray(Charsets.UTF_8)
    val h = Pbkdf2Sha256.derive(p, secret, SEND_PASSWORD_ITERATIONS, 32)
    p.fill(0)
    return B64.enc(h).also { h.fill(0) }
}

/** SHA-256 of a URI as base64 (the "uriChecksum" newer clients check). */
fun uriChecksum(uri: String): String = B64.enc(MessageDigest.getInstance("SHA-256").digest(uri.toByteArray(Charsets.UTF_8)))
