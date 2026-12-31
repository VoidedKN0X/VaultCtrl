package com.vknxworks.vaultctrl.data.bw

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The generator with Bitwarden's options (bitwarden-generators): passwords (length 5-128, A-Z, a-z, 0-9, !@#$%^&*,
 * minimum numbers and special characters, avoid ambiguous characters), passphrases from EFF's long word list (3-20
 * words, separator, capitalise, include a number) and usernames (random word, plus-addressed e-mail, catch-all
 * e-mail). Randomness: SecureRandom. A port of VaultCtrl-Linux's `bw/generator.rs`; the options have the same JSON
 * names, so settings backups work both ways.
 */
@Serializable
data class GeneratorOptions(
    /** "password", "passphrase" or "username". */
    val kind: String = "password",
    val length: Int = 14,
    val upper: Boolean = true,
    val lower: Boolean = true,
    val numbers: Boolean = true,
    val special: Boolean = false,
    @SerialName("min_numbers") val minNumbers: Int = 1,
    @SerialName("min_special") val minSpecial: Int = 0,
    @SerialName("avoid_ambiguous") val avoidAmbiguous: Boolean = false,
    val words: Int = 6,
    val separator: String = "-",
    val capitalize: Boolean = false,
    @SerialName("include_number") val includeNumber: Boolean = false,
    /** "word", "plus" or "catchall". */
    @SerialName("username_kind") val usernameKind: String = "word",
    @SerialName("username_capitalize") val usernameCapitalize: Boolean = false,
    @SerialName("username_number") val usernameNumber: Boolean = false,
    val email: String = "",
    val domain: String = "",
)

object Generator {
    const val MIN_LENGTH = 5
    const val MAX_LENGTH = 128
    const val MIN_WORDS = 3
    const val MAX_WORDS = 20

    /** EFF's long word list (7776 words), from the app's resources. */
    val words: List<String> by lazy {
        val stream = Generator::class.java.getResourceAsStream("/eff-large-wordlist.txt") ?: error("word list missing")
        stream.bufferedReader().useLines { lines -> lines.map { it.trim() }.filter { it.isNotEmpty() }.toList() }
    }

    /** A password with these options. The length grows to fit the minimums, as in Bitwarden. */
    fun password(o: GeneratorOptions): String {
        val upper = if (o.avoidAmbiguous) "ABCDEFGHJKLMNPQRSTUVWXYZ" else "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        val lower = if (o.avoidAmbiguous) "abcdefghijkmnopqrstuvwxyz" else "abcdefghijklmnopqrstuvwxyz"
        val digits = if (o.avoidAmbiguous) "23456789" else "0123456789"
        val special = "!@#$%^&*"
        var upperOn = o.upper
        val lowerOn = o.lower || (!o.upper && !o.numbers && !o.special)
        if (!lowerOn && !o.upper && !o.numbers && !o.special) upperOn = true
        val minNumbers = if (o.numbers) maxOf(o.minNumbers, 1) else 0
        val minSpecial = if (o.special) maxOf(o.minSpecial, 1) else 0
        val minUpper = if (upperOn) 1 else 0
        val minLower = if (lowerOn) 1 else 0
        val length = maxOf(o.length.coerceIn(MIN_LENGTH, MAX_LENGTH), minNumbers + minSpecial + minUpper + minLower)
        val sets = mutableListOf<String>()
        repeat(minUpper) { sets += upper }
        repeat(minLower) { sets += lower }
        repeat(minNumbers) { sets += digits }
        repeat(minSpecial) { sets += special }
        val all = buildString {
            if (upperOn) append(upper)
            if (lowerOn) append(lower)
            if (o.numbers) append(digits)
            if (o.special) append(special)
        }
        while (sets.size < length) sets += all
        // Fisher-Yates with SecureRandom.
        for (i in sets.size - 1 downTo 1) {
            val j = Rand.int(i + 1)
            val t = sets[i]; sets[i] = sets[j]; sets[j] = t
        }
        return sets.joinToString("") { s -> s[Rand.int(s.length)].toString() }
    }

    private fun capitalize(w: String) = w.replaceFirstChar { it.uppercase() }

    fun passphrase(o: GeneratorOptions): String {
        val list = words
        val n = o.words.coerceIn(MIN_WORDS, MAX_WORDS)
        var ws = List(n) { list[Rand.int(list.size)] }
        if (o.capitalize) ws = ws.map(::capitalize)
        if (o.includeNumber) {
            val i = Rand.int(ws.size)
            ws = ws.toMutableList().also { it[i] = it[i] + Rand.int(10) }
        }
        return ws.joinToString(oneSign(o.separator))
    }

    private fun randomChars(n: Int): String {
        val set = "abcdefghijklmnopqrstuvwxyz0123456789"
        return (0 until n).map { set[Rand.int(set.length)] }.joinToString("")
    }

    fun username(o: GeneratorOptions): String = when (o.usernameKind) {
        "plus" -> {
            val email = o.email.trim()
            val at = email.indexOf('@')
            if (at > 0 && at < email.length - 1) "${email.substring(0, at)}+${randomChars(8)}@${email.substring(at + 1)}" else ""
        }
        "catchall" -> {
            val d = o.domain.trim().trimStart('@')
            if (d.isEmpty()) "" else "${randomChars(8)}@$d"
        }
        else -> {
            var w = words[Rand.int(words.size)]
            if (o.usernameCapitalize) w = capitalize(w)
            if (o.usernameNumber) w += Rand.int(10_000).toString().padStart(4, '0')
            w
        }
    }

    fun generate(o: GeneratorOptions): String = when (o.kind) {
        "passphrase" -> passphrase(o)
        "username" -> username(o)
        else -> password(o)
    }
}

/** The word separator is one sign; one typed beside [had] takes its place. */
fun oneSign(text: String, had: String = ""): String {
    val new = if (had.isNotEmpty() && text != had) text.replaceFirst(had, "") else text
    return if (new.isEmpty()) "" else new.substring(0, new.offsetByCodePoints(0, 1))
}
