package com.vknxworks.vaultctrl.data.bw

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.spec.MGF1ParameterSpec
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.PSource

/** VaultCtrl-Linux's crypto tests (vectors from the Bitwarden SDK), plus RFC vectors for the hand-written primitives. */
class CryptoTest {
    private fun hex(s: String): ByteArray = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun kind(block: () -> Unit): CryptoException.Kind? = try {
        block(); null
    } catch (e: CryptoException) {
        e.kind
    }

    // Vectors from the Bitwarden SDK (bitwarden-crypto tests).
    @Test
    fun pbkdf2PasswordHash() {
        val kdf = Kdf.Pbkdf2(100_000)
        for (salt in listOf("test@bitwarden.com", "TEST@bitwarden.com", " test@bitwarden.com")) {
            val mk = masterKey("asdfasdf", salt, kdf)
            assertEquals("wmyadRMyBZOH7P/a/ucTCbSghKgdzDpPqUnu/DAVtSw=", masterPasswordHash(mk, "asdfasdf", 1))
        }
    }

    @Test
    fun argon2PasswordHash() {
        val kdf = Kdf.Argon2id(4, 32, 2)
        // The SDK derives with the salt as given here (not an e-mail), so call the KDF directly.
        val mk = kdf.derive("asdfasdf".toByteArray(), "test_salt".toByteArray())
        assertEquals("PR6UjYmjmppTYcdyTiNbAhPJuQQOmynKbdEl1oyi/iQ=", masterPasswordHash(mk, "asdfasdf", 1))
    }

    @Test
    fun argon2idRfc9106() {
        // RFC 9106 section 5.3.
        val tag = Argon2.argon2id(ByteArray(32) { 1 }, ByteArray(16) { 2 }, 3, 32, 4, 32, secret = ByteArray(8) { 3 }, ad = ByteArray(12) { 4 })
        assertArrayEquals(hex("0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659"), tag)
    }

    @Test
    fun blake2bRfc7693() {
        // RFC 7693 appendix A: BLAKE2b-512("abc").
        val h = Blake2b(64).apply { update("abc".toByteArray()) }.digest()
        assertArrayEquals(
            hex("ba80a53f981c4d0d6a2797b69f12f6e94c212f14685ac4b74b12bb6fdbffa2d17d87c5392aab792dc252d5de4533cc9518d38aa8dbf1925ab92386edd4009923"),
            h,
        )
    }

    @Test
    fun pbkdf2Rfc7914() {
        assertArrayEquals(
            hex("55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc49ca9cccf179b645991664b39d77ef317c71b845b1e30bd509112041d3a19783"),
            Pbkdf2Sha256.derive("passwd".toByteArray(), "salt".toByteArray(), 1, 64),
        )
        assertArrayEquals(
            hex("4ddcd8f60b98be21830cee5ef22701f9641a4418d04c0414aeff08876b34ab56a1d425a1225833549adb841b51c9b3176a272bdebba1d078478f62b397f33c8d"),
            Pbkdf2Sha256.derive("Password".toByteArray(), "NaCl".toByteArray(), 80_000, 64),
        )
    }

    @Test
    fun pbkdf2MatchesPlatform() {
        // Long password (hashed first) and long salt (several SHA-256 blocks) against the JDK.
        val pw = "x".repeat(100) + "correct horse"
        val salt = "s".repeat(150).toByteArray()
        val jdk = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pw.toCharArray(), salt, 1234, 256)).encoded
        assertArrayEquals(jdk, Pbkdf2Sha256.derive(pw.toByteArray(), salt, 1234, 32))
    }

    @Test
    fun stretchMatchesSdk() {
        val key = intArrayOf(31, 79, 104, 226, 150, 71, 177, 90, 194, 80, 172, 209, 17, 129, 132, 81, 138, 167, 69, 167, 254, 149, 2, 27, 39, 197, 64, 42, 22, 195, 86, 75).map { it.toByte() }.toByteArray()
        val s = SymKey.stretch(key)
        assertArrayEquals(intArrayOf(111, 31, 178, 45, 238, 152, 37, 114, 143, 215, 124, 83, 135, 173, 195, 23, 142, 134, 120, 249, 61, 132, 163, 182, 113, 197, 189, 204, 188, 21, 237, 96).map { it.toByte() }.toByteArray(), s.enc)
        assertArrayEquals(intArrayOf(221, 127, 206, 234, 101, 27, 202, 38, 86, 52, 34, 28, 78, 28, 185, 16, 48, 61, 127, 166, 209, 247, 194, 87, 232, 26, 48, 85, 193, 249, 179, 155).map { it.toByte() }.toByteArray(), s.mac)
    }

    @Test
    fun parseAndPrint() {
        val s = "2.pMS6/icTQABtulw52pq2lg==|XXbxKxDTh+mWiN1HjH2N1w==|Q6PkuT+KX/axrgN9ubD5Ajk2YNwxQkgs3WJM0S0wtG8="
        assertEquals(s, EncString.parse(s).toString())
        val s0 = "0.pMS6/icTQABtulw52pq2lg==|XXbxKxDTh+mWiN1HjH2N1w=="
        assertEquals(s0, EncString.parse(s0).toString())
        for (bad in listOf(
            "2.AAECAw==|Y3Q=|AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=",
            "2.AAECAwQFBgcICQoLDA0ODw==|Y3Q=|AAECAw==",
            "0.AAECAw==|Y3Q=",
            "2.!!!!|Y3Q=|AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=",
        )) {
            assertEquals(bad, CryptoException.Kind.PARSE, kind { EncString.parse(bad) })
        }
        assertEquals(CryptoException.Kind.UNSUPPORTED, kind { EncString.parse("7.abc") })
    }

    @Test
    fun roundtripAndTamper() {
        val k = SymKey.generate()
        val e = enc("hunter2 ✓", k)
        assertEquals("hunter2 ✓", dec(e, k))
        // Flip a bit of the data: the MAC must catch it.
        val p = EncString.parse(e) as EncString.AesCbcHmac
        val data = p.data.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertEquals(CryptoException.Kind.MAC, kind { EncString.AesCbcHmac(p.iv, p.mac, data).decryptString(k) })
        // A flipped IV or MAC bit too.
        val iv = p.iv.copyOf().also { it[3] = (it[3].toInt() xor 0x80).toByte() }
        assertEquals(CryptoException.Kind.MAC, kind { EncString.AesCbcHmac(iv, p.mac, p.data).decryptString(k) })
        val mac = p.mac.copyOf().also { it[31] = (it[31].toInt() xor 1).toByte() }
        assertEquals(CryptoException.Kind.MAC, kind { EncString.AesCbcHmac(p.iv, mac, p.data).decryptString(k) })
        // Another key fails too.
        assertEquals(CryptoException.Kind.MAC, kind { dec(e, SymKey.generate()) })
        // A type-0 string is refused with a key that has a MAC part.
        assertEquals(CryptoException.Kind.WRONG_KEY, kind { EncString.AesCbc(p.iv, p.data).decryptString(k) })
        // ... and a type-2 string with an AES-only key.
        assertEquals(CryptoException.Kind.WRONG_KEY, kind { p.decryptString(SymKey.fromBytes(ByteArray(32))) })
    }

    @Test
    fun type0WithAesOnlyKey() {
        val k = SymKey.fromBytes(ByteArray(32) { it.toByte() })
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        val iv = ByteArray(16) { 9 }
        c.init(Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(k.enc, "AES"), javax.crypto.spec.IvParameterSpec(iv))
        val s = EncString.AesCbc(iv, c.doFinal("old".toByteArray())).toString()
        assertEquals("old", dec(s, k))
        // Encrypting always needs a MAC key.
        assertEquals(CryptoException.Kind.WRONG_KEY, kind { enc("x", k) })
    }

    @Test
    fun userKeyRoundtrip() {
        val mk = masterKey("correct horse", "Alex@Example.org", Kdf.Pbkdf2(5000))
        val uk = SymKey.generate()
        val p = protectUserKey(mk, uk)
        val back = decryptUserKey(mk, p)
        assertArrayEquals(uk.enc, back.enc)
        assertArrayEquals(uk.mac, back.mac)
        val other = masterKey("correct horse", "alex@example.org ", Kdf.Pbkdf2(5000))
        assertArrayEquals("the e-mail is trimmed and lower-cased", mk, other)
        assertEquals(CryptoException.Kind.MAC, kind { decryptUserKey(masterKey("wrong", "alex@example.org", Kdf.Pbkdf2(5000)), p) })
    }

    @Test
    fun buffers() {
        val k = SymKey.generate()
        val b = encryptBuffer("file contents".toByteArray(), k)
        assertEquals(2.toByte(), b[0])
        assertArrayEquals("file contents".toByteArray(), decryptBuffer(b, k))
        val t = b.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertEquals(CryptoException.Kind.MAC, kind { decryptBuffer(t, k) })
        // A type-0 buffer is refused with a MAC key; type 7 is unsupported.
        assertEquals(CryptoException.Kind.WRONG_KEY, kind { decryptBuffer(byteArrayOf(0) + b.copyOfRange(1, 17) + b.copyOfRange(49, b.size), k) })
        assertEquals(CryptoException.Kind.UNSUPPORTED, kind { decryptBuffer(byteArrayOf(7, 1, 2), k) })
    }

    @Test
    fun kdfLimits() {
        assertEquals(CryptoException.Kind.BAD_KDF, kind { Kdf.Pbkdf2(1000).check() })
        assertEquals(CryptoException.Kind.BAD_KDF, kind { Kdf.Pbkdf2(2_000_001).check() })
        assertEquals(CryptoException.Kind.BAD_KDF, kind { Kdf.Argon2id(1, 64, 4).check() })
        assertEquals(CryptoException.Kind.BAD_KDF, kind { Kdf.Argon2id(3, 4096, 4).check() })
        assertEquals(CryptoException.Kind.BAD_KDF, kind { Kdf.Argon2id(3, 64, 17).check() })
        assertEquals(CryptoException.Kind.BAD_KDF, kind { Kdf.Argon2id(3, 8, 4).check() })
        assertNull(kind { Kdf.Argon2id(3, 64, 4).check() })
        assertNull(kind { Kdf.Pbkdf2(600_000).check() })
        // A hostile server's 1-round PBKDF2 is refused before any work is done.
        assertEquals(CryptoException.Kind.BAD_KDF, kind { masterKey("pw", "a@b.c", Kdf.Pbkdf2(1)) })
        assertEquals(Kdf.Pbkdf2(600_000), Kdf.fromServer(0, null, null, null))
        assertEquals(Kdf.Argon2id(3, 64, 4), Kdf.fromServer(1, null, null, null))
    }

    @Test
    fun shareableKeyIsDeterministic() {
        val a = SymKey.shareable(ByteArray(16) { 7 }, "send", "send")
        val b = SymKey.shareable(ByteArray(16) { 7 }, "send", "send")
        assertArrayEquals(a.enc, b.enc)
        assertFalse(a.enc.contentEquals(SymKey.shareable(ByteArray(16) { 8 }, "send", "send").enc))
    }

    @Test
    fun keyWipe() {
        val k = SymKey.generate()
        k.wipe()
        assertTrue(k.enc.all { it == 0.toByte() } && k.mac!!.all { it == 0.toByte() })
        assertEquals("SymKey(…)", k.toString())
        assertEquals(CryptoException.Kind.UNSUPPORTED, kind { SymKey.fromBytes(ByteArray(80)) })
        assertEquals(CryptoException.Kind.WRONG_KEY, kind { SymKey.fromBytes(ByteArray(16)) })
    }

    @Test
    fun rsaOaep() {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
        val back = privateKey(kp.private.encoded)
        val org = SymKey.generate()
        for ((type, hash, mgf) in listOf(Triple(4, "SHA-1", MGF1ParameterSpec.SHA1), Triple(3, "SHA-256", MGF1ParameterSpec.SHA256))) {
            val c = Cipher.getInstance("RSA/ECB/OAEPPadding")
            c.init(Cipher.ENCRYPT_MODE, kp.public, OAEPParameterSpec(hash, "MGF1", mgf, PSource.PSpecified.DEFAULT))
            val es = EncString.parse("$type.${B64.enc(c.doFinal(org.toBytes()))}")
            val k = SymKey.fromBytes(es.decryptRsa(back))
            assertArrayEquals(org.enc, k.enc)
        }
        try {
            EncString.parse("3.${B64.enc(ByteArray(256))}").decryptRsa(back)
            fail()
        } catch (e: CryptoException) {
            assertEquals(CryptoException.Kind.RSA, e.kind)
        }
    }

    @Test
    fun constantTimeCompare() {
        assertTrue(constantTimeEquals("abc", "abc"))
        assertFalse(constantTimeEquals("abc", "abd"))
        assertFalse(constantTimeEquals("abc", "ab"))
        assertNotEquals(uriChecksum("https://a"), uriChecksum("https://b"))
    }

    @Test
    fun sendPassword() {
        val secret = ByteArray(16) { 1 }
        val h = sendPasswordHash("pw", secret)
        assertEquals(B64.enc(Pbkdf2Sha256.derive("pw".toByteArray(), secret, 100_000, 32)), h)
        assertEquals(44, h.length)
        assertArrayEquals(secret, B64.unurl(B64.url(secret)))
    }
}
