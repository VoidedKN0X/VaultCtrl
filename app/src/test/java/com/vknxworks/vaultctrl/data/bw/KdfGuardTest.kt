package com.vknxworks.vaultctrl.data.bw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class KdfGuardTest {
    @Test fun lowerRoundsAreWeaker() {
        assertTrue(KdfGuard.weaker(Kdf.Pbkdf2(5_000), Kdf.Pbkdf2(600_000)))
        assertFalse(KdfGuard.weaker(Kdf.Pbkdf2(600_000), Kdf.Pbkdf2(600_000)))
        assertFalse(KdfGuard.weaker(Kdf.Pbkdf2(700_000), Kdf.Pbkdf2(600_000)))
    }

    @Test fun changingTheKind() {
        // To Argon2id is never a step down; back to PBKDF2 only at Bitwarden's default or more.
        assertFalse(KdfGuard.weaker(Kdf.Argon2id(3, 64, 4), Kdf.Pbkdf2(2_000_000)))
        assertTrue(KdfGuard.weaker(Kdf.Pbkdf2(100_000), Kdf.Argon2id(3, 64, 4)))
        assertFalse(KdfGuard.weaker(Kdf.Pbkdf2(600_000), Kdf.Argon2id(3, 64, 4)))
        assertTrue(KdfGuard.weaker(Kdf.Argon2id(2, 64, 4), Kdf.Argon2id(3, 64, 4)))
        assertTrue(KdfGuard.weaker(Kdf.Argon2id(3, 16, 4), Kdf.Argon2id(3, 64, 4)))
        assertFalse(KdfGuard.weaker(Kdf.Argon2id(3, 64, 1), Kdf.Argon2id(3, 64, 4)))
    }

    @Test fun checkRefusesOnlyADecrease() {
        KdfGuard.check(Kdf.Pbkdf2(100_000), null) // nothing remembered: an old, weak account still logs in
        KdfGuard.check(Kdf.Pbkdf2(600_000), Kdf.Pbkdf2(100_000))
        val e = assertThrows(KdfLoweredException::class.java) { KdfGuard.check(Kdf.Pbkdf2(5_000), Kdf.Pbkdf2(600_000)) }
        assertEquals(Kdf.Pbkdf2(600_000), e.before)
        assertEquals(Kdf.Pbkdf2(5_000), e.now)
    }

    @Test fun recommended() {
        assertTrue(KdfGuard.belowRecommended(Kdf.Pbkdf2(100_000)))
        assertFalse(KdfGuard.belowRecommended(Kdf.Pbkdf2(600_000)))
        assertFalse(KdfGuard.belowRecommended(Kdf.Argon2id(3, 64, 4)))
        assertTrue(KdfGuard.belowRecommended(Kdf.Argon2id(2, 64, 4)))
    }

    @Test fun rememberedFormRoundTrips() {
        for (k in listOf(Kdf.Pbkdf2(600_000), Kdf.Argon2id(3, 64, 4))) assertEquals(k, KdfGuard.decode(KdfGuard.encode(k)))
        assertNull(KdfGuard.decode("2:1"))
        assertNull(KdfGuard.decode("0:abc"))
        assertNull(KdfGuard.decode(""))
    }

    @Test fun accountKeyIsPerServerAndCaseInsensitive() {
        val a = KdfGuard.accountKey("self", "https://Vault.example.org/", "Sam@Example.org ")
        assertEquals(a, KdfGuard.accountKey("self", "https://vault.example.org", "sam@example.org"))
        assertFalse(a == KdfGuard.accountKey("us", "", "sam@example.org"))
        assertEquals(64, a.length)
        assertEquals("PBKDF2 600,000", KdfGuard.describe(Kdf.Pbkdf2(600_000)))
    }
}
