package com.vknxworks.vaultctrl.data.bw

/**
 * PBKDF2-HMAC-SHA256 (RFC 8018) on raw bytes. The platform's `PBKDF2WithHmacSHA256` only takes the password as
 * characters (and converts them differently on different providers), but Bitwarden also runs PBKDF2 with the
 * 32-byte master key as the password, so it's done here. The inner and outer HMAC states are computed once per
 * block and each round is two SHA-256 compressions, so 600 000 rounds take about a second on a phone.
 */
object Pbkdf2Sha256 {
    fun derive(password: ByteArray, salt: ByteArray, iterations: Int, length: Int): ByteArray {
        require(iterations >= 1 && length > 0)
        // HMAC key: hashed when longer than a block, zero-padded to 64 bytes.
        val key = ByteArray(64)
        if (password.size > 64) {
            val h = Sha256().also { it.update(password) }.digest()
            System.arraycopy(h, 0, key, 0, 32)
            h.fill(0)
        } else {
            System.arraycopy(password, 0, key, 0, password.size)
        }
        val ipad = ByteArray(64) { (key[it].toInt() xor 0x36).toByte() }
        val opad = ByteArray(64) { (key[it].toInt() xor 0x5c).toByte() }
        key.fill(0)
        val inner = IntArray(8).also { Sha256.init(it); Sha256.compress(it, ipad, 0) }
        val outer = IntArray(8).also { Sha256.init(it); Sha256.compress(it, opad, 0) }
        ipad.fill(0)
        opad.fill(0)

        val out = ByteArray(length)
        val blocks = (length + 31) / 32
        val u = IntArray(8)
        val t = IntArray(8)
        val st = IntArray(8)
        val block = ByteArray(64)
        for (b in 1..blocks) {
            // U1 = HMAC(P, S || INT(b)), with the general HMAC for the first round (the salt can be any length).
            val first = Sha256(inner.copyOf(), 64L)
            first.update(salt)
            first.update(byteArrayOf((b ushr 24).toByte(), (b ushr 16).toByte(), (b ushr 8).toByte(), b.toByte()))
            val ih = first.digest()
            val second = Sha256(outer.copyOf(), 64L)
            second.update(ih)
            val u1 = second.digest()
            for (i in 0 until 8) u[i] = readInt(u1, i * 4)
            u.copyInto(t)
            // Later rounds: the message is always one 32-byte hash, so the padded block is fixed apart from it.
            for (r in 2..iterations) {
                // inner: H(ipad-state, U)
                pad32(block, u)
                inner.copyInto(st)
                Sha256.compress(st, block, 0)
                // outer: H(opad-state, inner hash)
                pad32(block, st)
                outer.copyInto(u)
                Sha256.compress(u, block, 0)
                for (i in 0 until 8) t[i] = t[i] xor u[i]
            }
            val pos = (b - 1) * 32
            for (i in 0 until 8) {
                for (j in 0 until 4) {
                    val p = pos + i * 4 + j
                    if (p < length) out[p] = (t[i] ushr (24 - 8 * j)).toByte()
                }
            }
            ih.fill(0)
            u1.fill(0)
        }
        inner.fill(0)
        outer.fill(0)
        u.fill(0)
        t.fill(0)
        st.fill(0)
        block.fill(0)
        return out
    }

    /** A 64-byte block holding a 32-byte message after a 64-byte prefix: data, 0x80, zeros, bit length 768. */
    private fun pad32(block: ByteArray, h: IntArray) {
        for (i in 0 until 8) {
            block[i * 4] = (h[i] ushr 24).toByte()
            block[i * 4 + 1] = (h[i] ushr 16).toByte()
            block[i * 4 + 2] = (h[i] ushr 8).toByte()
            block[i * 4 + 3] = h[i].toByte()
        }
        block[32] = 0x80.toByte()
        for (i in 33 until 62) block[i] = 0
        block[62] = 0x03 // (64 + 32) * 8 = 768 = 0x0300
        block[63] = 0x00
    }

    private fun readInt(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xff) shl 24) or ((b[o + 1].toInt() and 0xff) shl 16) or ((b[o + 2].toInt() and 0xff) shl 8) or (b[o + 3].toInt() and 0xff)
}

/** A small SHA-256 (FIPS 180-4) whose state can start after a known prefix, for [Pbkdf2Sha256]. */
internal class Sha256(private val h: IntArray = IntArray(8).also { init(it) }, private var count: Long = 0L) {
    private val buf = ByteArray(64)
    private var n = 0

    fun update(data: ByteArray) {
        for (byte in data) {
            buf[n++] = byte
            if (n == 64) {
                compress(h, buf, 0)
                n = 0
            }
        }
        count += data.size
    }

    fun digest(): ByteArray {
        val bits = count * 8
        update(byteArrayOf(0x80.toByte()))
        while (n != 56) update(byteArrayOf(0))
        val len = ByteArray(8) { (bits ushr (56 - 8 * it)).toByte() }
        update(len)
        val out = ByteArray(32)
        for (i in 0 until 8) for (j in 0 until 4) out[i * 4 + j] = (h[i] ushr (24 - 8 * j)).toByte()
        h.fill(0)
        buf.fill(0)
        return out
    }

    companion object {
        private val K = longArrayOf(
            0x428a2f98L, 0x71374491L, 0xb5c0fbcfL, 0xe9b5dba5L, 0x3956c25bL, 0x59f111f1L, 0x923f82a4L, 0xab1c5ed5L,
            0xd807aa98L, 0x12835b01L, 0x243185beL, 0x550c7dc3L, 0x72be5d74L, 0x80deb1feL, 0x9bdc06a7L, 0xc19bf174L,
            0xe49b69c1L, 0xefbe4786L, 0x0fc19dc6L, 0x240ca1ccL, 0x2de92c6fL, 0x4a7484aaL, 0x5cb0a9dcL, 0x76f988daL,
            0x983e5152L, 0xa831c66dL, 0xb00327c8L, 0xbf597fc7L, 0xc6e00bf3L, 0xd5a79147L, 0x06ca6351L, 0x14292967L,
            0x27b70a85L, 0x2e1b2138L, 0x4d2c6dfcL, 0x53380d13L, 0x650a7354L, 0x766a0abbL, 0x81c2c92eL, 0x92722c85L,
            0xa2bfe8a1L, 0xa81a664bL, 0xc24b8b70L, 0xc76c51a3L, 0xd192e819L, 0xd6990624L, 0xf40e3585L, 0x106aa070L,
            0x19a4c116L, 0x1e376c08L, 0x2748774cL, 0x34b0bcb5L, 0x391c0cb3L, 0x4ed8aa4aL, 0x5b9cca4fL, 0x682e6ff3L,
            0x748f82eeL, 0x78a5636fL, 0x84c87814L, 0x8cc70208L, 0x90befffaL, 0xa4506cebL, 0xbef9a3f7L, 0xc67178f2L,
        ).map { it.toInt() }.toIntArray()

        fun init(h: IntArray) {
            h[0] = 0x6a09e667L.toInt(); h[1] = 0xbb67ae85L.toInt(); h[2] = 0x3c6ef372L.toInt(); h[3] = 0xa54ff53aL.toInt(); h[4] = 0x510e527fL.toInt(); h[5] = 0x9b05688cL.toInt(); h[6] = 0x1f83d9abL.toInt(); h[7] = 0x5be0cd19L.toInt()
        }

        private val W: ThreadLocal<IntArray> = ThreadLocal.withInitial { IntArray(64) }

        fun compress(h: IntArray, block: ByteArray, off: Int) {
            val w = W.get()!!
            for (i in 0 until 16) {
                val o = off + i * 4
                w[i] = ((block[o].toInt() and 0xff) shl 24) or ((block[o + 1].toInt() and 0xff) shl 16) or
                    ((block[o + 2].toInt() and 0xff) shl 8) or (block[o + 3].toInt() and 0xff)
            }
            for (i in 16 until 64) {
                val x = w[i - 15]
                val y = w[i - 2]
                val s0 = Integer.rotateRight(x, 7) xor Integer.rotateRight(x, 18) xor (x ushr 3)
                val s1 = Integer.rotateRight(y, 17) xor Integer.rotateRight(y, 19) xor (y ushr 10)
                w[i] = w[i - 16] + s0 + w[i - 7] + s1
            }
            var a = h[0]; var b = h[1]; var c = h[2]; var d = h[3]
            var e = h[4]; var f = h[5]; var g = h[6]; var hh = h[7]
            for (i in 0 until 64) {
                val s1 = Integer.rotateRight(e, 6) xor Integer.rotateRight(e, 11) xor Integer.rotateRight(e, 25)
                val ch = (e and f) xor (e.inv() and g)
                val t1 = hh + s1 + ch + K[i] + w[i]
                val s0 = Integer.rotateRight(a, 2) xor Integer.rotateRight(a, 13) xor Integer.rotateRight(a, 22)
                val maj = (a and b) xor (a and c) xor (b and c)
                val t2 = s0 + maj
                hh = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2
            }
            h[0] += a; h[1] += b; h[2] += c; h[3] += d; h[4] += e; h[5] += f; h[6] += g; h[7] += hh
            w.fill(0)
        }
    }
}
