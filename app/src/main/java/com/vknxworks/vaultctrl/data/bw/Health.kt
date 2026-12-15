package com.vknxworks.vaultctrl.data.bw

import java.security.MessageDigest
import kotlin.math.ln

/**
 * Vault health (Bitwarden's reports): weak passwords, reused passwords, exposed passwords (Have I Been Pwned,
 * k-anonymity: only the first 5 characters of the SHA-1 leave the phone, with padding so the answer's size says
 * nothing), and websites still on plain http://. A port of VaultCtrl-Linux's `bw/health.rs`.
 *
 * The strength estimate is a small zxcvbn-like scorer (0-4, weak at 2 or less, as Bitwarden): the character classes
 * give the raw size, then common passwords, dictionary words, repeats, runs, keyboard rows and the account's own name
 * or e-mail take most of it away again.
 */
object Health {
    private val COMMON = setOf(
        "123456", "password", "12345678", "qwerty", "123456789", "12345", "1234", "111111", "1234567", "dragon", "123123", "baseball", "abc123", "football", "monkey", "letmein", "696969", "shadow", "master", "666666", "qwertyuiop", "123321",
        "mustang", "1234567890", "michael", "654321", "superman", "1qaz2wsx", "7777777", "121212", "000000", "qazwsx", "123qwe", "killer", "trustno1", "jordan", "jennifer", "zxcvbnm", "asdfgh", "hunter", "buster", "soccer", "harley", "batman",
        "andrew", "tigger", "sunshine", "iloveyou", "2000", "charlie", "robert", "thomas", "hockey", "ranger", "daniel", "starwars", "klaster", "112233", "george", "computer", "michelle", "jessica", "pepper", "1111", "zxcvbn", "555555", "11111111",
        "131313", "freedom", "777777", "pass", "maggie", "159753", "aaaaaa", "ginger", "princess", "joshua", "cheese", "amanda", "summer", "love", "ashley", "nicole", "chelsea", "biteme", "matthew", "access", "yankees", "987654321", "dallas",
        "austin", "thunder", "taylor", "matrix", "welcome", "admin", "passw0rd", "p@ssw0rd", "password1", "password123", "qwerty123", "azerty", "wachtwoord", "motdepasse", "passwort", "hallo123", "bonjour", "welkom", "geheim", "changeme",
    )

    private val ROWS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm", "azertyuiop", "qsdfghjklm", "wxcvbn", "qwertzuiop", "yxcvbnm", "1234567890", "0987654321")

    private fun bits(len: Int, pool: Double): Double = len * (ln(pool) / ln(2.0))

    private fun isPunct(c: Char) = c.code in 33..126 && !c.isLetterOrDigit()

    /** 0 (very weak) to 4 (strong). [userInputs]: the account's e-mail, the item's username and name. */
    fun score(password: String, userInputs: List<String> = emptyList()): Int {
        if (password.isEmpty()) return 0
        val lower = password.lowercase()
        val stripped = lower.trimEnd { it in '0'..'9' || it in "!@#$%^&*.?" }
        if (lower in COMMON || stripped in COMMON) return 0
        val chars = password.toList()
        var pool = 0.0
        if (chars.any { it in 'a'..'z' }) pool += 26
        if (chars.any { it in 'A'..'Z' }) pool += 26
        if (chars.any { it in '0'..'9' }) pool += 10
        if (chars.any { isPunct(it) || it == ' ' }) pool += 33
        if (chars.any { it.code > 127 }) pool += 100
        // Characters that add nothing: repeats and runs (aaaa, abcd, 4321) and keyboard rows count once.
        val lowerChars = lower.toList()
        var effective = 0
        for (i in chars.indices) {
            val rep = i > 0 && chars[i] == chars[i - 1]
            val run = i > 0 && kotlin.math.abs(chars[i].code - chars[i - 1].code) == 1
            val row = i >= 2 && run3(lowerChars, i).let { tri -> ROWS.any { it.contains(tri) } }
            if (!(rep || run || row)) effective++
        }
        val p = maxOf(pool, 10.0)
        var entropy = bits(maxOf(effective, 1), p)
        // Dictionary words (4+ letters) cost roughly 13 bits each instead of their letters.
        var covered = 0
        for (w in Generator.words) if (w.length >= 4 && lower.contains(w)) covered = maxOf(covered, w.length)
        for (c in COMMON) if (c.length >= 4 && lower.contains(c)) covered = maxOf(covered, c.length)
        for (u0 in userInputs) {
            val u = u0.lowercase()
            val local = u.substringBefore('@')
            for (part in listOf(u, local)) if (part.length >= 3 && lower.contains(part)) covered = maxOf(covered, part.length)
        }
        if (covered > 0) {
            entropy -= bits(minOf(covered, effective), p)
            entropy += 13.0
        }
        return when {
            entropy < 28 -> 0
            entropy < 36 -> 1
            entropy < 60 -> 2
            entropy < 80 -> 3
            else -> 4
        }
    }

    /** The three characters ending at [i] (Rust's `chars().skip(i - 2).take(3)`). */
    private fun run3(c: List<Char>, i: Int): String = c.subList(i - 2, minOf(i + 1, c.size)).joinToString("")

    fun weak(password: String, userInputs: List<String> = emptyList()): Boolean = password.isNotEmpty() && score(password, userInputs) <= 2

    private fun liveLogins(items: List<Item>) = items.filter { it.kind == ItemType.LOGIN && it.deleted == null && it.login.password.isNotEmpty() && it.viewPassword }

    /** Item ids with a weak password, with their score. */
    fun weakItems(items: List<Item>, email: String): List<Pair<String, Int>> =
        liveLogins(items).mapNotNull { i -> score(i.login.password, listOf(email, i.login.username, i.name)).takeIf { it <= 2 }?.let { i.id to it } }

    /** Item ids whose password is used more than once, with how often. */
    fun reusedItems(items: List<Item>): List<Pair<String, Int>> {
        val live = liveLogins(items)
        val count = live.groupingBy { it.login.password }.eachCount()
        return live.mapNotNull { i -> count[i.login.password]?.takeIf { it > 1 }?.let { i.id to it } }
    }

    /** Item ids with a website on plain http://. */
    fun unsecuredItems(items: List<Item>): List<String> =
        items.filter { i -> i.kind == ItemType.LOGIN && i.deleted == null && i.login.uris.any { it.uri.trim().lowercase().startsWith("http://") } }.map { it.id }

    /** SHA-1 in upper-case hex, split into the 5-character prefix that is sent and the rest. */
    fun hibpParts(password: String): Pair<String, String> {
        val h = MessageDigest.getInstance("SHA-1").digest(password.toByteArray(Charsets.UTF_8)).joinToString("") { "%02X".format(it) }
        return h.substring(0, 5) to h.substring(5)
    }

    fun countInRange(body: String, suffix: String): Long = body.lineSequence().firstNotNullOfOrNull { l ->
        val parts = l.trim().split(':')
        if (parts.size == 2 && parts[0].equals(suffix, ignoreCase = true)) parts[1].trim().toLongOrNull() else null
    } ?: 0

    /** How often Have I Been Pwned has seen [password] (0: never). Network; blocks. */
    fun pwnedCount(password: String): Long {
        val (prefix, suffix) = hibpParts(password)
        return countInRange(Api.pwnedRange(prefix), suffix)
    }
}
