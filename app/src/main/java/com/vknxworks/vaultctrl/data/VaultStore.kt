package com.vknxworks.vaultctrl.data

import android.content.Context
import android.os.SystemClock
import com.vknxworks.vaultctrl.data.bw.Account
import com.vknxworks.vaultctrl.data.bw.BwJson
import com.vknxworks.vaultctrl.data.bw.Kdf
import com.vknxworks.vaultctrl.data.bw.KdfGuard
import com.vknxworks.vaultctrl.data.bw.Store
import com.vknxworks.vaultctrl.data.bw.Tokens
import com.vknxworks.vaultctrl.data.crypto.DataKeyStore
import com.vknxworks.vaultctrl.data.crypto.SealedFile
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
 * - `unlock.bin`: the user key wrapped by the PIN (Bitwarden's pinKeyEncryptedUserKey), by the fingerprint key and,
 *   with "Never" as timeout, by the never-lock key; and the wrong-PIN count.
 *
 * A copy of these files off the phone opens nothing (the Keystore key can't leave it), and the vault inside needs the
 * master password (or PIN, fingerprint) on top. A sealed file that can't be opened is set aside, never overwritten.
 * Only sealed files are ever read: a plain file in its place is ignored.
 */
class VaultStore(context: Context, private val dataKeys: DataKeyStore) : Store {
    private val dir = File(context.filesDir, "vault").apply { mkdirs() }
    private val lock = Any()

    private fun file(name: String) = File(dir, name)

    /** The data key, or null when the Keystore can't give it (the files then stay as they are). Slow the first time. */
    private fun key(create: Boolean): ByteArray? = dataKeys.get(create)

    private fun save(name: String, plain: ByteArray): Boolean = synchronized(lock) {
        val k = key(create = true) ?: return false
        val f = file(name)
        // Never overwrite a sealed file this key can't open: it belongs to a key that's gone, keep it aside.
        if (f.exists() && SealedFile.isSealed(f) && runCatching { SealedFile.open(k, f.readBytes()) }.isFailure) setAside(f)
        val sealed = SealedFile.sealChecked(k, plain) ?: return false
        return runCatching { SealedFile.writeAtomic(f, File(dir, "$name.tmp"), sealed) }.isSuccess
    }

    private fun load(name: String): ByteArray? = synchronized(lock) {
        val f = file(name)
        if (!f.exists()) return null
        val bytes = runCatching { f.readBytes() }.getOrNull() ?: return null
        if (!SealedFile.isSealed(bytes)) return null
        val k = key(create = false) ?: return null
        return runCatching { SealedFile.open(k, bytes) }.getOrNull()
    }

    private fun setAside(f: File) {
        val aside = File(dir, f.name + ".unreadable")
        aside.delete()
        f.renameTo(aside)
    }

    fun hasAccount(): Boolean = file(ACCOUNT).exists()

    /** The account, or null when there is none or it can't be opened ([unreadable] tells which). */
    fun loadAccount(): Account? = load(ACCOUNT)?.let { b -> runCatching { BwJson.decodeFromString(Account.serializer(), b.toString(Charsets.UTF_8)) }.getOrNull().also { b.fill(0) } }

    /** There is an account file, but it can't be opened (the Keystore key is gone, or the file is damaged). */
    fun unreadable(): Boolean = hasAccount() && loadAccount() == null

    fun loadTokens(): Tokens = load(TOKENS)?.let { b -> runCatching { BwJson.decodeFromString(Tokens.serializer(), b.toString(Charsets.UTF_8)) }.getOrNull().also { b.fill(0) } } ?: Tokens()

    fun loadCache(): JsonObject = load(CACHE)?.let { b -> runCatching { BwJson.parseToJsonElement(b.toString(Charsets.UTF_8)) as? JsonObject }.getOrNull() } ?: JsonObject(emptyMap())

    override fun saveAccount(a: Account) {
        save(ACCOUNT, BwJson.encodeToString(Account.serializer(), a).toByteArray(Charsets.UTF_8))
    }

    override fun saveTokens(t: Tokens) {
        val b = BwJson.encodeToString(Tokens.serializer(), t).toByteArray(Charsets.UTF_8)
        save(TOKENS, b)
        b.fill(0)
    }

    override fun saveCache(v: JsonObject) {
        save(CACHE, BwJson.encodeToString(JsonElement.serializer(), v).toByteArray(Charsets.UTF_8))
    }

    // ------------------------------------------------------------------------------------ remembered KDF settings

    /**
     * The key-stretching settings each account last logged in with on this phone (see [KdfGuard]), by a hash of
     * server and e-mail. Kept when you log out, so a later login is still compared; "Forgot PIN" style resets of
     * the app's data remove it with everything else.
     */
    private fun stringMap(name: String): Map<String, String> = load(name)?.let { b ->
        runCatching { BwJson.decodeFromString(MapSerializer(String.serializer(), String.serializer()), b.toString(Charsets.UTF_8)) }.getOrNull()
    } ?: emptyMap()

    private fun saveStringMap(name: String, m: Map<String, String>) {
        save(name, BwJson.encodeToString(MapSerializer(String.serializer(), String.serializer()), m).toByteArray(Charsets.UTF_8))
    }

    fun rememberedKdf(accountKey: String): Kdf? = stringMap(KDF)[accountKey]?.let(KdfGuard::decode)

    fun rememberKdf(accountKey: String, kdf: Kdf) = synchronized(lock) {
        val m = stringMap(KDF)
        val v = KdfGuard.encode(kdf)
        if (m[accountKey] == v) return@synchronized
        // The newest 20 accounts are plenty.
        saveStringMap(KDF, (m - accountKey).entries.toList().takeLast(19).associate { it.key to it.value } + (accountKey to v))
    }

    // ------------------------------------------------------------------------------------ browsers you confirmed

    /**
     * Browsers whose signing certificate VaultCtrl has no built-in record of and that you confirmed yourself in the
     * autofill screen: package name to the SHA-256 of the certificate it had then (see BrowserTrust). Kept when you
     * log out; a browser that later shows another certificate is asked about again.
     */
    fun confirmedBrowsers(): Map<String, String> = stringMap(BROWSERS)

    fun confirmBrowser(packageName: String, certSha256: String) = synchronized(lock) {
        saveStringMap(BROWSERS, confirmedBrowsers() + (packageName to certSha256))
    }

    // ------------------------------------------------------------------------------------ unlock state

    fun unlockState(): UnlockState = load(UNLOCK)?.let { b -> runCatching { BwJson.decodeFromString(UnlockState.serializer(), b.toString(Charsets.UTF_8)) }.getOrNull().also { b.fill(0) } } ?: UnlockState()

    fun updateUnlock(f: (UnlockState) -> UnlockState): UnlockState = synchronized(lock) {
        val u = f(unlockState())
        val b = BwJson.encodeToString(UnlockState.serializer(), u).toByteArray(Charsets.UTF_8)
        save(UNLOCK, b)
        b.fill(0)
        u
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

    fun setPinProtected(wrapped: String?, persistent: Boolean, length: Int, pinEncrypted: String) {
        memoryPin = if (persistent) null else wrapped
        updateUnlock {
            it.copy(
                pinSet = wrapped != null,
                pinLength = if (wrapped != null) length else 0,
                pinProtected = if (persistent) wrapped ?: "" else "",
                pinEncrypted = pinEncrypted,
                pinFailures = 0,
            )
        }
    }

    /** The memory-only PIN key, made again after a master password unlock. */
    fun setPinMemory(wrapped: String) {
        memoryPin = wrapped
    }

    /** Whether the PIN works after a restart (its key kept in the sealed file). */
    fun pinPersistent(): Boolean = unlockState().pinProtected.isNotEmpty()

    /** Whether the PIN can unlock now (set, its key available, fewer than 5 wrong PINs). */
    fun pinAvailable(): Boolean = pinProtected() != null && unlockState().pinFailures < MAX_PIN_FAILURES

    /** The master password or PIN was just used: the fingerprint may be used for the next 72 hours. */
    fun markSecretUsed(bootCount: Int) {
        updateUnlock { it.copy(secretUsedAt = SystemClock.elapsedRealtime(), secretUsedBoot = bootCount, pinFailures = 0) }
    }

    /** The fingerprint needs the master password or PIN after a phone restart and every 72 hours. */
    fun fingerprintAllowed(bootCount: Int): Boolean {
        val u = unlockState()
        val now = SystemClock.elapsedRealtime()
        return u.bioWrapped.isNotEmpty() && u.secretUsedAt > 0 && u.secretUsedBoot == bootCount && now >= u.secretUsedAt && now - u.secretUsedAt < FINGERPRINT_WINDOW_MS
    }

    /** Deletes everything about the account (logging out). Files are overwritten before they're removed. */
    fun forgetAll() = synchronized(lock) {
        for (name in listOf(ACCOUNT, TOKENS, CACHE, UNLOCK)) {
            val f = file(name)
            if (f.exists()) {
                runCatching { f.writeBytes(ByteArray(f.length().toInt())) }
                f.delete()
            }
            File(dir, "$name.tmp").delete()
        }
        memoryPin = null
    }

    /** Sets aside what can't be opened, so a fresh login can start (the files stay, renamed, for a later key). */
    fun setAsideUnreadable() = synchronized(lock) {
        for (name in listOf(ACCOUNT, TOKENS, CACHE, UNLOCK)) file(name).takeIf { it.exists() }?.let(::setAside)
        dataKeys.discard(keep = true)
    }

    companion object {
        const val ACCOUNT = "account.bin"
        const val TOKENS = "tokens.bin"
        const val CACHE = "vault.bin"
        const val UNLOCK = "unlock.bin"
        const val KDF = "kdf.bin"
        const val BROWSERS = "browsers.bin"
        const val MAX_PIN_FAILURES = 5
        const val FINGERPRINT_WINDOW_MS = 72L * 3600 * 1000
    }
}

@Serializable
data class UnlockState(
    /** The user key wrapped by the PIN key (kept here only when the PIN works after a restart). */
    val pinProtected: String = "",
    val pinSet: Boolean = false,
    /** The PIN itself, encrypted with the user key, so a memory-only PIN key can be made again after the master password was used (as Bitwarden does). */
    val pinEncrypted: String = "",
    val pinLength: Int = 0,
    val pinFailures: Int = 0,
    /** The user key wrapped by the fingerprint-bound Keystore key (IV ‖ ciphertext, base64). */
    val bioWrapped: String = "",
    /** The user key wrapped by the never-lock Keystore key ("Never" as timeout). */
    val autoWrapped: String = "",
    /** When the master password or PIN was last used (elapsedRealtime) and in which boot (Settings.Global.BOOT_COUNT). */
    val secretUsedAt: Long = 0,
    val secretUsedBoot: Int = -1,
)
