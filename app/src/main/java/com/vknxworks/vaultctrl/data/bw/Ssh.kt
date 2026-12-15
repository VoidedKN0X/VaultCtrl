package com.vknxworks.vaultctrl.data.bw

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.util.Base64

/**
 * SSH keys for the SSH key item type: a new Ed25519 key in the OpenSSH format (as Bitwarden generates), and the public
 * key and SHA-256 fingerprint read from any OpenSSH private key (the public part sits unencrypted in the file's
 * header, for every key type). A port of VaultCtrl-Linux's `bw/ssh.rs`; the Ed25519 public key is computed here from
 * RFC 8032 (only key generation is needed, nothing is ever signed).
 */
object Ssh {
    private val MAGIC = "openssh-key-v1\u0000".toByteArray(Charsets.US_ASCII)

    private fun putStr(out: ByteArrayOutputStream, s: ByteArray) {
        out.write(byteArrayOf((s.size ushr 24).toByte(), (s.size ushr 16).toByte(), (s.size ushr 8).toByte(), s.size.toByte()))
        out.write(s)
    }

    private class Reader(val b: ByteArray, var pos: Int) {
        fun u32(): Int? {
            if (pos + 4 > b.size) return null
            val n = ((b[pos].toInt() and 0xff) shl 24) or ((b[pos + 1].toInt() and 0xff) shl 16) or ((b[pos + 2].toInt() and 0xff) shl 8) or (b[pos + 3].toInt() and 0xff)
            pos += 4
            return n
        }
        fun str(): ByteArray? {
            val n = u32() ?: return null
            if (n < 0 || pos + n > b.size) return null
            return b.copyOfRange(pos, pos + n).also { pos += n }
        }
    }

    /** The public key line ("ssh-ed25519 AAAA…") and fingerprint ("SHA256:…") of a public key blob. */
    private fun describe(blob: ByteArray): Pair<String, String>? {
        val kind = Reader(blob, 0).str()?.toString(Charsets.US_ASCII) ?: return null
        val fp = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(blob))
        return "$kind ${Base64.getEncoder().encodeToString(blob)}" to fp
    }

    /** A new Ed25519 key: (private key in OpenSSH PEM, public key line, fingerprint). */
    fun generateEd25519(): Triple<String, String, String> {
        val seed = Rand.bytes(32)
        val pk = Ed25519.publicKey(seed)
        val blob = ByteArrayOutputStream().also { putStr(it, "ssh-ed25519".toByteArray()); putStr(it, pk) }.toByteArray()
        val check = Rand.bytes(4)
        val priv = ByteArrayOutputStream()
        priv.write(check)
        priv.write(check)
        putStr(priv, "ssh-ed25519".toByteArray())
        putStr(priv, pk)
        val both = seed + pk
        putStr(priv, both)
        both.fill(0)
        seed.fill(0)
        putStr(priv, ByteArray(0))
        var i = 1
        while (priv.size() % 8 != 0) priv.write(i++)
        val privBytes = priv.toByteArray()
        val file = ByteArrayOutputStream()
        file.write(MAGIC)
        putStr(file, "none".toByteArray())
        putStr(file, "none".toByteArray())
        putStr(file, ByteArray(0))
        file.write(byteArrayOf(0, 0, 0, 1))
        putStr(file, blob)
        putStr(file, privBytes)
        privBytes.fill(0)
        val fileBytes = file.toByteArray()
        val b64 = Base64.getEncoder().encodeToString(fileBytes)
        fileBytes.fill(0)
        val pem = buildString {
            append("-----BEGIN OPENSSH PRIVATE KEY-----\n")
            b64.chunked(70).forEach { append(it).append('\n') }
            append("-----END OPENSSH PRIVATE KEY-----\n")
        }
        val (public, fp) = describe(blob) ?: ("" to "")
        return Triple(pem, public, fp)
    }

    /** The public key line and fingerprint of an OpenSSH private key (encrypted or not). */
    fun publicOf(privatePem: String): Pair<String, String>? {
        val body = privatePem.lines().filter { !it.startsWith("-----") }.joinToString("") { it.trim() }
        val bytes = runCatching { Base64.getDecoder().decode(body) }.getOrNull() ?: return null
        try {
            if (bytes.size < MAGIC.size || !bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) return null
            val r = Reader(bytes, MAGIC.size)
            r.str() ?: return null // cipher
            r.str() ?: return null // kdf
            r.str() ?: return null // kdf options
            val n = r.u32() ?: return null
            if (n < 1) return null
            return describe(r.str() ?: return null)
        } finally {
            bytes.fill(0)
        }
    }

    /** The fingerprint of a public key line ("ssh-ed25519 AAAA… comment"). */
    fun fingerprintOfPublic(line: String): String? {
        val b = line.trim().split(Regex("\\s+")).getOrNull(1) ?: return null
        val blob = runCatching { Base64.getDecoder().decode(b) }.getOrNull() ?: return null
        return describe(blob)?.second
    }
}

/** Ed25519 public keys (RFC 8032 section 5.1.5), with plain affine arithmetic: keys are made rarely. */
internal object Ed25519 {
    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val D: BigInteger = BigInteger.valueOf(-121665).mod(P).multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P)
    private val BX = BigInteger("15112221349535400772501151409588531511454012693041857206046113283949847762202")
    private val BY = BigInteger("46316835694926478169428394003475163141307993866256225615783033603165251855960")

    private fun add(x1: BigInteger, y1: BigInteger, x2: BigInteger, y2: BigInteger): Pair<BigInteger, BigInteger> {
        val t = D.multiply(x1).multiply(x2).multiply(y1).multiply(y2).mod(P)
        val x3 = x1.multiply(y2).add(y1.multiply(x2)).multiply(BigInteger.ONE.add(t).modInverse(P)).mod(P)
        val y3 = y1.multiply(y2).add(x1.multiply(x2)).multiply(BigInteger.ONE.subtract(t).mod(P).modInverse(P)).mod(P)
        return x3 to y3
    }

    fun publicKey(seed: ByteArray): ByteArray {
        val h = MessageDigest.getInstance("SHA-512").digest(seed)
        val a = h.copyOfRange(0, 32)
        h.fill(0)
        a[0] = (a[0].toInt() and 248).toByte()
        a[31] = ((a[31].toInt() and 127) or 64).toByte()
        val s = BigInteger(1, a.reversedArray())
        a.fill(0)
        var rx = BigInteger.ZERO
        var ry = BigInteger.ONE
        var qx = BX
        var qy = BY
        for (i in 0 until s.bitLength()) {
            if (s.testBit(i)) {
                val r = add(rx, ry, qx, qy); rx = r.first; ry = r.second
            }
            val q = add(qx, qy, qx, qy); qx = q.first; qy = q.second
        }
        val out = ByteArray(32)
        val yb = ry.toByteArray().reversedArray()
        System.arraycopy(yb, 0, out, 0, minOf(32, yb.size))
        if (rx.testBit(0)) out[31] = (out[31].toInt() or 0x80).toByte()
        return out
    }
}
