package com.vknxworks.vaultctrl.data.bw

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One signed-in account: logging in (master password, two-step login, new-device codes, API key), locking and
 * unlocking (master password, a key from the PIN or the fingerprint), syncing, and every change to the vault
 * (items, folders, collections, attachments, Sends), each encrypted on the phone before it's sent. A port of
 * VaultCtrl-Linux's `bw/session.rs`. Every call that talks to the server blocks: run it on an IO thread.
 *
 * What has to survive a restart goes through [Store]: the account (its keys are still encrypted with the master
 * key), the tokens and the last sync (still encrypted with the vault's keys). The app seals all three again with
 * a key from the Android Keystore before writing them.
 */
@Serializable
data class Account(
    /** "us", "eu" or "self". */
    val region: String = "us",
    val base: String = "",
    val urls: Urls = Urls(),
    val email: String = "",
    val name: String = "",
    val userId: String = "",
    val kdfType: Int = 0,
    val kdfIterations: Int = 600_000,
    val kdfMemory: Int = 64,
    val kdfParallelism: Int = 4,
    /** The master password salt when the server keeps one apart from the e-mail. */
    val salt: String? = null,
    /** The user key, encrypted with the stretched master key. */
    val protectedKey: String = "",
    /** The RSA private key, encrypted with the user key. */
    val privateKey: String? = null,
    val deviceId: String = "",
    val premium: Boolean = false,
    /** Unix seconds of the last successful sync. */
    val lastSync: Long = 0,
    /** The last sync ended with the server refusing this login, or with another account's vault: it may have been set up again. */
    val refused: Boolean = false,
) {
    fun salt(): String = salt ?: email.trim().lowercase()
    fun kdf(): Kdf = if (kdfType == 1) Kdf.Argon2id(kdfIterations, kdfMemory, kdfParallelism) else Kdf.Pbkdf2(kdfIterations)
    fun withKdf(k: Kdf): Account = when (k) {
        is Kdf.Pbkdf2 -> copy(kdfType = 0, kdfIterations = k.iterations)
        is Kdf.Argon2id -> copy(kdfType = 1, kdfIterations = k.iterations, kdfMemory = k.memory, kdfParallelism = k.parallelism)
    }
    /** The server's host, for showing it. */
    fun host(): String = runCatching { java.net.URI(urls.vault).host }.getOrNull() ?: ""
}

/** Where the account, the tokens and the cache are kept (sealed by the app). */
interface Store {
    fun saveAccount(a: Account)
    fun saveTokens(t: Tokens)
    fun saveCache(v: JsonObject): Boolean
    /** The last sync is on the disk and can't be opened now. */
    fun cacheShut(): Boolean

    fun loadCopy(): SavedCopy
    /** False: it isn't on the disk. */
    fun saveCopy(c: VaultCopy): Boolean
    /** False: it is still there. */
    fun dropCopy(): Boolean
}

/**
 * The vault as it was before the server said that it is empty, with the account's keys as they were then: a server that
 * was set up anew, or a key rotation, brings other ones, and this copy must still open with its own master password.
 */
@Serializable
data class VaultCopy(val account: Account, val vault: JsonObject)

sealed interface SavedCopy {
    data object None : SavedCopy
    class Here(val copy: VaultCopy) : SavedCopy
    /** It is there and can't be opened now. */
    data object Shut : SavedCopy
}

/**
 * Everything of [copy] is on the server again: each item by its id, in the trash only if it was there already, not older
 * than the copy's, and with as many attachments. A date that can't be read counts as older.
 */
internal fun allBack(copy: JsonObject, now: JsonObject): Boolean {
    val there = now.arr("ciphers").associateBy { it.str("id") }
    return copy.arr("ciphers").all { old ->
        val new = old.str("id")?.let(there::get) ?: return@all false
        val was = Dates.parse(old.str("revisionDate")) ?: return@all false
        val then = Dates.parse(new.str("revisionDate")) ?: return@all false
        then >= was && (new.str("deletedDate") == null || old.str("deletedDate") != null) && new.arr("attachments").size >= old.arr("attachments").size
    }
}

/** Waiting between the master password and the server's yes: what the next try needs. */
class Pending private constructor(
    val api: Api,
    val region: String,
    val base: String,
    val email: String,
    val kdf: Kdf,
    val salt: String?,
    private val masterKey: ByteArray,
    val hash: String,
) {
    fun login(twoFactor: Triple<Int, String, Boolean>? = null, newDeviceOtp: String? = null): Login = api.loginPassword(email, hash, twoFactor, newDeviceOtp)
    fun sendEmailCode() = api.sendEmailCode(email, hash)
    fun resendNewDeviceCode() = api.resendNewDeviceCode(email, hash)

    internal fun userKey(protected: String): SymKey = decryptUserKey(masterKey, protected)

    /** The master key leaves memory (the login finished or was abandoned). */
    fun wipe() = masterKey.fill(0)

    companion object {
        /** Asks the server for the account's KDF, then derives the master key (slow). */
        fun start(region: String, base: String, deviceId: String, deviceName: String, email: String, password: String, remembered: Kdf? = null): Pending {
            val api = Api(Urls.of(region, base), deviceId, deviceName)
            val (kdf, salt) = api.prelogin(email)
            kdf.check()
            // Before anything derived from the master password leaves the phone.
            KdfGuard.check(kdf, remembered)
            val s = salt ?: email.trim().lowercase()
            val mk = kdfKey(password, s, kdf)
            val hash = masterPasswordHash(mk, password, 1)
            return Pending(api, region, base, email.trim(), kdf, salt, mk, hash)
        }
    }
}

/**
 * One open editor: the encrypted names it has sent for something new. A name is encrypted anew at every save, so its
 * exact text is proof that an entry on the server came from this editor. Only in memory: when the editor closes or the
 * app ends it is forgotten, and saving again makes a second entry rather than touching one that may be another's.
 */
class Draft {
    private val names = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    fun add(name: String) { names += name }
    operator fun contains(name: String?): Boolean = name != null && names.contains(name)
    fun isEmpty(): Boolean = names.isEmpty()
    fun clear() = names.clear()
}

class Session private constructor(val api: Api, account: Account, keys: Keys?, raw: JsonObject, kept: Store) {
    private val lock = Any()
    private val store = UntilLogout(kept)
    private var account: Account = account
    @Volatile private var keys: Keys? = keys
    private var raw: JsonObject = raw

    init {
        api.onTokens = { store.saveTokens(it) }
    }

    fun account(): Account = synchronized(lock) { account }
    val unlocked get() = keys != null

    private val keyChanged = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Whether a sync locked this session for a new account key ([KeyChangedException]). Says so once. */
    fun takeKeyChanged(): Boolean = keyChanged.getAndSet(false)

    /** Forgets and overwrites the keys (the decrypted vault is the UI's to drop). */
    fun lock() = synchronized(keyLock) {
        val k = keys
        keys = null
        k?.wipe()
        Unit
    }

    private val keyLock = Any()

    /** How often the account's key changed: what was encrypted before that isn't sent any more ([sameKey]). Changes under [keyLock]. */
    private var changes = 0

    /** Asked before taking the keys to save with: so at worst a save with the newer key is refused, never one with the older sent. */
    internal fun keyCount(): Int = synchronized(keyLock) { changes }

    /** Right before sending what was encrypted with the keys taken after [since]: a sync may have found another account key meanwhile. */
    internal fun sameKey(since: Int) {
        if (keyCount() != since) throw KeyChangedException()
    }

    /**
     * [block] gets the keys as a copy of its own, overwritten after it: [lock] may come at any moment, and something
     * encrypted with a key that was just overwritten could never be opened again.
     */
    private inline fun <T> withKeys(block: (Keys) -> T): T {
        val mine = synchronized(keyLock) { keys?.copy() } ?: throw LockedException()
        try {
            return block(mine)
        } finally {
            mine.wipe()
        }
    }

    /** A copy of the user key, for wrapping it with a PIN or the fingerprint key. The caller wipes it. */
    fun userKey(): SymKey? = synchronized(keyLock) { keys?.user?.copy() }

    private fun rawCopy(): JsonObject = synchronized(lock) { raw }

    /** [refresh]: only while the vault is still open; it may have been locked meanwhile, and stays so. */
    private fun setUserKey(user: SymKey, refresh: Boolean = false) {
        val new = Keys(user, decryptOrgKeys(rawCopy(), user, account().privateKey))
        synchronized(keyLock) {
            val old = keys
            if (refresh && old == null) new.wipe() else keys = new
            old?.wipe()
        }
    }

    /** The user key from the master password (slow; any thread). Throws for a wrong password. */
    fun checkPassword(password: String, a: Account = account()): SymKey {
        val mk = kdfKey(password, a.salt(), a.kdf())
        try {
            return decryptUserKey(mk, a.protectedKey)
        } catch (e: CryptoException) {
            if (e.kind == CryptoException.Kind.UNSUPPORTED || e.kind == CryptoException.Kind.BAD_KDF) throw e
            throw WrongSecretException()
        } finally {
            mk.fill(0)
        }
    }

    /** Unlocks with the master password (slow). */
    fun unlockWithPassword(password: String) = setUserKey(checkPassword(password))

    /**
     * Unlocks with a user key unwrapped by a PIN or the fingerprint. The key must open the account's own encrypted
     * private key (or, without one, something in the offline copy), so a stale key after a key rotation is refused.
     */
    fun unlockWithKey(user: SymKey) {
        if (anotherKey(account().privateKey, user)) {
            user.wipe()
            throw KeyChangedException()
        }
        if (!opens(user, account(), rawCopy())) {
            user.wipe()
            throw WrongSecretException("this key no longer opens the vault: use the master password")
        }
        setUserKey(user)
    }

    /**
     * The account's own [privateKey] was encrypted with another key than [user]: only when it is whole and its seal
     * doesn't fit. An answer that can't be read says nothing, and must not lock anybody out.
     */
    private fun anotherKey(privateKey: String?, user: SymKey): Boolean {
        val whole = privateKey?.let { runCatching { EncString.parse(it) }.getOrNull() } ?: return false
        return (runCatching { whole.decryptBytes(user).fill(0) }.exceptionOrNull() as? CryptoException)?.kind == CryptoException.Kind.MAC
    }

    private fun opens(user: SymKey, a: Account, r: JsonObject): Boolean {
        val pk = a.privateKey
        if (pk != null) return runCatching { decBytes(pk, user).fill(0) }.isSuccess
        val probe = r.arr("folders").firstNotNullOfOrNull { it.str("name") }
            ?: r.arr("ciphers").firstOrNull { it.str("organizationId") == null && it.str("key") == null }?.str("name")
            ?: return true
        return runCatching { dec(probe, user) }.isSuccess
    }

    // ------------------------------------------------------------------------------- sync

    fun sync() = try {
        applySync(api.sync())
    } catch (e: ApiException) {
        if (e.status == 401 || e is OtherVaultException) synchronized(lock) {
            if (!account.refused) {
                account = account.copy(refused = true)
                store.saveAccount(account)
            }
        }
        throw e
    }

    /** You asked for it yourself: a login the server refused may go out once more. */
    fun allowLogin() = api.allowLogin()

    /** Logging out may delete the last items there are: see [Account.refused]. */
    fun mayBeLast(): Boolean = account().refused && rawCopy().arr("ciphers").isNotEmpty()

    internal fun applySync(v: JsonElement) {
        // This replaces the whole copy on the phone: anything that isn't surely this account's vault is refused.
        val o = v as? JsonObject ?: throw ApiException("the server's answer isn't a vault")
        val profile = o.field("profile") as? JsonObject
        if (o.field("ciphers") !is JsonArray || profile == null) throw ApiException("the server's answer isn't a vault")
        val id = profile.str("id").orEmpty()
        val mine = account().userId
        // A login starts without an id, so a server that was set up anew works again after logging in.
        if (id.isEmpty() || (mine.isNotEmpty() && !id.equals(mine, ignoreCase = true))) throw OtherVaultException()
        val was = account().privateKey
        synchronized(lock) {
            keepCopy(o)
            var a = account
            profile.str("email")?.let { a = a.copy(email = it) }
            a = a.copy(
                name = profile.str("name") ?: "",
                userId = profile.str("id") ?: "",
                premium = profile.bool("premium") == true || profile.bool("premiumFromOrganization") == true,
                lastSync = Dates.now(),
                refused = false,
            )
            profile.str("key")?.let { a = a.copy(protectedKey = it) }
            profile.str("privateKey")?.let { a = a.copy(privateKey = it) }
            account = a
            raw = o
            store.saveAccount(a)
        }
        // Only once the whole vault is on the disk again.
        if (store.saveCache(o)) (store.loadCopy() as? SavedCopy.Here)?.let { if (allBack(it.copy.vault, o)) store.dropCopy() }
        mustSync = false
        val now = account().privateKey
        val user = userKey() ?: run {
            // (Locked, so nobody can tell which key it is: a save still under way doesn't go out.)
            if (now != was) synchronized(keyLock) { changes++ }
            return
        }
        // What would be saved with the key of before, nobody could open any more.
        if (now != was && anotherKey(now, user)) {
            // (Not a newer key: the master password may have opened the vault meanwhile.)
            synchronized(keyLock) {
                changes++
                if (keys?.user?.let { constantTimeEquals(it.enc, user.enc) } == true) lock()
            }
            user.wipe()
            keyChanged.set(true)
            throw KeyChangedException()
        }
        setUserKey(user, refresh = true)
    }

    /**
     * The server says the vault is empty and the phone still has items: they are kept aside first, for the server may have
     * lost its data. The copy goes by itself only once nothing in it can be lost any more ([allBack]).
     */
    private fun keepCopy(answer: JsonObject) {
        val old = rawCopy()
        val saved = store.loadCopy()
        // It may open again later, and nobody can say now what is in it.
        if (answer.arr("ciphers").isEmpty() && old.arr("ciphers").isEmpty() && store.cacheShut()) throw ApiException("the server says this vault is empty, and the copy on this phone can't be read now")
        if (old.arr("ciphers").isNotEmpty() && answer.arr("ciphers").isEmpty()) {
            // Never over an earlier copy. The same one is from a sync that was ended halfway.
            if (saved is SavedCopy.Here && saved.copy.vault == old) return
            if (saved != SavedCopy.None) throw ApiException("the server says this vault is empty, and there is a saved copy already")
            if (!store.saveCopy(VaultCopy(account(), old))) throw ApiException("the server says this vault is empty, and a copy couldn't be saved")
        }
    }

    /** The user key that opens [copy]: the one in use now, or from the [password] it had then. Null: that one is needed. */
    private fun copyKey(copy: VaultCopy, password: String?): SymKey? =
        if (password != null) checkPassword(password, copy.account) else userKey()?.let { k -> if (opens(k, copy.account, copy.vault)) k else null.also { k.wipe() } }

    /** Whether the saved copy has the master password the account has now. */
    fun copyHasPasswordOfNow(): Boolean = (store.loadCopy() as? SavedCopy.Here)?.copy?.account?.protectedKey == account().protectedKey

    /** The saved copy, decrypted; null when there is none, or when it needs the master password it had then. */
    fun copiedVault(password: String? = null): Vault? {
        val copy = (store.loadCopy() as? SavedCopy.Here)?.copy ?: return null
        val user = copyKey(copy, password) ?: return null
        val k = Keys(user, decryptOrgKeys(copy.vault, user, copy.account.privateKey))
        try {
            return vaultOf(copy.vault, copy.account, k)
        } finally {
            k.wipe()
        }
    }

    /** Everything decrypted (CPU work: call it off the main thread for big vaults). */
    fun vault(): Vault = withKeys { vaultOf(rawCopy(), account(), it) }

    private fun vaultOf(r: JsonObject, a: Account, keys: Keys): Vault {
        val items = r.arr("ciphers").mapNotNull { it as? JsonObject }.map { decryptItem(it, keys) }.sortedBy { it.name.lowercase() }
        val folders = r.arr("folders").map { f ->
            Folder(f.str("id") ?: "", f.str("name")?.let { n -> runCatching { dec(n, keys.user) }.getOrNull() } ?: "")
        }.sortedBy { it.name.lowercase() }
        val orgs = r.obj("profile").arr("organizations").map { Organization(it.str("id") ?: "", it.str("name") ?: "", it.bool("enabled") ?: true) }
        val collections = r.arr("collections").map { c ->
            val org = c.str("organizationId") ?: ""
            val name = keys.orgs[org]?.let { k -> c.str("name")?.let { n -> runCatching { dec(n, k) }.getOrNull() } } ?: ""
            Collection(c.str("id") ?: "", org, name, c.bool("readOnly") ?: false, c.bool("hidePasswords") ?: false)
        }.sortedBy { it.name.lowercase() }
        val sends = r.arr("sends").mapNotNull { it as? JsonObject }.map { decryptSend(it, keys.user) }.sortedBy { it.name.lowercase() }
        return Vault(items, folders, collections, orgs, sends, a.email, a.name, a.premium)
    }

    private fun updateRaw(list: String, id: String, new: JsonObject?) {
        val snapshot = synchronized(lock) {
            val key = raw.keyFor(list)
            val arr = (raw[key] as? JsonArray)?.filter { it.str("id") != id }?.toMutableList() ?: mutableListOf()
            if (new != null) arr.add(new)
            raw = raw.with(key, JsonArray(arr))
            raw
        }
        store.saveCache(snapshot)
    }

    private fun rawItem(id: String): JsonObject? = rawCopy().arr("ciphers").firstOrNull { it.str("id") == id } as? JsonObject

    private fun decryptOne(raw: JsonObject): Item = withKeys { decryptItem(raw, it) }

    // ------------------------------------------------------------------------------- changes

    /** A change had an unknown end and the sync after it failed too: no other change goes out before a sync works. */
    @Volatile private var mustSync = false

    /**
     * Runs a change. When it isn't known whether the server carried it out, the vault is synced and [look] says what is
     * there now: its result when the change was done after all, null when that can't be seen. Never sent again by itself.
     */
    private fun <T : Any> change(look: () -> T?, act: () -> T): T {
        if (mustSync) sync()
        try {
            return act()
        } catch (e: UncertainException) {
            mustSync = true
            runCatching { sync() }.onFailure { throw e }
            return look() ?: throw UncertainException(e.why, synced = true)
        }
    }

    /** The JSON object the server gives for a change that worked: with an id, and a name for an item, folder or Send. */
    private fun JsonElement?.expected(id: String = "id"): JsonObject =
        (this as? JsonObject)?.takeIf { !it.str(id).isNullOrEmpty() && (id != "id" || !it.str("name").isNullOrEmpty()) } ?: throw UncertainException(UncertainException.Why.OTHER)

    private fun ids(list: String): Set<String> = rawCopy().arr(list).mapNotNull { it.str("id") }.toSet()

    /** The id of what [name], as it was encrypted for one save, stands on. */
    private fun arrived(list: String, name: String?): String? = name?.let { n -> rawCopy().arr(list).firstOrNull { it.str("name") == n }?.str("id") }

    /**
     * The id of what this very editor made at an earlier try that seemed to fail, or null. Only the encrypted name says
     * so, never an equal name or username: those can belong to another item, and that one must not be written over.
     */
    private fun made(list: String, draft: Draft?): String? {
        if (draft == null || draft.isEmpty()) return null
        sync()
        return rawCopy().arr(list).firstOrNull { it.str("name") in draft }?.str("id")
    }

    /** What couldn't be read is empty here: saving would put that over what the server still has. */
    private fun refuseUnread(broken: Boolean) {
        if (broken) throw ApiException("a part of it can't be read, so it isn't saved")
    }

    // ------------------------------------------------------------------------------- items

    /** Creates or updates [item]; a new one with the [draft] of the editor it was typed in. New organisation items need at least one collection. */
    fun saveItem(item: Item, collections: List<String>, draft: Draft? = null): Item {
        refuseUnread(item.broken)
        if (item.id.isEmpty()) {
            val mine = made("ciphers", draft)?.let(::rawItem)?.let(::decryptOne)
            // Another type or owner can't be given to an item that exists, and one in the trash stays there: that makes a new one.
            if (mine != null && !mine.broken && mine.deleted == null && mine.kind == item.kind && mine.orgId.orEmpty() == item.orgId.orEmpty()) {
                val saved = saveItem(recordHistory(mine, item.copy(id = mine.id, raw = mine.raw), Dates.isoNow()), collections, draft)
                if (!item.orgId.isNullOrEmpty() && saved.collectionIds.toSet() != collections.toSet()) setCollections(saved.id, collections)
                draft?.clear()
                return saved
            }
        }
        val since = keyCount()
        var body = withKeys { encryptItem(item, it) }
        // Newer servers check whose keys encrypted it (Vaultwarden requires the field).
        val uid = account().userId
        if (uid.isNotEmpty()) body = body.with("encryptedFor", JsonPrimitive(uid))
        val name = body.str("name")
        name?.let { draft?.add(it) }
        val look = { arrived("ciphers", name)?.let(::rawItem)?.let(::decryptOne) }
        val act = {
            sameKey(since)
            val res = if (item.id.isEmpty()) {
                if (!item.orgId.isNullOrEmpty()) {
                    if (collections.isEmpty()) throw ApiException("pick at least one collection")
                    api.call("POST", "/ciphers/create", buildJsonObject { put("cipher", body); put("collectionIds", JsonArray(collections.map(::JsonPrimitive))) })
                } else {
                    api.call("POST", "/ciphers", body)
                }
            } else {
                api.call("PUT", "/ciphers/${seg(item.id)}", body)
            }
            val o = res.expected()
            updateRaw("ciphers", o.str("id")!!, o)
            decryptOne(o)
        }
        val saved = change(look, act)
        if (item.id.isEmpty()) draft?.clear()
        return saved
    }

    fun setCollections(id: String, collections: List<String>) = change(
        { vault().items.firstOrNull { it.id == id }?.takeIf { it.collectionIds.toSet() == collections.toSet() }?.let { } },
    ) {
        val res = api.call("PUT", "/ciphers/${seg(id)}/collections_v2", buildJsonObject { put("collectionIds", JsonArray(collections.map(::JsonPrimitive))) })
        // No item in the answer: it's in no collection you can see any more. Only when the server says so.
        val c = (res as? JsonObject).obj("cipher")
        if (c.str("id") == null && (res as? JsonObject).bool("unavailable") != true) throw UncertainException(UncertainException.Why.OTHER)
        updateRaw("ciphers", id, c)
    }

    /** To the trash (kept 30 days by the server). */
    fun trash(id: String) = change({ if (rawItem(id).let { it == null || it.str("deletedDate") != null }) Unit else null }) {
        api.call("PUT", "/ciphers/${seg(id)}/delete")
        rawItem(id)?.let { updateRaw("ciphers", id, it.with("deletedDate", JsonPrimitive(Dates.isoNow()))) }
        Unit
    }

    fun restore(id: String) = change({ rawItem(id)?.takeIf { it.str("deletedDate") == null }?.let { } }) {
        updateRaw("ciphers", id, api.call("PUT", "/ciphers/${seg(id)}/restore").expected())
    }

    fun deleteForever(id: String) = change({ if (rawItem(id) == null) Unit else null }) {
        api.call("DELETE", "/ciphers/${seg(id)}")
        updateRaw("ciphers", id, null)
    }

    // ------------------------------------------------------------------------------- folders

    fun saveFolder(id: String?, name: String, draft: Draft? = null) {
        if (id == null) made("folders", draft)?.let { return saveFolder(it, name) }
        val since = keyCount()
        val encName = withKeys { enc(name.trim(), it.user) }
        if (id == null) draft?.add(encName)
        val body = buildJsonObject { put("name", encName) }
        val look = { arrived("folders", encName)?.let { } }
        val act = {
            sameKey(since)
            val o = (if (id != null) api.call("PUT", "/folders/${seg(id)}", body) else api.call("POST", "/folders", body)).expected()
            updateRaw("folders", o.str("id")!!, o)
        }
        change(look, act)
        if (id == null) draft?.clear()
    }

    fun deleteFolder(id: String) = change({ if (id !in ids("folders")) Unit else null }) {
        api.call("DELETE", "/folders/${seg(id)}")
        updateRaw("folders", id, null)
        // Its items move to "No folder" on the server; do the same here.
        rawCopy().arr("ciphers").filter { it.str("folderId") == id }.forEach { c ->
            val o = (c as JsonObject).with("folderId", JsonNull)
            o.str("id")?.let { updateRaw("ciphers", it, o) }
        }
    }

    // ------------------------------------------------------------------------------- attachments

    private fun attachmentKey(itemRaw: JsonObject, encKey: String): SymKey {
        val ik = withKeys { itemKey(itemRaw, it) }
        if (encKey.isEmpty()) return ik
        try {
            val b = decBytes(encKey, ik)
            return try { SymKey.fromBytes(b) } finally { b.fill(0) }
        } finally {
            ik.wipe()
        }
    }

    /** Downloads and decrypts an attachment. The caller wipes the bytes when done. */
    fun downloadAttachment(itemId: String, attachmentId: String): ByteArray {
        val raw = rawItem(itemId) ?: throw ApiException("item not found")
        val meta = api.call("GET", "/ciphers/${seg(itemId)}/attachment/${seg(attachmentId)}")
        val url = meta.str("url") ?: throw ApiException("no download address")
        val key = attachmentKey(raw, meta.str("key") ?: "")
        try {
            return decryptBuffer(api.download(url), key)
        } finally {
            key.wipe()
        }
    }

    fun uploadAttachment(itemId: String, fileName: String, data: ByteArray) =
        // The entry is there before the file is, so a sync can't tell whether the file arrived.
        change({ null }) { sendAttachment(itemId, fileName, data) }

    /** Uploads the file for an entry just made. When that doesn't work the entry goes again, so no empty one stays. */
    private fun upload(entry: String, send: () -> Unit) {
        try {
            send()
        } catch (e: ApiException) {
            runCatching { api.call("DELETE", entry) }.onFailure { throw e }
            if (e is KeyChangedException) throw e
            throw ApiException("the file didn't arrive, so nothing was kept")
        }
    }

    private fun sendAttachment(itemId: String, fileName: String, data: ByteArray) {
        val since = keyCount()
        val raw = rawItem(itemId) ?: throw ApiException("item not found")
        val ik = withKeys { itemKey(raw, it) }
        val ak = SymKey.generate()
        try {
            val akb = ak.toBytes()
            val encKey = EncString.encrypt(akb, ik).toString()
            akb.fill(0)
            val encName = enc(fileName, ik)
            val body = encryptBuffer(data, ak)
            sameKey(since)
            val res = api.call("POST", "/ciphers/${seg(itemId)}/attachment/v2", buildJsonObject {
                put("key", encKey); put("fileName", encName); put("fileSize", body.size); put("adminRequest", false)
            })
            val attId = res.expected("attachmentId").str("attachmentId")!!
            val url = res.str("url") ?: ""
            val entry = "/ciphers/${seg(itemId)}/attachment/${seg(attId)}"
            upload(entry) {
                sameKey(since)
                if (res.long("fileUploadType") == 1L) api.uploadAzure(url, body) else api.upload(entry, encName, body)
            }
            res.obj("cipherResponse")?.let { updateRaw("ciphers", itemId, it) }
            // The answer may predate the upload: fetch the item again.
            runCatching { api.call("GET", "/ciphers/${seg(itemId)}") as? JsonObject }.getOrNull()?.let { if (it.str("id") == itemId && it.str("name") != null) updateRaw("ciphers", itemId, it) }
        } finally {
            ik.wipe()
            ak.wipe()
        }
    }

    fun deleteAttachment(itemId: String, attachmentId: String) =
        change({ if (rawItem(itemId).arr("attachments").none { it.str("id") == attachmentId }) Unit else null }) {
            // Older servers answer with nothing, newer ones with the item.
            api.call("DELETE", "/ciphers/${seg(itemId)}/attachment/${seg(attachmentId)}")
            runCatching { api.call("GET", "/ciphers/${seg(itemId)}") as? JsonObject }.getOrNull()?.let { if (it.str("id") == itemId && it.str("name") != null) updateRaw("ciphers", itemId, it) }
            Unit
        }

    // ------------------------------------------------------------------------------- Send

    /** The link to share: the start for this server, the access id and the key (base64url). */
    fun sendLink(s: Send): String = "${account().urls.send}${s.accessId}/${B64.url(s.secret)}"

    /**
     * Creates or edits a Send. [file]: (name, contents) for a new file Send. [password]: "" keeps the existing one,
     * a value sets it, null removes it.
     */
    fun saveSend(s: Send, file: Pair<String, ByteArray>?, password: String?, draft: Draft? = null): Send {
        refuseUnread(s.broken)
        if (s.id.isEmpty() && s.kind == 0) {
            val mine = made("sends", draft)?.let { id -> vault().sends.firstOrNull { it.id == id } }
            if (mine != null && !mine.broken && mine.kind == s.kind) {
                // An empty password field means "none" for something new, but "keep it" for what exists.
                val pw = if (password.isNullOrEmpty()) null else password
                return saveSend(s.copy(id = mine.id, accessId = mine.accessId, secret = mine.secret, hasPassword = mine.hasPassword), file, pw, draft).also { draft?.clear() }
            }
        }
        var name: String? = null
        val look: () -> Send? = {
            val id = arrived("sends", name)
            when {
                id == null -> null
                // Only the entry of a new file Send: whether the file came can't be seen, so it goes again.
                s.kind == 1 && s.id.isEmpty() -> null.also { runCatching { api.call("DELETE", "/sends/${seg(id)}"); updateRaw("sends", id, null) } }
                else -> vault().sends.firstOrNull { it.id == id }?.takeIf { password != null || !it.hasPassword }
            }
        }
        val act = { sendSend(s, file, password) { name = it; if (s.kind == 0) draft?.add(it) } }
        return change(look, act).also { if (s.id.isEmpty()) draft?.clear() }
    }

    private fun sendSend(s: Send, file: Pair<String, ByteArray>?, password: String?, named: (String) -> Unit): Send {
        val since = keyCount()
        val user = userKey() ?: throw LockedException()
        val secret = if (s.secret.size == 16) s.secret.copyOf() else Rand.bytes(16)
        val key = SymKey.shareable(secret, "send", "send")
        try {
            fun opt(v: String): JsonElement = if (v.isEmpty()) JsonNull else JsonPrimitive(enc(v, key))
            val keepPw = password == "" && s.hasPassword
            val pw: JsonElement = if (!password.isNullOrEmpty()) JsonPrimitive(sendPasswordHash(password, secret)) else JsonNull
            val auth = if (keepPw || pw !is JsonNull) 1 else 2
            var body = buildJsonObject {
                put("type", s.kind)
                put("authType", auth)
                put("key", EncString.encrypt(secret, user).toString())
                put("name", enc(s.name, key))
                put("notes", opt(s.notes))
                put("maxAccessCount", s.maxAccess?.let { JsonPrimitive(it) } ?: JsonNull)
                put("expirationDate", js(s.expiration))
                put("deletionDate", s.deletion)
                put("disabled", s.disabled)
                put("hideEmail", s.hideEmail)
                put("password", pw)
                if (s.kind == 0) put("text", buildJsonObject { put("text", opt(s.text)); put("hidden", s.hidden) })
            }
            named(body.str("name")!!)
            val res: JsonElement = if (s.id.isEmpty()) {
                if (s.kind == 1) {
                    val (name, data) = file ?: throw ApiException("pick a file")
                    val encName = enc(name, key)
                    val encData = encryptBuffer(data, key)
                    body = body.with("file", buildJsonObject { put("fileName", encName) }).with("fileLength", JsonPrimitive(encData.size))
                    sameKey(since)
                    val r = api.call("POST", "/sends/file/v2", body)
                    val send = r.obj("sendResponse").expected()
                    val url = r.str("url") ?: ""
                    upload("/sends/${seg(send.str("id")!!)}") {
                        sameKey(since)
                        if (r.long("fileUploadType") == 1L) api.uploadAzure(url, encData) else api.upload(url, encName, encData)
                    }
                    send
                } else {
                    sameKey(since)
                    api.call("POST", "/sends", body)
                }
            } else {
                // A file Send's file can't change; the server keeps the file part as it is.
                if (s.kind == 1) body = body.with("file", JsonNull)
                sameKey(since)
                val r = api.call("PUT", "/sends/${seg(s.id)}", body)
                if (password == null && s.hasPassword) api.call("PUT", "/sends/${seg(s.id)}/remove-password") else r
            }
            val o = res.expected()
            updateRaw("sends", o.str("id")!!, o)
            return decryptSend(o, user)
        } finally {
            user.wipe()
            key.wipe()
            secret.fill(0)
        }
    }

    fun deleteSend(id: String) = change({ if (id !in ids("sends")) Unit else null }) {
        api.call("DELETE", "/sends/${seg(id)}")
        updateRaw("sends", id, null)
    }

    /** Saves everything about the account again: it couldn't be saved after the login. */
    fun keep() {
        store.saveAccount(account())
        store.saveTokens(api.tokens())
        val r = rawCopy()
        if (r.isNotEmpty()) store.saveCache(r)
    }

    /** Forgets the keys and tokens. From here on this session writes nothing any more, whatever answer still comes in. */
    fun logout() {
        store.over = true
        lock()
        api.setTokens(Tokens())
    }

    /**
     * Runs [block] unless this session was logged out; [afterLastWrite] waits for it. Null: logged out.
     *
     * The order of the locks is this session's own [lock] first (a sync saves while it holds it), then the store's, which
     * [block] runs in. So nothing in [block] may ask the session for its account or its items, and nothing slow belongs there.
     */
    fun <T : Any> ifLoggedIn(block: () -> T): T? = synchronized(store) { if (store.over) null else block() }

    /** For deleting what the app kept, after [logout]: a write that was still under way is done by then. */
    fun afterLastWrite(delete: () -> Unit) = synchronized(store) { delete() }

    companion object {
        /** A session for a saved account (locked until one of the unlock methods succeeds). */
        fun resume(account: Account, tokens: Tokens, cache: JsonObject, store: Store, deviceName: String): Session {
            val api = Api(account.urls, account.deviceId, deviceName)
            api.setTokens(tokens)
            return Session(api, account, null, cache, store)
        }

        /** Finishes a password login: decrypts the user key with the master key and keeps the account. */
        fun fromLogin(p: Pending, ok: LoginOk, store: Store): Session {
            val protected = ok.key ?: throw ApiException("the server sent no account key (is this an SSO or key-connector account?)")
            val user = p.userKey(protected)
            p.wipe()
            val account = Account(region = p.region, base = p.base, urls = p.api.urls, email = p.email, salt = p.salt, protectedKey = protected, privateKey = ok.privateKey, deviceId = p.api.deviceId)
                .withKdf(ok.kdf ?: p.kdf)
            store.saveAccount(account)
            store.saveTokens(ok.tokens)
            return Session(p.api, account, Keys(user, emptyMap()), JsonObject(emptyMap()), store)
        }

        /** Logs in with a personal API key; the master password still decrypts the vault (slow). */
        fun fromApiKey(region: String, base: String, deviceId: String, deviceName: String, clientId: String, secret: String, password: String, store: Store, remembered: (String) -> Kdf? = { null }): Session {
            val api = Api(Urls.of(region, base), deviceId, deviceName)
            val ok = (api.loginApiKey(clientId, secret) as? Login.Ok)?.ok ?: throw ApiException("the server asked for more than the API key")
            val sync = api.sync()
            val profile = sync.obj("profile")
            val email = profile.str("email") ?: throw ApiException("no e-mail address in the profile")
            val (kdf, salt) = ok.kdf?.let { it to null } ?: api.prelogin(email)
            kdf.check()
            KdfGuard.check(kdf, remembered(email))
            val protected = ok.key ?: profile.str("key") ?: throw ApiException("the server sent no account key")
            val mk = kdfKey(password, salt ?: email.trim().lowercase(), kdf)
            val user = try {
                decryptUserKey(mk, protected)
            } catch (e: CryptoException) {
                if (e.kind == CryptoException.Kind.UNSUPPORTED) throw e
                throw WrongSecretException()
            } finally {
                mk.fill(0)
            }
            val account = Account(region = region, base = base, urls = api.urls, email = email, salt = salt, protectedKey = protected, privateKey = ok.privateKey ?: profile.str("privateKey"), deviceId = deviceId).withKdf(kdf)
            store.saveAccount(account)
            store.saveTokens(ok.tokens)
            val s = Session(api, account, Keys(user, emptyMap()), JsonObject(emptyMap()), store)
            s.applySync(sync)
            return s
        }

        private fun decryptOrgKeys(raw: JsonObject, user: SymKey, privateKey: String?): Map<String, SymKey> {
            val orgs = HashMap<String, SymKey>()
            val der = privateKey?.let { runCatching { decBytes(it, user) }.getOrNull() } ?: return orgs
            val pk = runCatching { privateKey(der) }.getOrNull()
            der.fill(0)
            if (pk == null) return orgs
            for (o in raw.obj("profile").arr("organizations")) {
                val id = o.str("id") ?: continue
                val k = o.str("key") ?: continue
                val b = runCatching { EncString.parse(k).decryptRsa(pk) }.getOrNull() ?: continue
                runCatching { SymKey.fromBytes(b) }.getOrNull()?.let { orgs[id] = it }
                b.fill(0)
            }
            return orgs
        }

        /** An id from the server, as one URL path segment (nothing that could change the path). */
        internal fun seg(id: String): String {
            require(id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }) { "unexpected id" }
            return id
        }
    }
}

/** One session's way to the [store], which the next account uses too: after the log-out nothing is written through it. */
private class UntilLogout(private val store: Store) : Store {
    @Volatile var over = false

    @Synchronized override fun saveAccount(a: Account) { if (!over) store.saveAccount(a) }
    @Synchronized override fun saveTokens(t: Tokens) { if (!over) store.saveTokens(t) }
    @Synchronized override fun saveCache(v: JsonObject) = !over && store.saveCache(v)
    @Synchronized override fun cacheShut() = store.cacheShut()
    @Synchronized override fun loadCopy() = if (over) SavedCopy.None else store.loadCopy()
    @Synchronized override fun saveCopy(c: VaultCopy) = !over && store.saveCopy(c)
    @Synchronized override fun dropCopy() = !over && store.dropCopy()
}

class OtherVaultException : ApiException("the server's answer is another account's vault")

/** The account got another encryption key elsewhere: the vault was synced, and only the master password opens it now. */
class KeyChangedException : ApiException("the encryption key of this account was changed on another device")

class LockedException : IllegalStateException("locked")

/** Wrong master password or PIN (or a key that doesn't open the vault any more). */
class WrongSecretException(message: String = "wrong master password") : Exception(message)

/**
 * The PIN key wraps the user key like Bitwarden's PIN unlock: the account's KDF over the PIN with the e-mail (salt)
 * as salt, stretched, then AES-256-CBC-HMAC (pinKeyEncryptedUserKey). Slow.
 */
fun pinProtect(pin: String, account: Account, user: SymKey): String {
    val k = kdfKey(pin, account.salt(), account.kdf())
    try {
        return protectUserKey(k, user)
    } finally {
        k.fill(0)
    }
}

/** The user key from the PIN-wrapped key. Throws [WrongSecretException] for a wrong PIN. Slow. */
fun pinUnlock(pin: String, account: Account, protected: String): SymKey {
    val k = kdfKey(pin, account.salt(), account.kdf())
    try {
        return decryptUserKey(k, protected)
    } catch (e: CryptoException) {
        throw WrongSecretException("wrong PIN")
    } finally {
        k.fill(0)
    }
}
