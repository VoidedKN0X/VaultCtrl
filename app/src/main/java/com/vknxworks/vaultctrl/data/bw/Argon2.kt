package com.vknxworks.vaultctrl.data.bw

/**
 * Argon2id version 1.3 (RFC 9106), for accounts whose KDF is Argon2id. Android has no Argon2 of its own and the
 * series adds no native libraries, so it is written out here from the RFC and the reference implementation
 * (BLAKE2b, the BlaMka permutation, data-independent addressing in the first half of the first pass). Lanes
 * are filled in parallel. Checked against RFC 9106's test vector and the Bitwarden SDK's vector.
 */
object Argon2 {
    private const val VERSION = 0x13
    private const val TYPE_ID = 2
    private const val SYNC_POINTS = 4
    private const val QWORDS = 128 // 1024-byte blocks
    private const val ADDRESSES_IN_BLOCK = 128

    /** [memoryKiB] in KiB (1024-byte blocks), as Argon2 counts it. */
    fun argon2id(password: ByteArray, salt: ByteArray, iterations: Int, memoryKiB: Int, parallelism: Int, tagLength: Int, secret: ByteArray = ByteArray(0), ad: ByteArray = ByteArray(0)): ByteArray {
        // The upper bounds keep the block and word counts below in Int range (memoryKiB * 128 words; security review:
        // only the KDF check's 1 GiB maximum stood between a server's numbers and an overflow).
        require(iterations >= 1 && parallelism in 1..0xFFFFFF && memoryKiB >= 8 * parallelism && memoryKiB < (1 shl 24) && tagLength >= 4)
        val h0 = Blake2b(64).apply {
            le32(parallelism); le32(tagLength); le32(memoryKiB); le32(iterations); le32(VERSION); le32(TYPE_ID)
            le32(password.size); update(password)
            le32(salt.size); update(salt)
            le32(secret.size); update(secret)
            le32(ad.size); update(ad)
        }.digest()

        val segment = memoryKiB / (SYNC_POINTS * parallelism)
        val blocks = segment * SYNC_POINTS * parallelism
        val laneLength = segment * SYNC_POINTS
        val mem = try {
            LongArray(blocks * QWORDS)
        } catch (e: OutOfMemoryError) {
            throw CryptoException(CryptoException.Kind.BAD_KDF)
        }
        try {
            val seed = ByteArray(72)
            System.arraycopy(h0, 0, seed, 0, 64)
            for (lane in 0 until parallelism) {
                for (i in 0..1) {
                    putLe32(seed, 64, i)
                    putLe32(seed, 68, lane)
                    val b = hashLong(seed, 1024)
                    val off = (lane * laneLength + i) * QWORDS
                    for (w in 0 until QWORDS) mem[off + w] = readLe64(b, w * 8)
                    b.fill(0)
                }
            }
            seed.fill(0)
            h0.fill(0)

            val ctx = Ctx(mem, laneLength, segment, blocks, iterations, parallelism)
            for (pass in 0 until iterations) {
                for (slice in 0 until SYNC_POINTS) {
                    if (parallelism == 1) {
                        fillSegment(ctx, pass, 0, slice)
                    } else {
                        val errors = arrayOfNulls<Throwable>(parallelism)
                        val threads = (0 until parallelism).map { lane ->
                            Thread { try { fillSegment(ctx, pass, lane, slice) } catch (t: Throwable) { errors[lane] = t } }.also { it.start() }
                        }
                        threads.forEach { it.join() }
                        errors.firstOrNull { it != null }?.let { throw it }
                    }
                }
            }

            val last = LongArray(QWORDS)
            for (lane in 0 until parallelism) {
                val off = (lane * laneLength + laneLength - 1) * QWORDS
                for (w in 0 until QWORDS) last[w] = last[w] xor mem[off + w]
            }
            val lb = ByteArray(1024)
            for (w in 0 until QWORDS) putLe64(lb, w * 8, last[w])
            last.fill(0)
            return hashLong(lb, tagLength).also { lb.fill(0) }
        } finally {
            mem.fill(0)
        }
    }

    private class Ctx(val mem: LongArray, val laneLength: Int, val segment: Int, val blocks: Int, val passes: Int, val lanes: Int)

    private fun fillSegment(c: Ctx, pass: Int, lane: Int, slice: Int) {
        val r = LongArray(QWORDS)
        val tmp = LongArray(QWORDS)
        val independent = pass == 0 && slice < SYNC_POINTS / 2
        val zero = LongArray(QWORDS)
        val input = LongArray(QWORDS)
        val address = LongArray(QWORDS)
        if (independent) {
            input[0] = pass.toLong(); input[1] = lane.toLong(); input[2] = slice.toLong()
            input[3] = c.blocks.toLong(); input[4] = c.passes.toLong(); input[5] = TYPE_ID.toLong()
        }
        var start = 0
        if (pass == 0 && slice == 0) {
            start = 2
            if (independent) nextAddresses(address, input, zero, r, tmp)
        }
        var cur = lane * c.laneLength + slice * c.segment + start
        var prev = if (cur % c.laneLength == 0) cur + c.laneLength - 1 else cur - 1
        for (i in start until c.segment) {
            if (cur % c.laneLength == 1) prev = cur - 1
            val rand: Long = if (independent) {
                if (i % ADDRESSES_IN_BLOCK == 0) nextAddresses(address, input, zero, r, tmp)
                address[i % ADDRESSES_IN_BLOCK]
            } else {
                c.mem[prev * QWORDS]
            }
            var refLane = ((rand ushr 32) % c.lanes).toInt()
            if (pass == 0 && slice == 0) refLane = lane
            val refIndex = indexAlpha(c, pass, slice, i, rand and 0xffffffffL, refLane == lane)
            val ref = c.laneLength * refLane + refIndex
            fillBlock(c.mem, prev * QWORDS, c.mem, ref * QWORDS, c.mem, cur * QWORDS, pass != 0, r, tmp)
            cur++
            prev++
        }
        r.fill(0); tmp.fill(0); address.fill(0)
    }

    private fun indexAlpha(c: Ctx, pass: Int, slice: Int, index: Int, pseudo: Long, sameLane: Boolean): Int {
        val area: Long = if (pass == 0) {
            if (slice == 0) {
                (index - 1).toLong()
            } else if (sameLane) {
                (slice * c.segment + index - 1).toLong()
            } else {
                (slice * c.segment + if (index == 0) -1 else 0).toLong()
            }
        } else if (sameLane) {
            (c.laneLength - c.segment + index - 1).toLong()
        } else {
            (c.laneLength - c.segment + if (index == 0) -1 else 0).toLong()
        }
        var rel = (pseudo * pseudo) ushr 32
        rel = area - 1 - ((area * rel) ushr 32)
        val startPos = if (pass != 0) (if (slice == SYNC_POINTS - 1) 0 else (slice + 1) * c.segment) else 0
        return ((startPos + rel) % c.laneLength).toInt()
    }

    private fun nextAddresses(address: LongArray, input: LongArray, zero: LongArray, r: LongArray, tmp: LongArray) {
        input[6]++
        fillBlock(zero, 0, input, 0, address, 0, false, r, tmp)
        fillBlock(zero, 0, address, 0, address, 0, false, r, tmp)
    }

    /** next = G(prev, ref) (xor the old next from the second pass on, Argon2 1.3). */
    private fun fillBlock(pm: LongArray, prev: Int, rm: LongArray, ref: Int, nm: LongArray, next: Int, withXor: Boolean, r: LongArray, tmp: LongArray) {
        for (i in 0 until QWORDS) {
            r[i] = rm[ref + i] xor pm[prev + i]
            tmp[i] = r[i]
        }
        if (withXor) for (i in 0 until QWORDS) tmp[i] = tmp[i] xor nm[next + i]
        for (i in 0 until 8) {
            val b = i * 16
            p(r, b, b + 1, b + 2, b + 3, b + 4, b + 5, b + 6, b + 7, b + 8, b + 9, b + 10, b + 11, b + 12, b + 13, b + 14, b + 15)
        }
        for (i in 0 until 8) {
            val b = i * 2
            p(r, b, b + 1, b + 16, b + 17, b + 32, b + 33, b + 48, b + 49, b + 64, b + 65, b + 80, b + 81, b + 96, b + 97, b + 112, b + 113)
        }
        for (i in 0 until QWORDS) nm[next + i] = tmp[i] xor r[i]
    }

    private fun p(v: LongArray, a0: Int, a1: Int, a2: Int, a3: Int, a4: Int, a5: Int, a6: Int, a7: Int, a8: Int, a9: Int, a10: Int, a11: Int, a12: Int, a13: Int, a14: Int, a15: Int) {
        gb(v, a0, a4, a8, a12); gb(v, a1, a5, a9, a13); gb(v, a2, a6, a10, a14); gb(v, a3, a7, a11, a15)
        gb(v, a0, a5, a10, a15); gb(v, a1, a6, a11, a12); gb(v, a2, a7, a8, a13); gb(v, a3, a4, a9, a14)
    }

    private fun fBlaMka(x: Long, y: Long): Long = x + y + 2 * (x and 0xffffffffL) * (y and 0xffffffffL)

    private fun gb(v: LongArray, a: Int, b: Int, c: Int, d: Int) {
        v[a] = fBlaMka(v[a], v[b]); v[d] = java.lang.Long.rotateRight(v[d] xor v[a], 32)
        v[c] = fBlaMka(v[c], v[d]); v[b] = java.lang.Long.rotateRight(v[b] xor v[c], 24)
        v[a] = fBlaMka(v[a], v[b]); v[d] = java.lang.Long.rotateRight(v[d] xor v[a], 16)
        v[c] = fBlaMka(v[c], v[d]); v[b] = java.lang.Long.rotateRight(v[b] xor v[c], 63)
    }

    /** H' of RFC 9106: BLAKE2b with any output length. */
    internal fun hashLong(input: ByteArray, outLen: Int): ByteArray {
        val lenBytes = ByteArray(4).also { putLe32(it, 0, outLen) }
        if (outLen <= 64) return Blake2b(outLen).apply { update(lenBytes); update(input) }.digest()
        val out = ByteArray(outLen)
        var v = Blake2b(64).apply { update(lenBytes); update(input) }.digest()
        System.arraycopy(v, 0, out, 0, 32)
        var pos = 32
        val r = (outLen + 31) / 32 - 2
        for (i in 2..r) {
            val n = Blake2b(64).apply { update(v) }.digest()
            v.fill(0)
            v = n
            System.arraycopy(v, 0, out, pos, 32)
            pos += 32
        }
        val lastLen = outLen - 32 * r
        val last = Blake2b(lastLen).apply { update(v) }.digest()
        v.fill(0)
        System.arraycopy(last, 0, out, pos, lastLen)
        last.fill(0)
        return out
    }

    private fun putLe32(b: ByteArray, o: Int, v: Int) {
        b[o] = v.toByte(); b[o + 1] = (v ushr 8).toByte(); b[o + 2] = (v ushr 16).toByte(); b[o + 3] = (v ushr 24).toByte()
    }

    private fun putLe64(b: ByteArray, o: Int, v: Long) {
        for (i in 0 until 8) b[o + i] = (v ushr (8 * i)).toByte()
    }

    internal fun readLe64(b: ByteArray, o: Int): Long {
        var v = 0L
        for (i in 7 downTo 0) v = (v shl 8) or (b[o + i].toLong() and 0xff)
        return v
    }
}

/** BLAKE2b (RFC 7693) without a key, any output length 1-64. */
internal class Blake2b(private val outLen: Int) {
    private val h = LongArray(8)
    private val buf = ByteArray(128)
    private var n = 0
    private var t = 0L

    init {
        require(outLen in 1..64)
        for (i in 0 until 8) h[i] = IV[i]
        h[0] = h[0] xor (0x01010000L or outLen.toLong())
    }

    fun le32(v: Int) = update(byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte()))

    fun update(data: ByteArray) {
        for (byte in data) {
            if (n == 128) {
                t += 128
                compress(false)
                n = 0
            }
            buf[n++] = byte
        }
    }

    fun digest(): ByteArray {
        t += n
        for (i in n until 128) buf[i] = 0
        compress(true)
        val out = ByteArray(outLen)
        for (i in 0 until outLen) out[i] = (h[i / 8] ushr (8 * (i % 8))).toByte()
        h.fill(0)
        buf.fill(0)
        return out
    }

    private fun compress(last: Boolean) {
        val m = LongArray(16) { Argon2.readLe64(buf, it * 8) }
        val v = LongArray(16)
        for (i in 0 until 8) { v[i] = h[i]; v[i + 8] = IV[i] }
        v[12] = v[12] xor t
        if (last) v[14] = v[14].inv()
        for (round in 0 until 12) {
            val s = SIGMA[round % 10]
            g(v, 0, 4, 8, 12, m[s[0]], m[s[1]]); g(v, 1, 5, 9, 13, m[s[2]], m[s[3]])
            g(v, 2, 6, 10, 14, m[s[4]], m[s[5]]); g(v, 3, 7, 11, 15, m[s[6]], m[s[7]])
            g(v, 0, 5, 10, 15, m[s[8]], m[s[9]]); g(v, 1, 6, 11, 12, m[s[10]], m[s[11]])
            g(v, 2, 7, 8, 13, m[s[12]], m[s[13]]); g(v, 3, 4, 9, 14, m[s[14]], m[s[15]])
        }
        for (i in 0 until 8) h[i] = h[i] xor v[i] xor v[i + 8]
        m.fill(0)
        v.fill(0)
    }

    private fun g(v: LongArray, a: Int, b: Int, c: Int, d: Int, x: Long, y: Long) {
        v[a] = v[a] + v[b] + x; v[d] = java.lang.Long.rotateRight(v[d] xor v[a], 32)
        v[c] = v[c] + v[d]; v[b] = java.lang.Long.rotateRight(v[b] xor v[c], 24)
        v[a] = v[a] + v[b] + y; v[d] = java.lang.Long.rotateRight(v[d] xor v[a], 16)
        v[c] = v[c] + v[d]; v[b] = java.lang.Long.rotateRight(v[b] xor v[c], 63)
    }

    private companion object {
        val IV = longArrayOf(
            0x6a09e667f3bcc908uL.toLong(), 0xbb67ae8584caa73buL.toLong(), 0x3c6ef372fe94f82buL.toLong(), 0xa54ff53a5f1d36f1uL.toLong(),
            0x510e527fade682d1uL.toLong(), 0x9b05688c2b3e6c1fuL.toLong(), 0x1f83d9abfb41bd6buL.toLong(), 0x5be0cd19137e2179uL.toLong(),
        )
        val SIGMA = arrayOf(
            intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15),
            intArrayOf(14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3),
            intArrayOf(11, 8, 12, 0, 5, 2, 15, 13, 10, 14, 3, 6, 7, 1, 9, 4),
            intArrayOf(7, 9, 3, 1, 13, 12, 11, 14, 2, 6, 5, 10, 4, 0, 15, 8),
            intArrayOf(9, 0, 5, 7, 2, 4, 10, 15, 14, 1, 11, 12, 6, 8, 3, 13),
            intArrayOf(2, 12, 6, 10, 0, 11, 8, 3, 4, 13, 7, 5, 15, 14, 1, 9),
            intArrayOf(12, 5, 1, 15, 14, 13, 4, 10, 0, 7, 6, 3, 9, 2, 8, 11),
            intArrayOf(13, 11, 7, 14, 12, 1, 3, 9, 5, 0, 15, 4, 8, 6, 2, 10),
            intArrayOf(6, 15, 14, 9, 11, 3, 0, 8, 12, 2, 13, 7, 1, 4, 10, 5),
            intArrayOf(10, 2, 8, 4, 7, 6, 1, 5, 15, 11, 9, 14, 3, 12, 13, 0),
        )
    }
}
