package com.vknxworks.vaultctrl.data

import android.os.SystemClock
import com.vknxworks.vaultctrl.data.bw.Account
import com.vknxworks.vaultctrl.data.bw.BwJson
import com.vknxworks.vaultctrl.data.bw.Kdf
import com.vknxworks.vaultctrl.data.bw.KdfGuard
import com.vknxworks.vaultctrl.data.bw.SavedCopy
import com.vknxworks.vaultctrl.data.bw.Session
import com.vknxworks.vaultctrl.data.bw.Store
import com.vknxworks.vaultctrl.data.bw.Tokens
import com.vknxworks.vaultctrl.data.bw.VaultCopy
import com.vknxworks.vaultctrl.data.bw.WrongSecretException
import com.vknxworks.vaultctrl.data.crypto.DataKeyStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * What VaultCtrl keeps on the phone, every file sealed with AES-256-GCM under the data key, which is itself wrapped by
 * a key in the Android Keystore (`files/vault/`, private to the app, never in backups):
 *
 * - `account.bin`: server, e-mail, KDF settings and the account's keys (still encrypted with the master key, as the
 *   server has them);
 * - `tokens.bin`: the access and refresh tokens;
 * - `vault.bin`: the last sync, the offline copy (its items still encrypted with the vault's keys);
 * - `copy.bin`: only after the server said the vault is empty: the last sync before that, with the account's keys of then;
 * - `unlock.bin`: the user key wrapped by the PIN (Bitwarden's pinKeyEncryptedUserKey), by the fingerprint key and,
 *   with "Never" as timeout, by the never-lock key; and the wrong-PIN count.
 *
 * A copy of these files off the phone opens nothing (the Keystore key can't leave it), and the vault inside needs the
 * master password (or PIN, fingerprint) on top. What can't be opened is never taken for empty, never overwritten and
 * never deleted ([VaultFiles]). Every change to the vault goes to the server first, so nothing here exists nowhere else
 * except the PIN and the fingerprint's copy of the key, which are set up again after a login.
 */
class VaultStore(filesDir: File, dataKeys: DataKeyStore, private val clock: () -> Long = { SystemClock.elapsedRealtime() }) : Store {
    private val dir = File(filesDir, "vault").apply { mkdirs() }
    private val files = VaultFiles(dir, filesDir, dataKeys)
    private val lock = Any()

    /** Told when something couldn't be saved. What was there before is still there. */
    @Volatile var onNotSaved: () -> Unit = {}

    private inline fun <T> decode(b: ByteArray, block: (String) -> T?): T? = runCatching { block(b.toString(Charsets.UTF_8)) }.getOrNull()

    private fun account(b: ByteArray) = decode(b) { BwJson.decodeFromString(Account.serializer(), it) }
    private fun tokens(b: ByteArray) = decode(b) { BwJson.decodeFromString(Tokens.serializer(), it) }
    private fun cache(b: ByteArray) = decode(b) { BwJson.parseToJsonElement(it) as? JsonObject }
    private fun copy(b: ByteArray) = decode(b) { BwJson.decodeFromString(VaultCopy.serializer(), it) }
    private fun unlock(b: ByteArray) = decode(b) { BwJson.decodeFromString(UnlockState.serializer(), it) }
    private fun map(b: ByteArray) = decode(b) { BwJson.decodeFromString(MapSerializer(String.serializer(), String.serializer()), it) }

    /** Whether what came out of [name] is what belongs there. */
    private fun check(name: String): (ByteArray) -> Boolean = { b ->
        when (name) {
            ACCOUNT -> account(b)
            TOKENS -> tokens(b)
            CACHE -> cache(b)
            COPY -> copy(b)
            UNLOCK -> unlock(b)
            else -> map(b)
        } != null
    }

    private fun read(name: String): Reading = files.read(name, check(name))

    private fun save(name: String, plain: ByteArray): Boolean = synchronized(lock) { files.write(name, plain, check(name)) }.also { if (!it) onNotSaved() }

    private fun load(name: String): ByteArray? = (read(name) as? Reading.Open)?.plain

    fun hasAccount(): Boolean = files.file(ACCOUNT).exists()

    /** The account, or null when there is none or it can't be opened ([trouble] tells which). */
    fun loadAccount(): Account? = load(ACCOUNT)?.let { b -> account(b).also { b.fill(0) } }

    /**
     * Why the account's files can't be opened, or null when they can. Asks the secure storage again. Tokens, the offline
     * copy or the unlock state being damaged isn't in the way of unlocking ([damaged]); not answering is, for each of them.
     */
    fun trouble(): Trouble? {
        files.askAgain()
        val r = read(ACCOUNT)
        if (r is Reading.Open) r.plain.fill(0)
        // With the key there, only the disk itself can still be in the way of the others.
        if (r !is Reading.Shut) return if (ALL.all(files::answers)) null else Trouble.BUSY
        return r.why
    }

    /** [name] is there and can't be opened. */
    fun damaged(name: String): Boolean = read(name).let { if (it is Reading.Open) it.plain.fill(0); it is Reading.Shut }

    fun loadTokens(): Tokens = load(TOKENS)?.let { b -> tokens(b).also { b.fill(0) } } ?: Tokens()

    fun loadCache(): JsonObject = load(CACHE)?.let(::cache) ?: JsonObject(emptyMap())

    override fun saveAccount(a: Account) = synchronized(lock) {
        if (!hasAccount()) files.renewLostKey()
        save(ACCOUNT, BwJson.encodeToString(Account.serializer(), a).toByteArray(Charsets.UTF_8))
        Unit
    }

    enum class Kept { YES, NO_ANSWER, NOT_WRITTEN }

    /** Whether the account is on the disk and opens: only then does a login outlive the app. */
    fun accountKept(): Kept = when {
        loadAccount() != null -> Kept.YES
        files.noAnswer -> Kept.NO_ANSWER
        else -> Kept.NOT_WRITTEN
    }

    /** The next save asks the secure storage again, however short ago it failed. */
    fun askAgain() = files.askAgain()

    override fun saveTokens(t: Tokens) {
        val b = BwJson.encodeToString(Tokens.serializer(), t).toByteArray(Charsets.UTF_8)
        save(TOKENS, b)
        b.fill(0)
    }

    override fun loadCopy(): SavedCopy = when (val r = read(COPY)) {
        Reading.Absent -> SavedCopy.None
        is Reading.Open -> copy(r.plain)?.let { SavedCopy.Here(it) } ?: SavedCopy.Shut
        is Reading.Shut -> SavedCopy.Shut
    }

    override fun saveCopy(c: VaultCopy): Boolean = save(COPY, BwJson.encodeToString(VaultCopy.serializer(), c).toByteArray(Charsets.UTF_8))

    override fun dropCopy(): Boolean = synchronized(lock) {
        files.forget(COPY)
        !hasCopy()
    }

    /** A copy from before the server said the vault is empty is kept, whether it opens now or not. */
    fun hasCopy(): Boolean = files.file(COPY).exists()

    override fun cacheShut(): Boolean = damaged(CACHE)

    override fun saveCache(v: JsonObject): Boolean = save(CACHE, BwJson.encodeToString(JsonElement.serializer(), v).toByteArray(Charsets.UTF_8))

    // ------------------------------------------------------------------------------------ remembered KDF settings

    /**
     * The key-stretching settings each account last logged in with on this phone (see [KdfGuard]), by a hash of
     * server and e-mail. Kept when you log out, so a later login is still compared; "Forgot PIN" style resets of
     * the app's data remove it with everything else.
     */
    private fun stringMap(name: String): Map<String, String> = load(name)?.let(::map) ?: emptyMap()

    /** Changes one of the maps. Nothing is written while it can't be read because the phone doesn't answer. */
    private fun changeMap(name: String, f: (Map<String, String>) -> Map<String, String>) = synchronized(lock) {
        val r = read(name)
        if (r is Reading.Shut && r.why == Trouble.BUSY) return@synchronized
        val m = (r as? Reading.Open)?.let { map(it.plain) } ?: emptyMap()
        val next = f(m)
        if (next != m) save(name, BwJson.encodeToString(MapSerializer(String.serializer(), String.serializer()), next).toByteArray(Charsets.UTF_8))
    }

    /** Null when this account never logged in here. Throws while the phone doesn't answer: "not known" would skip the comparison. */
    fun rememberedKdf(accountKey: String): Kdf? {
        val r = read(KDF)
        if (r is Reading.Shut && r.why == Trouble.BUSY) {
            files.askAgain()
            throw StorageBusyException()
        }
        return (r as? Reading.Open)?.let { map(it.plain) }?.get(accountKey)?.let(KdfGuard::decode)
    }

    fun rememberKdf(accountKey: String, kdf: Kdf) = changeMap(KDF) { m ->
        val v = KdfGuard.encode(kdf)
        // The newest 20 accounts are plenty.
        if (m[accountKey] == v) m else (m - accountKey).entries.toList().takeLast(19).associate { it.key to it.value } + (accountKey to v)
    }

    // ------------------------------------------------------------------------------------ browsers you confirmed

    /**
     * Browsers whose signing certificate VaultCtrl has no built-in record of and that you confirmed yourself in the
     * autofill screen: package name to the SHA-256 of the certificate it had then (see BrowserTrust). Kept when you
     * log out; a browser that later shows another certificate is asked about again.
     */
    fun confirmedBrowsers(): Map<String, String> = stringMap(BROWSERS)

    fun confirmBrowser(packageName: String, certSha256: String) = changeMap(BROWSERS) { it + (packageName to certSha256) }

    // ------------------------------------------------------------------------------------ unlock state

    /** The unlock state, or null when it is there and can't be read: then no PIN may be tried, for the tries aren't known. */
    fun unlockStateOrNull(): UnlockState? = when (val r = read(UNLOCK)) {
        Reading.Absent -> UnlockState()
        is Reading.Open -> unlock(r.plain).also { r.plain.fill(0) }
        is Reading.Shut -> null
    }

    /** For showing it. Nothing is set up when it can't be read. */
    fun unlockState(): UnlockState = unlockStateOrNull() ?: UnlockState()

    /**
     * Changes the unlock state; null when it wasn't saved (nothing changed then). One that can't be read is left alone,
     * so a wrong-PIN count never goes down that way. Only with [renew], after the master password or a key opened the
     * vault, a damaged one is set aside and begun again, without PIN and fingerprint.
     */
    fun updateUnlock(renew: Boolean = false, f: (UnlockState) -> UnlockState): UnlockState? = synchronized(lock) {
        val r = read(UNLOCK)
        if (r is Reading.Shut && (!renew || r.why == Trouble.BUSY)) {
            onNotSaved()
            return null
        }
        val now = (r as? Reading.Open)?.let { o -> unlock(o.plain).also { o.plain.fill(0) } } ?: UnlockState()
        val u = f(now)
        val b = BwJson.encodeToString(UnlockState.serializer(), u).toByteArray(Charsets.UTF_8)
        val saved = save(UNLOCK, b)
        b.fill(0)
        if (saved) u else null
    }

    /** The PIN-wrapped key while it lives only in memory ("ask for the master password after a restart"). */
    @Volatile private var memoryPin: String? = null

    /** The PIN-wrapped user key, wherever it is kept now. */
    fun pinProtected(): String? {
        val u = unlockState()
        if (!u.pinSet) return null
        if (u.pinProtected.isNotEmpty()) return u.pinProtected
        return memoryPin
    }

    /** False: it wasn't saved, and everything is as it was. */
    fun setPinProtected(wrapped: String?, persistent: Boolean, length: Int, pinEncrypted: String): Boolean {
        updateUnlock(renew = true) {
            it.copy(
                pinSet = wrapped != null,
                pinLength = if (wrapped != null) length else 0,
                pinProtected = if (persistent) wrapped ?: "" else "",
                pinEncrypted = pinEncrypted,
                pinFailures = 0,
            )
        } ?: return false
        memoryPin = if (persistent) null else wrapped
        return true
    }

    /** The account got another key: the PIN, the fingerprint and "Never" hold the old one, which opens nothing now. False: not saved. */
    fun dropOldKey(): Boolean = synchronized(lock) {
        memoryPin = null
        updateUnlock { it.copy(pinSet = false, pinLength = 0, pinProtected = "", pinEncrypted = "", pinFailures = 0, bioWrapped = "", autoWrapped = "") } != null
    }

    /** The memory-only PIN key, made again after a master password unlock. */
    fun setPinMemory(wrapped: String) {
        memoryPin = wrapped
    }

    /** Whether the PIN works after a restart (its key kept in the sealed file). */
    fun pinPersistent(): Boolean = unlockState().pinProtected.isNotEmpty()

    /** Whether the PIN can unlock now (set, its key available, fewer than 5 wrong PINs). */
    fun pinAvailable(): Boolean = pinProtected() != null && unlockState().pinFailures < MAX_PIN_FAILURES && !passwordOnly()

    /** The count of [UnlockState.passwordFailures] while the app runs: with a full phone it can't be saved, and tries would be free. */
    @Volatile private var memoryTries = 0

    private fun passwordTries(): Int = maxOf(memoryTries, unlockState().passwordFailures)

    /** Too many wrong master passwords in a row: PIN, fingerprint and the copy for "Never" open nothing until the right one was used. */
    fun tooManyTries(): Boolean = passwordTries() >= MAX_PASSWORD_FAILURES

    /** [UnlockState.passwordNext] while the app runs. */
    @Volatile private var passwordNext = false

    /** Only the master password opens the vault: after [tooManyTries], or after [askPasswordNext]. */
    fun passwordOnly(): Boolean = tooManyTries() || passwordNext || unlockState().passwordNext

    /**
     * The vault timeout says "Log out", and that would delete what may be the last copy: it only locks, but as after a
     * log-out nothing but the master password opens the vault, also after a restart. When that can't be saved, what the
     * PIN, the fingerprint and "Never" need goes, as it would with a log-out.
     */
    fun askPasswordNext() = synchronized(lock) {
        passwordNext = true
        if (updateUnlock { it.copy(passwordNext = true) } == null) {
            files.forget(UNLOCK)
            memoryPin = null
        }
    }

    /** Counts a try before it's checked, so ending the app meanwhile doesn't give a free one. The count with this try. */
    fun countPasswordTry(): Int = synchronized(lock) { (passwordTries() + 1).also(::setPasswordTries) }

    /** The try of [countPasswordTry] couldn't be checked: it doesn't count. */
    fun uncountPasswordTry() = synchronized(lock) { setPasswordTries((passwordTries() - 1).coerceAtLeast(0)) }

    /** The right master password was used. */
    fun passwordRight() = synchronized(lock) {
        if (passwordTries() > 0) setPasswordTries(0)
        passwordNext = false
        if (unlockState().passwordNext) updateUnlock { it.copy(passwordNext = false) }
        Unit
    }

    enum class PasswordTry { RIGHT, WRONG, LIMIT, NOT_CHECKED }

    /**
     * Runs [check], which throws [WrongSecretException] for a wrong master password, and counts it. It returns whether the
     * password was the one the account has now: an older one, for the saved copy, only takes its own try back. Otherwise
     * someone who knows the old one could go on guessing the new one without end.
     */
    fun tryPassword(s: Session, check: () -> Boolean): PasswordTry {
        // Counting and settling only while logged in. The check itself holds no lock: it is slow, and asks the session for its account.
        val n = s.ifLoggedIn { if (tooManyTries()) 0 else countPasswordTry() } ?: return PasswordTry.NOT_CHECKED
        if (n == 0) return PasswordTry.LIMIT
        val result = runCatching(check)
        return s.ifLoggedIn {
            val e = result.exceptionOrNull()
            when {
                e is WrongSecretException -> if (n >= MAX_PASSWORD_FAILURES) PasswordTry.LIMIT else PasswordTry.WRONG
                e != null -> PasswordTry.NOT_CHECKED.also { uncountPasswordTry() }
                else -> PasswordTry.RIGHT.also { if (result.getOrThrow()) passwordRight() else uncountPasswordTry() }
            }
        } ?: PasswordTry.NOT_CHECKED
    }

    private fun setPasswordTries(n: Int) {
        memoryTries = n
        updateUnlock(renew = n == 0) { it.copy(passwordFailures = n) }
    }

    /** The master password or PIN was just used: the fingerprint may be used for the next 72 hours. */
    fun markSecretUsed(bootCount: Int) {
        updateUnlock(renew = true) { it.copy(secretUsedAt = clock(), secretUsedBoot = bootCount, pinFailures = 0) }
    }

    /** The fingerprint needs the master password or PIN after a phone restart and every 72 hours. */
    fun fingerprintAllowed(bootCount: Int): Boolean {
        val u = unlockState()
        val now = clock()
        return u.bioWrapped.isNotEmpty() && !passwordOnly() && u.secretUsedAt > 0 && u.secretUsedBoot == bootCount && now >= u.secretUsedAt && now - u.secretUsedAt < FINGERPRINT_WINDOW_MS
    }

    /**
     * Deletes everything about the account (logging out). Files are overwritten before they're removed. What was set aside
     * of it earlier goes too: it is all on the server, and old tokens don't belong on a phone you took the account off.
     * Not the account's key-stretching settings and the browsers you confirmed ([KDF], [BROWSERS]).
     */
    fun forgetAll() = synchronized(lock) {
        for (name in ALL) files.forget(name)
        memoryPin = null
        memoryTries = 0
        passwordNext = false
    }

    /** Finishes a [forgetAll] the app was ended in. */
    fun sweep() = files.sweep()

    enum class StartOver { LOG_IN, OPENS_AFTER_ALL, FAILED }

    /**
     * You chose to log in again because the files can't be opened: they are kept under names of their own, with their key,
     * and there is a new key for what comes. The account goes last, so an app that ends halfway asks again.
     */
    fun startOver(): StartOver = synchronized(lock) {
        if (!files.renewKey()) return StartOver.FAILED
        if (trouble() == null) return StartOver.OPENS_AFTER_ALL
        for (name in listOf(KDF, BROWSERS)) if (damaged(name) && !files.setAside(name)) return StartOver.FAILED
        for (name in ALL) if (!files.setAside(name)) return StartOver.FAILED
        memoryPin = null
        return StartOver.LOG_IN
    }

    companion object {
        const val ACCOUNT = "account.bin"
        const val TOKENS = "tokens.bin"
        const val CACHE = "vault.bin"
        const val COPY = "copy.bin"
        const val UNLOCK = "unlock.bin"
        const val KDF = "kdf.bin"
        const val BROWSERS = "browsers.bin"
        /** What belongs to the account. The account itself last. */
        val ALL = listOf(TOKENS, CACHE, COPY, UNLOCK, ACCOUNT)
        const val MAX_PIN_FAILURES = 5
        const val MAX_PASSWORD_FAILURES = 5
        const val FINGERPRINT_WINDOW_MS = 72L * 3600 * 1000
    }
}

/** What the end of the vault timeout does, by the chosen action. */
enum class AtTimeout { LOCK, LOCK_FOR_PASSWORD, LOG_OUT }

/** Logging out deletes what is on the phone. Where that may be the last there is, it's only done when asked for. */
fun atTimeout(action: String, savedCopy: Boolean, mayBeLast: Boolean): AtTimeout = when {
    action != "logout" -> AtTimeout.LOCK
    savedCopy || mayBeLast -> AtTimeout.LOCK_FOR_PASSWORD
    else -> AtTimeout.LOG_OUT
}

/** The phone's secure storage doesn't answer right now. */
class StorageBusyException : Exception("the phone's secure storage didn't answer")

@Serializable
data class UnlockState(
    /** The user key wrapped by the PIN key (kept here only when the PIN works after a restart). */
    val pinProtected: String = "",
    val pinSet: Boolean = false,
    /** The PIN itself, encrypted with the user key, so a memory-only PIN key can be made again after the master password was used (as Bitwarden does). */
    val pinEncrypted: String = "",
    val pinLength: Int = 0,
    val pinFailures: Int = 0,
    /** Wrong master passwords in a row where the open vault asked for it again. Only the right one sets it back. */
    val passwordFailures: Int = 0,
    /** The next unlock takes the master password: see [VaultStore.askPasswordNext]. */
    val passwordNext: Boolean = false,
    /** The user key wrapped by the fingerprint-bound Keystore key (IV ‖ ciphertext, base64). */
    val bioWrapped: String = "",
    /** The user key wrapped by the never-lock Keystore key ("Never" as timeout). */
    val autoWrapped: String = "",
    /** When the master password or PIN was last used (elapsedRealtime) and in which boot (Settings.Global.BOOT_COUNT). */
    val secretUsedAt: Long = 0,
    val secretUsedBoot: Int = -1,
)
