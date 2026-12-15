package com.vknxworks.vaultctrl.data.bw

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.net.URI

/**
 * The vault's contents, decrypted (CipherView, FolderView, CollectionView, SendView in the SDK), and the way back:
 * an edited item encrypted into the request the server takes. A port of VaultCtrl-Linux's `bw/model.rs`.
 *
 * An item keeps the encrypted JSON it came from ([Item.raw]). Saving starts from it, so whatever VaultCtrl doesn't
 * edit (passkeys, an item's own key, newer fields) goes back to the server untouched.
 */
object ItemType {
    const val LOGIN = 1
    const val NOTE = 2
    const val CARD = 3
    const val IDENTITY = 4
    const val SSH_KEY = 5
    const val BANK_ACCOUNT = 6
    const val DRIVERS_LICENSE = 7
    const val PASSPORT = 8

    /** The JSON object holding a type's own fields. */
    fun key(kind: Int): String = when (kind) {
        LOGIN -> "login"
        NOTE -> "secureNote"
        CARD -> "card"
        IDENTITY -> "identity"
        SSH_KEY -> "sshKey"
        BANK_ACCOUNT -> "bankAccount"
        DRIVERS_LICENSE -> "driversLicense"
        PASSPORT -> "passport"
        else -> ""
    }
}

/** The user key and the organisations' keys. */
class Keys(val user: SymKey, val orgs: Map<String, SymKey>) {
    fun forOrg(org: String?): SymKey? = if (org.isNullOrEmpty()) user else orgs[org]

    /** Locking: overwrites every key. */
    fun wipe() {
        user.wipe()
        orgs.values.forEach { it.wipe() }
    }
}

data class Uri(val uri: String = "", /** null: the default (base domain); 0 domain, 1 host, 2 starts with, 3 exact, 4 regex, 5 never. */ val match: Int? = null)

data class LoginData(
    val username: String = "",
    val password: String = "",
    val totp: String = "",
    val uris: List<Uri> = emptyList(),
    val passwordRevision: String = "",
    /** Passkeys stored with the login (kept as they are; VaultCtrl can't use them). */
    val passkeys: Int = 0,
)

data class Card(
    val cardholderName: String = "",
    val brand: String = "",
    val number: String = "",
    val expMonth: String = "",
    val expYear: String = "",
    val code: String = "",
)

val IDENTITY_FIELDS = listOf("title", "firstName", "middleName", "lastName", "address1", "address2", "address3", "city", "state", "postalCode", "country", "company", "email", "phone", "ssn", "username", "passportNumber", "licenseNumber")

data class Identity(val values: Map<String, String> = emptyMap()) {
    operator fun get(k: String): String = values[k] ?: ""
    fun with(k: String, v: String) = Identity(values + (k to v))
    fun fullName(): String = listOf("title", "firstName", "middleName", "lastName").map { get(it) }.filter { it.isNotEmpty() }.joinToString(" ")
}

data class SshKey(val privateKey: String = "", val publicKey: String = "", val fingerprint: String = "")

/** A field of a type VaultCtrl shows as a plain list (bank account, driver's licence, passport). */
data class Extra(val key: String, val value: String)

data class Field(val name: String = "", val value: String = "", /** 0 text, 1 hidden, 2 checkbox, 3 linked. */ val kind: Int = 0, val linkedId: Long? = null)

data class HistoryEntry(val password: String, val lastUsed: String)

data class Attachment(val id: String, val fileName: String, val size: Long, val sizeName: String, /** The attachment's own key, still encrypted with the item's key. */ val key: String)

data class Item(
    val id: String = "",
    val orgId: String? = null,
    val folderId: String? = null,
    val collectionIds: List<String> = emptyList(),
    val kind: Int = ItemType.LOGIN,
    val name: String = "",
    val notes: String = "",
    val favorite: Boolean = false,
    /** Ask for the master password again before showing or copying secrets. */
    val reprompt: Boolean = false,
    val login: LoginData = LoginData(),
    val card: Card = Card(),
    val identity: Identity = Identity(),
    val ssh: SshKey = SshKey(),
    val extra: List<Extra> = emptyList(),
    val fields: List<Field> = emptyList(),
    val history: List<HistoryEntry> = emptyList(),
    val attachments: List<Attachment> = emptyList(),
    val deleted: String? = null,
    val revision: String = "",
    val created: String = "",
    /** The account may change it (false for read-only collections). */
    val edit: Boolean = true,
    /** Passwords may be shown (collections can hide them). */
    val viewPassword: Boolean = true,
    /** Some part couldn't be decrypted. */
    val broken: Boolean = false,
    val raw: JsonObject = JsonObject(emptyMap()),
) {
    /** The second line in lists: the username, the card's brand and last digits, the name… */
    fun subtitle(): String = when (kind) {
        ItemType.LOGIN -> login.username
        ItemType.CARD -> {
            val last = card.number.takeLast(4)
            when {
                card.brand.isNotEmpty() && last.isNotEmpty() -> "${card.brand}, *$last"
                last.isNotEmpty() -> "*$last"
                else -> card.brand
            }
        }
        ItemType.IDENTITY -> identity.fullName()
        ItemType.SSH_KEY -> ssh.fingerprint
        else -> ""
    }

    /** Text a search matches against. */
    fun matches(query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        val hay = mutableListOf(name.lowercase(), subtitle().lowercase())
        if (kind == ItemType.LOGIN) hay += login.uris.map { it.uri.lowercase() }
        if (kind == ItemType.NOTE) hay += notes.lowercase()
        return hay.any { it.contains(q) } || id == q
    }

    /** The host of the first website, for the icon. */
    fun host(): String? = login.uris.firstNotNullOfOrNull { u ->
        val s = u.uri.trim().let { if (it.contains("://")) it else "https://$it" }
        runCatching { URI(s) }.getOrNull()?.takeIf { it.scheme == "http" || it.scheme == "https" }?.host
    }

    val isDeleted get() = deleted != null

    companion object {
        fun new(kind: Int) = Item(kind = kind)
    }
}

data class Folder(val id: String, val name: String)
data class Collection(val id: String, val orgId: String, val name: String, val readOnly: Boolean, val hidePasswords: Boolean)
data class Organization(val id: String, val name: String, val enabled: Boolean)

data class Send(
    val id: String = "",
    val accessId: String = "",
    /** 0 text, 1 file. */
    val kind: Int = 0,
    val name: String = "",
    val notes: String = "",
    val text: String = "",
    val hidden: Boolean = false,
    val fileName: String = "",
    val fileSize: String = "",
    /** The 16-byte secret in the link. */
    val secret: ByteArray = ByteArray(0),
    val maxAccess: Long? = null,
    val accessCount: Long = 0,
    val hasPassword: Boolean = false,
    val disabled: Boolean = false,
    val hideEmail: Boolean = false,
    val revision: String = "",
    val expiration: String? = null,
    val deletion: String = "",
    val broken: Boolean = false,
) {
    override fun equals(other: Any?): Boolean = other is Send && other.id == id && other.revision == revision && other.name == name
    override fun hashCode(): Int = id.hashCode()
}

/** Everything decrypted after a sync. */
data class Vault(
    val items: List<Item> = emptyList(),
    val folders: List<Folder> = emptyList(),
    val collections: List<Collection> = emptyList(),
    val orgs: List<Organization> = emptyList(),
    val sends: List<Send> = emptyList(),
    val email: String = "",
    val name: String = "",
    val premium: Boolean = false,
)

// ---------------------------------------------------------------------------------------- decrypting

private class Dec(val key: SymKey) {
    var broken = false
    fun s(v: JsonElement?, name: String): String {
        val es = v.str(name) ?: return ""
        return try {
            dec(es, key)
        } catch (e: CryptoException) {
            broken = true
            ""
        }
    }
}

/** The key an item is encrypted with: its own key (if it has one) or its organisation's or the user's. */
fun itemKey(raw: JsonElement, keys: Keys): SymKey {
    val base = keys.forOrg(raw.str("organizationId")) ?: throw CryptoException(CryptoException.Kind.WRONG_KEY)
    val k = raw.str("key") ?: return base.copy()
    val b = EncString.parse(k).decryptBytes(base)
    return try { SymKey.fromBytes(b) } finally { b.fill(0) }
}

fun decryptItem(raw: JsonObject, keys: Keys): Item {
    val base = Item(
        id = raw.str("id") ?: "",
        orgId = raw.str("organizationId"),
        folderId = raw.str("folderId"),
        collectionIds = raw.arr("collectionIds").mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
        kind = (raw.long("type") ?: 0).toInt(),
        favorite = raw.bool("favorite") ?: false,
        reprompt = raw.long("reprompt") == 1L,
        deleted = raw.str("deletedDate"),
        revision = raw.str("revisionDate") ?: "",
        created = raw.str("creationDate") ?: "",
        edit = raw.bool("edit") ?: true,
        viewPassword = raw.bool("viewPassword") ?: true,
        raw = raw,
    )
    val key = try {
        itemKey(raw, keys)
    } catch (e: CryptoException) {
        return base.copy(broken = true)
    }
    try {
        val d = Dec(key)
        var it = base.copy(name = d.s(raw, "name"), notes = d.s(raw, "notes"))
        val tk = ItemType.key(it.kind)
        val t: JsonElement? = if (tk.isEmpty()) null else raw.field(tk)
        when (it.kind) {
            ItemType.LOGIN -> it = it.copy(
                login = LoginData(
                    username = d.s(t, "username"),
                    password = d.s(t, "password"),
                    totp = d.s(t, "totp"),
                    passwordRevision = t.str("passwordRevisionDate") ?: "",
                    passkeys = t.arr("fido2Credentials").size,
                    uris = t.arr("uris").map { u -> Uri(d.s(u, "uri"), u.long("match")?.toInt()) },
                ),
            )
            ItemType.CARD -> it = it.copy(card = Card(d.s(t, "cardholderName"), d.s(t, "brand"), d.s(t, "number"), d.s(t, "expMonth"), d.s(t, "expYear"), d.s(t, "code")))
            ItemType.IDENTITY -> it = it.copy(identity = Identity(IDENTITY_FIELDS.associateWith { k -> d.s(t, k) }))
            ItemType.SSH_KEY -> it = it.copy(ssh = SshKey(d.s(t, "privateKey"), d.s(t, "publicKey"), d.s(t, "keyFingerprint")))
            ItemType.NOTE -> {}
            else -> {
                val o = t as? JsonObject
                if (o != null) {
                    it = it.copy(extra = o.entries.mapNotNull { (k, v) ->
                        val s = (v as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull ?: return@mapNotNull null
                        val encrypted = s.contains('|') && runCatching { EncString.parse(s) }.isSuccess
                        Extra(k, if (encrypted) d.s(o, k) else s)
                    })
                }
            }
        }
        it = it.copy(
            fields = raw.arr("fields").map { f -> Field(d.s(f, "name"), d.s(f, "value"), (f.long("type") ?: 0).toInt(), f.long("linkedId")) },
            history = raw.arr("passwordHistory").map { h -> HistoryEntry(d.s(h, "password"), h.str("lastUsedDate") ?: "") }.sortedByDescending { h -> h.lastUsed },
            attachments = raw.arr("attachments").map { a ->
                Attachment(a.str("id") ?: "", d.s(a, "fileName"), (a.long("size") ?: 0).coerceAtLeast(0), a.str("sizeName") ?: "", a.str("key") ?: "")
            },
        )
        return it.copy(broken = d.broken)
    } finally {
        key.wipe()
    }
}

fun decryptSend(raw: JsonObject, user: SymKey): Send {
    var s = Send(
        id = raw.str("id") ?: "",
        accessId = raw.str("accessId") ?: "",
        kind = (raw.long("type") ?: 0).toInt(),
        maxAccess = raw.long("maxAccessCount"),
        accessCount = raw.long("accessCount") ?: 0,
        hasPassword = !raw.str("password").isNullOrEmpty(),
        disabled = raw.bool("disabled") ?: false,
        hideEmail = raw.bool("hideEmail") ?: false,
        revision = raw.str("revisionDate") ?: "",
        expiration = raw.str("expirationDate"),
        deletion = raw.str("deletionDate") ?: "",
    )
    val secret = runCatching { raw.str("key")?.let { decBytes(it, user) } }.getOrNull() ?: return s.copy(broken = true)
    val key = SymKey.shareable(secret, "send", "send")
    try {
        val d = Dec(key)
        s = s.copy(secret = secret, name = d.s(raw, "name"), notes = d.s(raw, "notes"))
        raw.obj("text")?.let { t -> s = s.copy(text = d.s(t, "text"), hidden = t.bool("hidden") ?: false) }
        raw.obj("file")?.let { f -> s = s.copy(fileName = d.s(f, "fileName"), fileSize = f.str("sizeName") ?: "") }
        return s.copy(broken = d.broken)
    } finally {
        key.wipe()
    }
}

// ---------------------------------------------------------------------------------------- encrypting

private fun e(s: String, key: SymKey): JsonElement = if (s.isEmpty()) JsonNull else JsonPrimitive(enc(s, key))

/** The request body for creating or updating [item] (CipherRequestModel). */
fun encryptItem(item: Item, keys: Keys): JsonObject {
    val raw = item.raw
    val org = item.orgId?.takeIf { it.isNotEmpty() }
    val base = keys.forOrg(org) ?: throw CryptoException(CryptoException.Kind.WRONG_KEY)
    // Keep the item's own key while it stays where it is.
    val sameOwner = raw.str("organizationId") == org
    val ownKey = raw.str("key")?.takeIf { sameOwner }
    val k: SymKey = if (ownKey != null) {
        val b = EncString.parse(ownKey).decryptBytes(base)
        try { SymKey.fromBytes(b) } finally { b.fill(0) }
    } else {
        base.copy()
    }
    try {
        val o = LinkedHashMap<String, JsonElement>()
        o["type"] = JsonPrimitive(item.kind)
        o["folderId"] = js(item.folderId?.takeIf { it.isNotEmpty() })
        o["organizationId"] = js(org)
        o["key"] = js(ownKey)
        o["name"] = JsonPrimitive(enc(item.name, k))
        o["notes"] = e(item.notes, k)
        o["favorite"] = JsonPrimitive(item.favorite)
        o["reprompt"] = JsonPrimitive(if (item.reprompt) 1 else 0)
        val tk = ItemType.key(item.kind)
        val oldType = raw.obj(tk) ?: JsonObject(emptyMap())
        val typed: JsonElement = when (item.kind) {
            ItemType.LOGIN -> {
                val l = item.login
                val t = LinkedHashMap<String, JsonElement>()
                t["username"] = e(l.username, k)
                t["password"] = e(l.password, k)
                t["totp"] = e(l.totp, k)
                t["passwordRevisionDate"] = js(l.passwordRevision.takeIf { it.isNotEmpty() })
                val uris = l.uris.filter { it.uri.isNotBlank() }.map { u ->
                    buildJsonObject {
                        put("uri", enc(u.uri.trim(), k))
                        put("uriChecksum", enc(uriChecksum(u.uri.trim()), k))
                        put("match", u.match?.let { JsonPrimitive(it) } ?: JsonNull)
                    }
                }
                t["uris"] = if (uris.isEmpty()) JsonNull else JsonArray(uris)
                // Passkeys and anything newer stay as they were.
                for (keep in listOf("fido2Credentials", "autofillOnPageLoad")) oldType.field(keep)?.let { t[keep] = it }
                JsonObject(t)
            }
            ItemType.NOTE -> buildJsonObject { put("type", 0) }
            ItemType.CARD -> {
                val c = item.card
                JsonObject(linkedMapOf("cardholderName" to e(c.cardholderName, k), "brand" to e(c.brand, k), "number" to e(c.number, k), "expMonth" to e(c.expMonth, k), "expYear" to e(c.expYear, k), "code" to e(c.code, k)))
            }
            ItemType.IDENTITY -> JsonObject(IDENTITY_FIELDS.associateWith { f -> e(item.identity[f], k) })
            ItemType.SSH_KEY -> JsonObject(linkedMapOf("privateKey" to e(item.ssh.privateKey, k), "publicKey" to e(item.ssh.publicKey, k), "keyFingerprint" to e(item.ssh.fingerprint, k)))
            else -> {
                val t = LinkedHashMap<String, JsonElement>(oldType)
                for (x in item.extra) {
                    val wasEncrypted = (t[x.key] as? JsonPrimitive)?.contentOrNull?.contains('|') == true
                    t[x.key] = if (wasEncrypted || x.value.isNotEmpty()) e(x.value, k) else JsonNull
                }
                JsonObject(t)
            }
        }
        if (tk.isNotEmpty()) o[tk] = typed
        val fields = item.fields.map { f ->
            buildJsonObject {
                put("type", f.kind)
                put("name", e(f.name, k))
                put("value", e(f.value, k))
                put("linkedId", f.linkedId?.let { JsonPrimitive(it) } ?: JsonNull)
            }
        }
        o["fields"] = if (fields.isEmpty()) JsonNull else JsonArray(fields)
        val hist = item.history.take(5).map { h -> buildJsonObject { put("password", enc(h.password, k)); put("lastUsedDate", h.lastUsed) } }
        o["passwordHistory"] = if (hist.isEmpty()) JsonNull else JsonArray(hist)
        raw.str("revisionDate")?.let { o["lastKnownRevisionDate"] = JsonPrimitive(it) }
        return JsonObject(o)
    } finally {
        k.wipe()
    }
}

/**
 * Before saving an edited login: an old password (or hidden field) that changed goes into the password history,
 * newest first, at most 5 (as the official clients do).
 */
fun recordHistory(old: Item, new: Item, nowIso: String): Item {
    var n = new
    val hist = n.history.toMutableList()
    if (old.kind == ItemType.LOGIN && n.kind == ItemType.LOGIN && old.login.password.isNotEmpty() && old.login.password != n.login.password) {
        hist.add(0, HistoryEntry(old.login.password, nowIso))
        n = n.copy(login = n.login.copy(passwordRevision = nowIso))
    } else if (n.kind == ItemType.LOGIN && old.login.password.isEmpty() && n.login.password.isNotEmpty() && old.id.isEmpty()) {
        n = n.copy(login = n.login.copy(passwordRevision = ""))
    }
    for (of in old.fields.filter { it.kind == 1 && it.name.isNotEmpty() && it.value.isNotEmpty() }) {
        val still = n.fields.firstOrNull { it.kind == 1 && it.name == of.name }
        if (still == null || still.value != of.value) hist.add(0, HistoryEntry("${of.name}: ${of.value}", nowIso))
    }
    return n.copy(history = hist.take(5))
}
