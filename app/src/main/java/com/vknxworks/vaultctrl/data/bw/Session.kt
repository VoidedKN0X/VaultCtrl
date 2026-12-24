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
    fun saveCache(v: JsonObject)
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

class Session private constructor(val api: Api, account: Account, keys: Keys?, raw: JsonObject, private val store: Store) {
    private val lock = Any()
    private var account: Account = account
    @Volatile private var keys: Keys? = keys
    private var raw: JsonObject = raw

    init {
        api.onTokens = { store.saveTokens(it) }
    }

    fun account(): Account = synchronized(lock) { account }
    fun keys(): Keys? = keys
    val unlocked get() = keys != null

    /** Forgets and overwrites the keys (the decrypted vault is the UI's to drop). */
    fun lock() {
        val k = keys
        keys = null
        k?.wipe()
    }

    /** A copy of the user key, for wrapping it with a PIN or the fingerprint key. The caller wipes it. */
    fun userKey(): SymKey? = keys?.user?.copy()

    private fun rawCopy(): JsonObject = synchronized(lock) { raw }

    private fun setUserKey(user: SymKey) {
        val orgs = decryptOrgKeys(rawCopy(), user, account().privateKey)
        val old = keys
        keys = Keys(user, orgs)
        old?.wipe()
    }

    /** The user key from the master password (slow; any thread). Throws for a wrong password. */
    fun checkPassword(password: String): SymKey {
        val a = account()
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
        if (!opens(user)) {
            user.wipe()
            throw WrongSecretException("this key no longer opens the vault: use the master password")
        }
        setUserKey(user)
    }

    private fun opens(user: SymKey): Boolean {
        val pk = account().privateKey
        if (pk != null) return runCatching { decBytes(pk, user).fill(0) }.isSuccess
        val r = rawCopy()
        val probe = r.arr("folders").firstNotNullOfOrNull { it.str("name") }
            ?: r.arr("ciphers").firstOrNull { it.str("organizationId") == null && it.str("key") == null }?.str("name")
            ?: return true
        return runCatching { dec(probe, user) }.isSuccess
    }

    // ------------------------------------------------------------------------------- sync

    fun sync() = applySync(api.sync())

    private fun applySync(v: JsonElement) {
        val o = v as? JsonObject ?: throw ApiException("the server's answer isn't a vault")
        if (o.field("ciphers") == null && o.field("profile") == null) throw ApiException("the server's answer isn't a vault")
        val profile = o.obj("profile")
        synchronized(lock) {
            var a = account
            profile.str("email")?.let { a = a.copy(email = it) }
            a = a.copy(
                name = profile.str("name") ?: "",
                userId = profile.str("id") ?: "",
                premium = profile.bool("premium") == true || profile.bool("premiumFromOrganization") == true,
                lastSync = Dates.now(),
            )
            profile.str("key")?.let { a = a.copy(protectedKey = it) }
            profile.str("privateKey")?.let { a = a.copy(privateKey = it) }
            account = a
            raw = o
            store.saveAccount(a)
        }
        store.saveCache(o)
        keys?.user?.copy()?.let { setUserKey(it) }
    }

    /** Everything decrypted (CPU work: call it off the main thread for big vaults). */
    fun vault(): Vault {
        val keys = keys ?: throw LockedException()
        val r = rawCopy()
        val a = account()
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

    private fun decryptOne(raw: JsonObject): Item = decryptItem(raw, keys ?: throw LockedException())

    // ------------------------------------------------------------------------------- items

    /** Creates or updates an item. New organisation items need at least one collection. */
    fun saveItem(item: Item, collections: List<String>): Item {
        val keys = keys ?: throw LockedException()
        var body = encryptItem(item, keys)
        // Newer servers check whose keys encrypted it (Vaultwarden requires the field).
        val uid = account().userId
        if (uid.isNotEmpty()) body = body.with("encryptedFor", JsonPrimitive(uid))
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
        val o = res as? JsonObject
        val id = o.str("id") ?: throw ApiException("the server didn't return the item")
        updateRaw("ciphers", id, o)
        return decryptOne(o!!)
    }

    fun setCollections(id: String, collections: List<String>) {
        val res = api.call("PUT", "/ciphers/${seg(id)}/collections_v2", buildJsonObject { put("collectionIds", JsonArray(collections.map(::JsonPrimitive))) })
        val c = res.obj("cipher")
        updateRaw("ciphers", id, c)
    }

    /** To the trash (kept 30 days by the server). */
    fun trash(id: String) {
        api.call("PUT", "/ciphers/${seg(id)}/delete")
        rawItem(id)?.let { updateRaw("ciphers", id, it.with("deletedDate", JsonPrimitive(Dates.isoNow()))) }
    }

    fun restore(id: String) {
        val res = api.call("PUT", "/ciphers/${seg(id)}/restore")
        if (res is JsonObject && res.isNotEmpty()) updateRaw("ciphers", id, res)
        else rawItem(id)?.let { updateRaw("ciphers", id, it.with("deletedDate", JsonNull)) }
    }

    fun deleteForever(id: String) {
        api.call("DELETE", "/ciphers/${seg(id)}")
        updateRaw("ciphers", id, null)
    }

    // ------------------------------------------------------------------------------- folders

    fun saveFolder(id: String?, name: String) {
        val keys = keys ?: throw LockedException()
        val body = buildJsonObject { put("name", enc(name.trim(), keys.user)) }
        val res = if (id != null) api.call("PUT", "/folders/${seg(id)}", body) else api.call("POST", "/folders", body)
        val fid = res.str("id") ?: throw ApiException("the server didn't return the folder")
        updateRaw("folders", fid, res as JsonObject)
    }

    fun deleteFolder(id: String) {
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
        val keys = keys ?: throw LockedException()
        val ik = itemKey(itemRaw, keys)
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

    fun uploadAttachment(itemId: String, fileName: String, data: ByteArray) {
        val raw = rawItem(itemId) ?: throw ApiException("item not found")
        val keys = keys ?: throw LockedException()
        val ik = itemKey(raw, keys)
        val ak = SymKey.generate()
        try {
            val akb = ak.toBytes()
            val encKey = EncString.encrypt(akb, ik).toString()
            akb.fill(0)
            val encName = enc(fileName, ik)
            val body = encryptBuffer(data, ak)
            val res = api.call("POST", "/ciphers/${seg(itemId)}/attachment/v2", buildJsonObject {
                put("key", encKey); put("fileName", encName); put("fileSize", body.size); put("adminRequest", false)
            })
            val attId = res.str("attachmentId") ?: throw ApiException("the server didn't accept the attachment")
            val url = res.str("url") ?: ""
            if (res.long("fileUploadType") == 1L) api.uploadAzure(url, body)
            else api.upload("/ciphers/${seg(itemId)}/attachment/${seg(attId)}", encName, body)
            res.obj("cipherResponse")?.let { updateRaw("ciphers", itemId, it) }
            // The answer may predate the upload: fetch the item again.
            runCatching { api.call("GET", "/ciphers/${seg(itemId)}") as? JsonObject }.getOrNull()?.let { if (it.isNotEmpty()) updateRaw("ciphers", itemId, it) }
        } finally {
            ik.wipe()
            ak.wipe()
        }
    }

    fun deleteAttachment(itemId: String, attachmentId: String) {
        api.call("DELETE", "/ciphers/${seg(itemId)}/attachment/${seg(attachmentId)}")
        runCatching { api.call("GET", "/ciphers/${seg(itemId)}") as? JsonObject }.getOrNull()?.let { if (it.isNotEmpty()) updateRaw("ciphers", itemId, it) }
    }

    // ------------------------------------------------------------------------------- Send

    /** The link to share: the start for this server, the access id and the key (base64url). */
    fun sendLink(s: Send): String = "${account().urls.send}${s.accessId}/${B64.url(s.secret)}"

    /**
     * Creates or edits a Send. [file]: (name, contents) for a new file Send. [password]: "" keeps the existing one,
     * a value sets it, null removes it.
     */
    fun saveSend(s: Send, file: Pair<String, ByteArray>?, password: String?): Send {
        val keys = keys ?: throw LockedException()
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
                put("key", EncString.encrypt(secret, keys.user).toString())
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
            val res: JsonElement = if (s.id.isEmpty()) {
                if (s.kind == 1) {
                    val (name, data) = file ?: throw ApiException("pick a file")
                    val encName = enc(name, key)
                    val encData = encryptBuffer(data, key)
                    body = body.with("file", buildJsonObject { put("fileName", encName) }).with("fileLength", JsonPrimitive(encData.size))
                    val r = api.call("POST", "/sends/file/v2", body)
                    val send = r.obj("sendResponse") ?: throw ApiException("the server didn't accept the file")
                    val url = r.str("url") ?: ""
                    if (r.long("fileUploadType") == 1L) api.uploadAzure(url, encData) else api.upload(url, encName, encData)
                    send
                } else {
                    api.call("POST", "/sends", body)
                }
            } else {
                // A file Send's file can't change; the server keeps the file part as it is.
                if (s.kind == 1) body = body.with("file", JsonNull)
                val r = api.call("PUT", "/sends/${seg(s.id)}", body)
                if (password == null && s.hasPassword) api.call("PUT", "/sends/${seg(s.id)}/remove-password") else r
            }
            val o = res as? JsonObject
            val id = o.str("id") ?: throw ApiException("the server didn't return the Send")
            updateRaw("sends", id, o)
            return decryptSend(o!!, keys.user)
        } finally {
            key.wipe()
            secret.fill(0)
        }
    }

    fun deleteSend(id: String) {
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

    /** Forgets the keys and tokens (the app deletes what it kept). */
    fun logout() {
        lock()
        api.setTokens(Tokens())
    }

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
