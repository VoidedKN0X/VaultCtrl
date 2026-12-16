package com.vknxworks.vaultctrl.data.bw

import java.security.MessageDigest

/**
 * The server tells VaultCtrl how strongly to stretch the master password before its hash is sent. A hacked or
 * impersonated server could ask for very little stretching and then guess the password from the hash it gets.
 * So VaultCtrl remembers, per account on this phone, the settings it logged in with, and refuses a login for which
 * the server suddenly asks for less ([KdfLoweredException]); you can still go on when you lowered it yourself.
 * Settings below Bitwarden's defaults are accepted (old accounts must stay usable) but pointed out ([belowRecommended]).
 */
object KdfGuard {
    /** Bitwarden's default for new accounts since 2023. */
    const val RECOMMENDED_PBKDF2 = 600_000
    const val RECOMMENDED_ARGON_ITERATIONS = 3
    const val RECOMMENDED_ARGON_MEMORY = 64

    /** Which account on which server: a hash, so the remembered list holds no address or e-mail in the clear. */
    fun accountKey(region: String, base: String, email: String): String {
        val where = if (region == "self") base.trim().trimEnd('/').lowercase() else region
        val d = MessageDigest.getInstance("SHA-256").digest("$where|${email.trim().lowercase()}".toByteArray(Charsets.UTF_8))
        return d.joinToString("") { "%02x".format(it) }
    }

    /** [now] makes guessing the master password cheaper than [before] did. */
    fun weaker(now: Kdf, before: Kdf): Boolean = when (now) {
        is Kdf.Pbkdf2 -> when (before) {
            is Kdf.Pbkdf2 -> now.iterations < before.iterations
            // From Argon2id back to PBKDF2 is a step down unless PBKDF2 is at least at Bitwarden's default.
            is Kdf.Argon2id -> now.iterations < RECOMMENDED_PBKDF2
        }
        is Kdf.Argon2id -> when (before) {
            is Kdf.Pbkdf2 -> false
            is Kdf.Argon2id -> now.iterations < before.iterations || now.memory < before.memory
        }
    }

    fun belowRecommended(k: Kdf): Boolean = when (k) {
        is Kdf.Pbkdf2 -> k.iterations < RECOMMENDED_PBKDF2
        is Kdf.Argon2id -> k.iterations < RECOMMENDED_ARGON_ITERATIONS || k.memory < RECOMMENDED_ARGON_MEMORY
    }

    fun encode(k: Kdf): String = when (k) {
        is Kdf.Pbkdf2 -> "0:${k.iterations}"
        is Kdf.Argon2id -> "1:${k.iterations}:${k.memory}:${k.parallelism}"
    }

    fun decode(s: String): Kdf? {
        val p = s.split(':').map { it.toIntOrNull() ?: return null }
        return when {
            p.size == 2 && p[0] == 0 -> Kdf.Pbkdf2(p[1])
            p.size == 4 && p[0] == 1 -> Kdf.Argon2id(p[1], p[2], p[3])
            else -> null
        }
    }

    /** Throws [KdfLoweredException] when [now] is weaker than what this phone remembers for the account. */
    fun check(now: Kdf, remembered: Kdf?) {
        if (remembered != null && weaker(now, remembered)) throw KdfLoweredException(remembered, now)
    }

    /** "600,000 PBKDF2 rounds" / "Argon2id 3 × 64 MB", for messages. */
    fun describe(k: Kdf): String = when (k) {
        is Kdf.Pbkdf2 -> "PBKDF2 ${"%,d".format(java.util.Locale.ROOT, k.iterations)}"
        is Kdf.Argon2id -> "Argon2id ${k.iterations} × ${k.memory} MB"
    }
}

/** The server asks for weaker key stretching than this phone used before for the account. Nothing was sent. */
class KdfLoweredException(val before: Kdf, val now: Kdf) : Exception("the server asks for weaker key stretching than before")
