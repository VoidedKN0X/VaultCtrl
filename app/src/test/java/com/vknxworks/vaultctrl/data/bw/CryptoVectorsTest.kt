package com.vknxworks.vaultctrl.data.bw

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * More known-answer tests for the hand-written primitives (security review, 2026-12-15), beyond the single RFC
 * vectors in [CryptoTest]: edge lengths and multi-lane, multi-pass Argon2id.
 *
 * Where the expected values come from (all independent of this code):
 * - Argon2id: the reference implementation's CLI (`argon2` 20190702, phc-winner-argon2), e.g.
 *   `printf 'pässword' | argon2 saltsaltsalt -id -t 4 -k 100 -p 3 -l 65 -r`;
 * - BLAKE2b: Python's hashlib.blake2b (libb2 / the RFC 7693 reference);
 * - PBKDF2-HMAC-SHA256: Python's hashlib.pbkdf2_hmac (OpenSSL);
 * - the Send key: HMAC-SHA256 + HKDF-Expand from the `cryptography` package;
 * - Ed25519 public keys: the `cryptography` package (OpenSSL), on top of the RFC 8032 vectors in LogicTest.
 */
class CryptoVectorsTest {
    private fun hex(s: String): ByteArray = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }

    @Test
    fun argon2idAgainstReference() {
        val pw = "pässword".toByteArray(Charsets.UTF_8)
        val salt = "saltsaltsalt".toByteArray()
        // (t, m KiB, p, tag length) -> tag. Covers one lane, several lanes (odd counts, 16), many passes, a memory
        // size that isn't a multiple of 4 * p (rounded down to whole segments), more than 128 blocks per segment
        // (a second address block in the data-independent part) and tag lengths 4, 33, 64, 65, 100, 128 (H').
        val cases = listOf(
            listOf(1, 8, 1, 32) to "a6f258ab138ce2710ad4448bf299e18ab29a6f6b9a1ae03f726b791c8d214c4b",
            listOf(2, 37, 2, 4) to "ff4b208c",
            listOf(3, 64, 4, 64) to "c655862f687542170791ecdd64205e07fc8ada0657e72fda7e1df7de2cd8fd74f2bfb416f9a475014530e13771b69133a01843cc7577c7207cded8b95cc95c0a",
            listOf(4, 100, 3, 65) to "a292242ab86fcb6f25ae55b3f7b8c30407e8eeef69b67e1d74ce85e430a1f117433cb66ed5e7e5dd650eeb70be4169484e2b48ff26c228cf5ea8563b0a020a1890",
            listOf(2, 256, 8, 128) to "0cf6e2915460932b350d3fb52e1c3a0ca3d63564aec6f8ce82a4eaf6b38c7327f0afcb2021989aaa59f6fcdc484dbcd8969694a0696cd90550b1627ad38dfef1364d0da03781f0e67475b0de1b3bf937c64a45e1eb6db7a51592ddd6065c8265482104f51e98ef43f5ef0d6056bed39c6de39e191cf362c4bc49c1f5e712318d",
            listOf(5, 1024, 16, 100) to "f77e4c6941ac5fafe0c88f98592179fb30fc46469f6b722f92669c6a2c7d9a91212609088c38b873f15abc2e59db716d9686083e67a2e25f860075b2d3bb1650a7452587bd608c513695ed6c720252492e63734791dc7c2e8116ec5c1edb950db313fb93",
            listOf(2, 2048, 1, 33) to "b9a38e7d5a9a61c967a08d9f94c86de71b214b9489a262822d8b5f82570dfa53a6",
            listOf(3, 512, 4, 32) to "f4990d6dba5056debe66c2f025fa4b461607112d076eb734da8121eb1e3c73d7",
        )
        for ((p, expected) in cases) {
            val (t, m, lanes, len) = p
            assertEquals("t=$t m=$m p=$lanes l=$len", expected, Argon2.argon2id(pw, salt, t, m, lanes, len).hex())
        }
    }

    @Test
    fun argon2RefusesSizesThatWouldOverflow() {
        // The memory size times 128 words must fit an Int (the KDF check keeps Bitwarden's 1 GiB maximum anyway).
        val r = runCatching { Argon2.argon2id(ByteArray(1), ByteArray(8), 1, 1 shl 24, 1, 32) }
        assertTrue(r.exceptionOrNull() is IllegalArgumentException)
        // Bitwarden's limits as the KDF check sees them, in MiB: 1024 is the largest allowed.
        assertEquals(CryptoException.Kind.BAD_KDF, runCatching { Kdf.Argon2id(3, 1025, 4).check() }.exceptionOrNull().let { (it as CryptoException).kind })
    }

    @Test
    fun blake2bEdgeLengths() {
        // (message length, digest length) -> digest; message bytes are (i * 7 + 3) & 0xff. Empty input, one byte
        // short of a block, exactly one and two blocks (the last block must not be compressed early), several blocks.
        val cases = listOf(
            Triple(0, 64, "786a02f742015903c6c6fd852552d272912f4740e15847618a86e217f71f5419d25e1031afee585313896444934eb04b903a685b1448b755d56f701afe9be2ce"),
            Triple(1, 1, "02"),
            Triple(127, 64, "71546bbf9110ad184cc60f2eb120fcfd9b4dbbca7a7f1270045b8a23a6a4f4330f65c1f030dd2f5fabc6c57617242c37cf427bd90407fac5b9deffd3ae888c39"),
            Triple(128, 64, "2d9e329f42afa3601d646692b81c13e87fcaff5bf15972e9813d7373cb6d181f9599f4d513d4af4fd6ebd37497aceb29aba5ee23ed764d8510b552bd088814fb"),
            Triple(129, 32, "a34a4e1e03c541dfbf3099c4b6c143c022ced65c28bd7e8a10e0a098461aecf0"),
            Triple(256, 17, "9ccf17e3a08b84448f9aee723c009b4936"),
            Triple(1000, 64, "4bdd2c9cf31d797a81d245c989ffb7515143ca345c66f73087dd5c58bf642bf083ba16894eab79e3b08d5126404d833e7510271b50be36a7b7cbbb46f5c89fac"),
        )
        for ((n, out, expected) in cases) {
            val m = ByteArray(n) { ((it * 7 + 3) and 0xff).toByte() }
            assertEquals("len=$n out=$out", expected, Blake2b(out).apply { update(m) }.digest().hex())
            // Fed in uneven pieces: the same.
            val b = Blake2b(out)
            var i = 0
            while (i < n) { val k = minOf(n - i, 1 + i % 61); b.update(m.copyOfRange(i, i + k)); i += k }
            assertEquals(expected, b.digest().hex())
        }
    }

    @Test
    fun pbkdf2EdgeLengths() {
        // Empty password and salt, a password of exactly one HMAC block (64) and one byte more (hashed first),
        // output lengths 1, 33 and 100 (partial last block), long password and salt.
        fun b(c: Char, n: Int) = ByteArray(n) { c.code.toByte() }
        assertEquals("5ddf839afa2d5fb4be56e1a0f48917617559bef61ec122bfca1c7f75ac8f401d", Pbkdf2Sha256.derive(ByteArray(0), "salt".toByteArray(), 3, 32).hex())
        assertEquals("04933efb18d38dae19b7e629c58bb0f84ddf3790a7a220d816aceefff438b41cbf", Pbkdf2Sha256.derive(b('p', 64), "s".toByteArray(), 2, 33).hex())
        assertEquals("44", Pbkdf2Sha256.derive(b('p', 65), "s".toByteArray(), 2, 1).hex())
        assertEquals(
            "0e0fcbcedb094fc3698545307f76d383972e4374724318b50271c767840ef1658f2c8ee93aa713deaa421f0db512a5bbab87a5d19e38c796af62186977634a929a38ebc392cdb4828e1c9987ec74a69d1b8ef7ca5765b7e36a3b65875f26fb702ebcdd4e",
            Pbkdf2Sha256.derive("pw".toByteArray(), ByteArray(0), 5, 100).hex(),
        )
        assertEquals(
            "245ed2e1a84a7f200e1f3f1637aeaaac4001d58aa1827c384cffc9b8086a510c84b8b45e0bb57be2754928d35e7a98f75d461cc072defbc62fe42e7dc4f00f60",
            Pbkdf2Sha256.derive(b('x', 200), b('y', 119), 7, 64).hex(),
        )
    }

    @Test
    fun sendKeyAgainstIndependentHkdf() {
        val k = SymKey.shareable(ByteArray(16) { it.toByte() }, "send", "send")
        assertArrayEquals(hex("063a955a1c01b4e1aacb7cd359c919b2cb61041c0c05c94c0eb76fb9a9e144b3fbeca074de1437a1a2330ad2833138abf3be2561a3a30ae1f33e15e1a2f7ca04"), k.toBytes())
    }

    @Test
    fun ed25519AgainstOpenSsl() {
        for ((seed, pk) in listOf(
            "00".repeat(32) to "3b6a27bcceb6a42d62a3a8d02a6f0d73653215771de243a63ac048a18b59da29",
            "ff".repeat(32) to "76a1592044a6e4f511265bca73a604d90b0529d1df602be30a19a9257660d1f5",
            (0 until 32).joinToString("") { "%02x".format(it) } to "03a107bff3ce10be1d70dd18e74bc09967e4d6309ba50d5f1ddc8664125531b8",
        )) {
            assertEquals(pk, Ed25519.publicKey(hex(seed)).hex())
        }
    }

    @Test
    fun wrongKeyAndMacPathsNeverDecrypt() {
        val k = SymKey.generate()
        val e = EncString.parse(enc("secret".repeat(5), k)) as EncString.AesCbcHmac // 32 bytes of data
        // A MAC of the wrong length can't even be parsed; a truncated or empty body fails the MAC, not the padding.
        assertEquals(CryptoException.Kind.MAC, runCatching { EncString.AesCbcHmac(e.iv, e.mac, ByteArray(0)).decryptBytes(k) }.exceptionOrNull().let { (it as CryptoException).kind })
        assertEquals(CryptoException.Kind.MAC, runCatching { EncString.AesCbcHmac(e.iv, e.mac, e.data.copyOf(16)).decryptBytes(k) }.exceptionOrNull().let { (it as CryptoException).kind })
        // The right MAC key with another AES key: the MAC passes, the padding (almost surely) fails, nothing leaks.
        val mixed = SymKey.fromBytes(ByteArray(32) { 1 } + k.mac!!)
        val r = runCatching { e.decryptString(mixed) }
        assertTrue(r.isFailure || r.getOrNull() != "secret".repeat(5))
        // An RSA string is never taken as a symmetric one.
        assertEquals(CryptoException.Kind.WRONG_KEY, runCatching { EncString.parse("4.${B64.enc(ByteArray(256))}").decryptBytes(k) }.exceptionOrNull().let { (it as CryptoException).kind })
        // A file buffer with a MAC-less type 0 header is refused with a key that has a MAC part.
        assertEquals(CryptoException.Kind.WRONG_KEY, runCatching { decryptBuffer(byteArrayOf(0) + ByteArray(32), k) }.exceptionOrNull().let { (it as CryptoException).kind })
        // Too short to hold IV + MAC: a parse error.
        assertEquals(CryptoException.Kind.PARSE, runCatching { decryptBuffer(byteArrayOf(2) + ByteArray(48), k) }.exceptionOrNull().let { (it as CryptoException).kind })
    }
}
