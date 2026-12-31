package com.vknxworks.vaultctrl.mock

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.vknxworks.vaultctrl.data.bw.B64
import com.vknxworks.vaultctrl.data.bw.BwJson
import com.vknxworks.vaultctrl.data.bw.Dates
import com.vknxworks.vaultctrl.data.bw.EncString
import com.vknxworks.vaultctrl.data.bw.Kdf
import com.vknxworks.vaultctrl.data.bw.Rand
import com.vknxworks.vaultctrl.data.bw.SymKey
import com.vknxworks.vaultctrl.data.bw.Totp
import com.vknxworks.vaultctrl.data.bw.constantTimeEquals
import com.vknxworks.vaultctrl.data.bw.enc
import com.vknxworks.vaultctrl.data.bw.encryptBuffer
import com.vknxworks.vaultctrl.data.bw.kdfKey
import com.vknxworks.vaultctrl.data.bw.masterPasswordHash
import com.vknxworks.vaultctrl.data.bw.protectUserKey
import com.vknxworks.vaultctrl.data.bw.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.KeyPairGenerator
import java.security.spec.MGF1ParameterSpec
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

/**
 * A small stand-in for a Bitwarden / Vaultwarden server, for tests only: the identity endpoints (prelogin, token with
 * passwords, two-step login, new-device codes, API keys and refresh tokens) and the API (sync, items, folders,
 * collections, attachments, Sends). Synthetic accounts only; it binds to 127.0.0.1 and nothing else.
 *
 * Like the real servers it never sees a key or a decrypted value: the test client encrypts. The accounts' keys are
 * made here the way the official clients make them at registration.
 */
class MockBitwarden(port: Int = 0) {
    class Account(
        val email: String,
        val password: String,
        val kdf: Kdf,
        /** Authenticator secret (Base32) for two-step login, or null. */
        val totpSecret: String? = null,
        /** Asks for an e-mailed code on new devices (Bitwarden's new-device verification). */
        val newDeviceCheck: Boolean = false,
        val apiKey: Pair<String, String>? = null,
    ) {
        val id: String = UUID.randomUUID().toString()
        val userKey: SymKey = SymKey.generate()
        val protectedKey: String
        val hash: String
        val privateKey: String
        val publicKey: ByteArray
        val orgId: String = UUID.randomUUID().toString()
        val orgKey: SymKey = SymKey.generate()
        val orgKeyEnc: String
        val knownDevices = ConcurrentHashMap.newKeySet<String>()
        val ciphers = ConcurrentHashMap<String, JsonObject>()
        val folders = ConcurrentHashMap<String, JsonObject>()
        val sends = ConcurrentHashMap<String, JsonObject>()
        val collections = ConcurrentHashMap<String, JsonObject>()
        val files = ConcurrentHashMap<String, ByteArray>()
        var emailCode: String? = null
        var newDeviceCode: String? = null

        init {
            val mk = kdfKey(password, email.trim().lowercase(), kdf)
            protectedKey = protectUserKey(mk, userKey)
            hash = masterPasswordHash(mk, password, 1)
            val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
            privateKey = EncString.encrypt(kp.private.encoded, userKey).toString()
            publicKey = kp.public.encoded
            val c = Cipher.getInstance("RSA/ECB/OAEPPadding")
            c.init(Cipher.ENCRYPT_MODE, kp.public, OAEPParameterSpec("SHA-1", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT))
            orgKeyEnc = "4." + B64.enc(c.doFinal(orgKey.toBytes()))
            val colId = UUID.randomUUID().toString()
            collections[colId] = buildJsonObject {
                put("id", colId); put("organizationId", orgId); put("name", enc("Family", orgKey)); put("readOnly", false); put("hidePasswords", false)
            }
        }
    }

    private val server: HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0)
    val port: Int get() = server.address.port
    val base: String get() = "http://127.0.0.1:$port"

    val accounts = ConcurrentHashMap<String, Account>()
    private val access = ConcurrentHashMap<String, Pair<Account, Long>>()
    private val refresh = ConcurrentHashMap<String, Account>()
    /** Seconds an access token lives (short in tests, to exercise refreshing). */
    @Volatile var tokenLifetime = 3600L
    /** Every request's method and path, for checking what was sent. */
    val log: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    /** Every request's headers (lower-case names), newest last. */
    val headers: MutableList<Map<String, String>> = java.util.Collections.synchronizedList(mutableListOf())
    /** A KDF answer to give instead of the account's (a hostile server). */
    @Volatile var preloginOverride: JsonObject? = null

    /**
     * What goes wrong with every change: "page" a web page and nothing done, "lost" nothing done and no answer, "hang"
     * done and no answer, "gateway" done and a proxy's 504. With [troubleSync] a sync gets a page too.
     */
    @Volatile var trouble: String? = null
    @Volatile var troubleSync = false
    /** Every login is refused, as by a server that was set up anew. */
    @Volatile var strange = false
    /** The token address answers with this status and a page. */
    @Volatile var tokenStatus = 0
    /** A sync waits here for its answer; [waiting] counts down when one came in. */
    @Volatile var hold: java.util.concurrent.CountDownLatch? = null
    @Volatile var waiting = java.util.concurrent.CountDownLatch(1)
    /** With "odd": nothing done, and this as the answer. */
    @Volatile var odd = ""

    /** Called with each request's method and path before it is answered. */
    @Volatile var before: ((String) -> Unit)? = null

    fun add(a: Account): Account = a.also { accounts[it.email.lowercase()] = it }

    fun start(): MockBitwarden = also {
        server.createContext("/") { ex -> runCatching { handle(ex) }.onFailure { e -> respond(ex, 500, buildJsonObject { put("message", e.toString()) }) } }
        server.executor = java.util.concurrent.Executors.newFixedThreadPool(4)
        server.start()
    }

    fun stop() = server.stop(0)

    // ------------------------------------------------------------------------------- plumbing

    private fun respond(ex: HttpExchange, status: Int, body: JsonElement?) {
        if (trouble in listOf("hang", "gateway") && ex.requestMethod != "GET" && ex.requestURI.path.startsWith("/api/") && status == 200) {
            if (trouble == "hang") return ex.close()
            return bytes(ex, 504, "<html>Gateway timeout</html>".toByteArray())
        }
        val b = if (body == null) ByteArray(0) else BwJson.encodeToString(JsonElement.serializer(), body).toByteArray()
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.sendResponseHeaders(status, if (b.isEmpty()) -1 else b.size.toLong())
        if (b.isNotEmpty()) ex.responseBody.use { it.write(b) } else ex.close()
    }

    private fun bytes(ex: HttpExchange, status: Int, b: ByteArray) {
        ex.sendResponseHeaders(status, b.size.toLong())
        ex.responseBody.use { it.write(b) }
    }

    private fun err(ex: HttpExchange, status: Int, msg: String) = respond(ex, status, buildJsonObject {
        put("message", msg); put("validationErrors", buildJsonObject { put("", buildJsonArray { add(JsonPrimitive(msg)) }) })
    })

    private fun form(body: String): Map<String, String> = body.split('&').filter { it.contains('=') }.associate {
        URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }

    private fun json(b: ByteArray): JsonObject = runCatching { BwJson.parseToJsonElement(b.toString(Charsets.UTF_8)).jsonObject }.getOrDefault(JsonObject(emptyMap()))

    private fun bearer(ex: HttpExchange): Account? {
        val h = ex.requestHeaders.getFirst("Authorization") ?: return null
        if (!h.startsWith("Bearer ")) return null
        val (a, exp) = access[h.removePrefix("Bearer ")] ?: return null
        return if (Dates.now() < exp) a else null
    }

    private fun issue(a: Account): JsonObject {
        val t = B64.url(Rand.bytes(24))
        val r = B64.url(Rand.bytes(24))
        access[t] = a to Dates.now() + tokenLifetime
        refresh[r] = a
        return buildJsonObject {
            put("access_token", t); put("refresh_token", r); put("expires_in", tokenLifetime); put("token_type", "Bearer")
            put("Key", a.protectedKey); put("PrivateKey", a.privateKey)
            put("Kdf", a.kdf.type)
            when (val k = a.kdf) {
                is Kdf.Pbkdf2 -> put("KdfIterations", k.iterations)
                is Kdf.Argon2id -> { put("KdfIterations", k.iterations); put("KdfMemory", k.memory); put("KdfParallelism", k.parallelism) }
            }
        }
    }

    private fun stamp(o: Map<String, JsonElement>, extra: Map<String, JsonElement> = emptyMap()): JsonObject =
        JsonObject(o.toMutableMap().apply { put("revisionDate", JsonPrimitive(Dates.isoNow())); putAll(extra) })

    // ------------------------------------------------------------------------------- routes

    private fun handle(ex: HttpExchange) {
        val method = ex.requestMethod
        val path = ex.requestURI.path
        val body = ex.requestBody.use { it.readBytes() }
        log += "$method $path"
        before?.invoke("$method $path")
        hold?.takeIf { path == "/api/sync" }?.let { waiting.countDown(); it.await(20, java.util.concurrent.TimeUnit.SECONDS) }
        headers += ex.requestHeaders.entries.associate { it.key.lowercase() to (it.value.firstOrNull() ?: "") }
        when {
            path == "/identity/accounts/prelogin" -> {
                val a = accounts[json(body).str("email")?.lowercase()]
                val kdf = a?.kdf ?: Kdf.Pbkdf2(600_000)
                respond(ex, 200, preloginOverride ?: buildJsonObject {
                    put("kdf", kdf.type)
                    when (kdf) {
                        is Kdf.Pbkdf2 -> put("kdfIterations", kdf.iterations)
                        is Kdf.Argon2id -> { put("kdfIterations", kdf.iterations); put("kdfMemory", kdf.memory); put("kdfParallelism", kdf.parallelism) }
                    }
                })
            }
            path == "/identity/connect/token" && tokenStatus != 0 -> bytes(ex, tokenStatus, "<html>starting</html>".toByteArray())
            path == "/identity/connect/token" && strange -> err(ex, 400, "invalid_grant")
            path == "/identity/connect/token" -> token(ex, form(body.toString(Charsets.UTF_8)))
            path == "/api/two-factor/send-email-login" -> {
                val a = accounts[json(body).str("email")?.lowercase()] ?: return err(ex, 400, "no such account")
                a.emailCode = "424242"
                respond(ex, 200, null)
            }
            path == "/api/accounts/resend-new-device-otp" -> {
                val a = accounts[json(body).str("email")?.lowercase()] ?: return err(ex, 400, "no such account")
                a.newDeviceCode = "777777"
                respond(ex, 200, null)
            }
            path.startsWith("/api/") || path.startsWith("/files/") -> {
                val a = bearer(ex)?.takeIf { !strange && tokenStatus == 0 } ?: return respond(ex, 401, buildJsonObject { put("message", "Unauthorized") })
                val t = trouble
                if ((t == "page" && method != "GET") || (troubleSync && path == "/api/sync")) return bytes(ex, 200, "<!DOCTYPE html><html>Sign in</html>".toByteArray())
                // Only the file itself: a page instead of an answer.
                if (t == "upload" && method == "POST" && ex.requestHeaders.getFirst("Content-Type").orEmpty().startsWith("multipart")) return bytes(ex, 200, "<html>Sign in</html>".toByteArray())
                if (t == "odd" && method != "GET") return if (odd.isEmpty()) respond(ex, 200, null) else bytes(ex, 200, odd.toByteArray())
                if (t == "lost" && method != "GET") return ex.close()
                // Nothing done, and sent on to a page of the same server that says yes.
                if (t?.startsWith("redirect") == true && method != "GET") {
                    ex.responseHeaders.add("Location", "$base/api/sync")
                    return bytes(ex, t.removePrefix("redirect").toInt(), ByteArray(0))
                }
                api(ex, a, method, path, body)
            }
            else -> err(ex, 404, "not found")
        }
    }

    private fun token(ex: HttpExchange, f: Map<String, String>) {
        when (f["grant_type"]) {
            "password" -> {
                val a = accounts[f["username"]?.lowercase()]
                if (a == null || !constantTimeEquals(a.hash, f["password"] ?: "")) return err(ex, 400, "Username or password is incorrect. Try again")
                if (a.totpSecret != null) {
                    val code = f["twoFactorToken"]
                    if (code == null) {
                        return respond(ex, 400, buildJsonObject {
                            put("error", "invalid_grant"); put("error_description", "Two factor required.")
                            put("TwoFactorProviders2", buildJsonObject {
                                put("0", JsonNull); put("1", buildJsonObject { put("Email", "a***@example.test") })
                                put("7", buildJsonObject { put("challenge", "x") })
                            })
                        })
                    }
                    val ok = when (f["twoFactorProvider"]) {
                        "0" -> Totp.parse(a.totpSecret)!!.code().first == code
                        "1" -> a.emailCode != null && a.emailCode == code
                        else -> false
                    }
                    if (!ok) return respond(ex, 400, buildJsonObject {
                        put("error", "invalid_grant")
                        put("TwoFactorProviders2", buildJsonObject { put("0", JsonNull); put("1", buildJsonObject { put("Email", "a***@example.test") }) })
                    })
                }
                val device = f["deviceIdentifier"] ?: ""
                if (a.newDeviceCheck && device !in a.knownDevices) {
                    val otp = f["newDeviceOtp"]
                    if (otp == null || otp != a.newDeviceCode) {
                        if (otp == null) a.newDeviceCode = "777777"
                        return respond(ex, 400, buildJsonObject { put("error", "invalid_grant"); put("ErrorModel", buildJsonObject { put("Message", "new device verification required") }) })
                    }
                    a.knownDevices += device
                }
                respond(ex, 200, issue(a))
            }
            "refresh_token" -> {
                val a = refresh.remove(f["refresh_token"] ?: "") ?: return err(ex, 400, "invalid_grant")
                respond(ex, 200, issue(a))
            }
            "client_credentials" -> {
                val a = accounts.values.firstOrNull { it.apiKey?.first == f["client_id"] }
                if (a == null || a.apiKey?.second != f["client_secret"]) return err(ex, 400, "invalid_client")
                val t = issue(a)
                // Bitwarden sends no refresh token for API keys.
                respond(ex, 200, JsonObject(t - "refresh_token"))
            }
            else -> err(ex, 400, "unsupported_grant_type")
        }
    }

    private fun profile(a: Account) = buildJsonObject {
        put("id", a.id); put("email", a.email); put("name", "Alex Test"); put("key", a.protectedKey); put("privateKey", a.privateKey); put("premium", true)
        put("organizations", buildJsonArray { add(buildJsonObject { put("id", a.orgId); put("name", "Test family"); put("key", a.orgKeyEnc); put("enabled", true) }) })
    }

    private fun api(ex: HttpExchange, a: Account, method: String, path: String, body: ByteArray) {
        val p = path.removePrefix("/api").trimEnd('/').split('/').drop(1)
        fun cipherOut(id: String) = a.ciphers[id]
        when {
            method == "GET" && p == listOf("sync") -> respond(ex, 200, buildJsonObject {
                put("profile", profile(a))
                put("folders", JsonArray(a.folders.values.toList()))
                put("collections", JsonArray(a.collections.values.toList()))
                put("ciphers", JsonArray(a.ciphers.values.toList()))
                put("sends", JsonArray(a.sends.values.toList()))
                put("object", "sync")
            })
            method == "POST" && p == listOf("ciphers") -> {
                val req = json(body)
                if (req.str("encryptedFor") != null && req.str("encryptedFor") != a.id) return err(ex, 400, "wrong encryptedFor")
                val id = UUID.randomUUID().toString()
                a.ciphers[id] = stamp(req - "encryptedFor" - "lastKnownRevisionDate", mapOf("id" to JsonPrimitive(id), "creationDate" to JsonPrimitive(Dates.isoNow()), "edit" to JsonPrimitive(true), "viewPassword" to JsonPrimitive(true), "collectionIds" to JsonArray(emptyList()), "object" to JsonPrimitive("cipherDetails")))
                respond(ex, 200, a.ciphers[id])
            }
            method == "POST" && p == listOf("ciphers", "create") -> {
                val req = json(body)
                val c = req["cipher"]!!.jsonObject
                val id = UUID.randomUUID().toString()
                a.ciphers[id] = stamp(c - "encryptedFor", mapOf("id" to JsonPrimitive(id), "creationDate" to JsonPrimitive(Dates.isoNow()), "edit" to JsonPrimitive(true), "viewPassword" to JsonPrimitive(true), "collectionIds" to (req["collectionIds"] ?: JsonArray(emptyList()))))
                respond(ex, 200, a.ciphers[id])
            }
            p.size == 2 && p[0] == "ciphers" -> {
                val id = p[1]
                val old = cipherOut(id) ?: return err(ex, 404, "Cipher doesn't exist")
                when (method) {
                    "GET" -> respond(ex, 200, old)
                    "PUT" -> {
                        val req = json(body)
                        val known = req.str("lastKnownRevisionDate")
                        if (known != null && known != old.str("revisionDate")) return err(ex, 400, "The client copy of this cipher is out of date. Resync the client and try again.")
                        a.ciphers[id] = stamp(req - "encryptedFor" - "lastKnownRevisionDate", old.filterKeys { it in setOf("id", "creationDate", "edit", "viewPassword", "collectionIds", "attachments", "deletedDate") })
                        respond(ex, 200, a.ciphers[id])
                    }
                    "DELETE" -> { a.ciphers.remove(id); respond(ex, 200, null) }
                    else -> err(ex, 405, "method")
                }
            }
            p.size == 3 && p[0] == "ciphers" && p[2] == "delete" && method == "PUT" -> {
                val old = cipherOut(p[1]) ?: return err(ex, 404, "Cipher doesn't exist")
                a.ciphers[p[1]] = stamp(old, mapOf("deletedDate" to JsonPrimitive(Dates.isoNow())))
                respond(ex, 200, null)
            }
            p.size == 3 && p[0] == "ciphers" && p[2] == "restore" && method == "PUT" -> {
                val old = cipherOut(p[1]) ?: return err(ex, 404, "Cipher doesn't exist")
                a.ciphers[p[1]] = stamp(old - "deletedDate")
                respond(ex, 200, a.ciphers[p[1]])
            }
            p.size == 3 && p[0] == "ciphers" && p[2] == "collections_v2" && method == "PUT" -> {
                val old = cipherOut(p[1]) ?: return err(ex, 404, "Cipher doesn't exist")
                a.ciphers[p[1]] = stamp(old, mapOf("collectionIds" to (json(body)["collectionIds"] ?: JsonArray(emptyList()))))
                respond(ex, 200, buildJsonObject { put("cipher", a.ciphers[p[1]]!!); put("unavailable", false) })
            }
            p.size == 4 && p[0] == "ciphers" && p[2] == "attachment" && p[3] == "v2" && method == "POST" -> {
                val old = cipherOut(p[1]) ?: return err(ex, 404, "Cipher doesn't exist")
                val req = json(body)
                val aid = UUID.randomUUID().toString().replace("-", "").take(20)
                val att = buildJsonObject { put("id", aid); put("fileName", req["fileName"]!!); put("key", req["key"]!!); put("size", req["fileSize"]!!.toString()); put("sizeName", "${req["fileSize"]} B") }
                val atts = ((old["attachments"] as? JsonArray) ?: JsonArray(emptyList())) + att
                a.ciphers[p[1]] = stamp(old, mapOf("attachments" to JsonArray(atts)))
                respond(ex, 200, buildJsonObject { put("attachmentId", aid); put("url", "/ciphers/${p[1]}/attachment/$aid"); put("fileUploadType", 0); put("cipherResponse", a.ciphers[p[1]]!!) })
            }
            p.size == 4 && p[0] == "ciphers" && p[2] == "attachment" -> {
                val old = cipherOut(p[1]) ?: return err(ex, 404, "Cipher doesn't exist")
                val aid = p[3]
                when (method) {
                    "POST" -> { a.files["att-$aid"] = multipartData(ex, body); respond(ex, 200, null) }
                    "GET" -> {
                        val att = (old["attachments"] as? JsonArray)?.firstOrNull { it.str("id") == aid } ?: return err(ex, 404, "no attachment")
                        respond(ex, 200, buildJsonObject { put("id", aid); put("url", "$base/files/att-$aid"); put("key", att.str("key")) })
                    }
                    "DELETE" -> {
                        a.files.remove("att-$aid")
                        a.ciphers[p[1]] = stamp(old, mapOf("attachments" to JsonArray(((old["attachments"] as? JsonArray) ?: JsonArray(emptyList())).filter { it.str("id") != aid })))
                        respond(ex, 200, null)
                    }
                    else -> err(ex, 405, "method")
                }
            }
            p == listOf("folders") && method == "POST" -> {
                val id = UUID.randomUUID().toString()
                a.folders[id] = stamp(buildJsonObject { put("id", id); put("name", json(body)["name"]!!) })
                respond(ex, 200, a.folders[id])
            }
            p.size == 2 && p[0] == "folders" -> when (method) {
                "PUT" -> { a.folders[p[1]] = stamp(buildJsonObject { put("id", p[1]); put("name", json(body)["name"]!!) }); respond(ex, 200, a.folders[p[1]]) }
                "DELETE" -> {
                    a.folders.remove(p[1])
                    a.ciphers.replaceAll { _, c -> if (c.str("folderId") == p[1]) JsonObject(c + ("folderId" to JsonNull)) else c }
                    respond(ex, 200, null)
                }
                else -> err(ex, 405, "method")
            }
            p == listOf("sends") && method == "POST" -> respond(ex, 200, newSend(a, json(body)))
            p == listOf("sends", "file", "v2") && method == "POST" -> {
                val req = json(body)
                val fid = UUID.randomUUID().toString().replace("-", "").take(16)
                val s = newSend(a, JsonObject(req + ("file" to JsonObject(req["file"]!!.jsonObject + mapOf("id" to JsonPrimitive(fid), "sizeName" to JsonPrimitive("${req["fileLength"]} B"))))))
                respond(ex, 200, buildJsonObject { put("sendResponse", s); put("url", "/sends/${s.str("id")}/file/$fid"); put("fileUploadType", 0) })
            }
            p.size == 4 && p[0] == "sends" && p[2] == "file" && method == "POST" -> { a.files["send-${p[3]}"] = multipartData(ex, body); respond(ex, 200, null) }
            p.size == 2 && p[0] == "sends" -> when (method) {
                "PUT" -> {
                    val old = a.sends[p[1]] ?: return err(ex, 404, "Send doesn't exist")
                    val req = json(body)
                    val keepPw = req["authType"] == JsonPrimitive(1) && req["password"] in listOf(null, JsonNull)
                    val pw = if (keepPw) old["password"] ?: JsonNull else req["password"] ?: JsonNull
                    a.sends[p[1]] = stamp(JsonObject(old + req + mapOf("password" to pw, "file" to (old["file"] ?: JsonNull), "id" to JsonPrimitive(p[1]))))
                    respond(ex, 200, a.sends[p[1]])
                }
                "DELETE" -> { a.sends.remove(p[1]); respond(ex, 200, null) }
                else -> err(ex, 405, "method")
            }
            p.size == 3 && p[0] == "sends" && p[2] == "remove-password" && method == "PUT" -> {
                val old = a.sends[p[1]] ?: return err(ex, 404, "Send doesn't exist")
                a.sends[p[1]] = stamp(JsonObject(old + ("password" to JsonNull)))
                respond(ex, 200, a.sends[p[1]])
            }
            path.startsWith("/files/") && method == "GET" -> {
                val f = a.files[path.removePrefix("/files/")] ?: return err(ex, 404, "no file")
                bytes(ex, 200, f)
            }
            else -> err(ex, 404, "no route $method $path")
        }
    }

    private fun newSend(a: Account, req: JsonObject): JsonObject {
        val id = UUID.randomUUID().toString()
        val s = stamp(JsonObject(req + mapOf("id" to JsonPrimitive(id), "accessId" to JsonPrimitive(B64.url(Rand.bytes(16))), "accessCount" to JsonPrimitive(0))))
        a.sends[id] = s
        return s
    }

    /** The bytes of the "data" part of a multipart form. */
    private fun multipartData(ex: HttpExchange, body: ByteArray): ByteArray {
        val ct = ex.requestHeaders.getFirst("Content-Type") ?: error("no content type")
        val boundary = "--" + ct.substringAfter("boundary=")
        val text = String(body, Charsets.ISO_8859_1)
        val start = text.indexOf("\r\n\r\n", text.indexOf(boundary)) + 4
        val end = text.indexOf("\r\n$boundary--", start)
        return body.copyOfRange(start, end)
    }

    /** A synthetic account with a few items, for checking screens (all values made up). */
    fun seedDemo(a: Account) {
        val k = a.userKey
        val fid = UUID.randomUUID().toString()
        a.folders[fid] = stamp(buildJsonObject { put("id", fid); put("name", enc("Work", k)) })
        fun login(name: String, user: String, pw: String, uri: String, totp: String? = null, fav: Boolean = false, folder: String? = null) {
            val id = UUID.randomUUID().toString()
            a.ciphers[id] = stamp(buildJsonObject {
                put("id", id); put("type", 1); put("name", enc(name, k)); put("favorite", fav); put("folderId", folder?.let(::JsonPrimitive) ?: JsonNull)
                put("edit", true); put("viewPassword", true); put("reprompt", 0); put("creationDate", Dates.isoNow()); put("collectionIds", JsonArray(emptyList()))
                put("login", buildJsonObject {
                    put("username", enc(user, k)); put("password", enc(pw, k)); put("totp", totp?.let { JsonPrimitive(enc(it, k)) } ?: JsonNull)
                    put("uris", buildJsonArray { add(buildJsonObject { put("uri", enc(uri, k)); put("match", JsonNull) }) })
                })
            })
        }
        login("Example mail", "alex@example.test", "Correct-Horse-7", "https://mail.example.test", "JBSWY3DPEHPK3PXP", fav = true)
        login("Router admin", "admin", "admin123", "http://192.0.2.1", folder = fid)
        login("Forum", "alex_t", "Correct-Horse-7", "https://forum.example.test")
        login("Code hosting", "alex-dev", "q8#Vn!2pLx@9mRz", "https://code.example.test", "otpauth://totp/Code:alex?secret=GEZDGNBVGY3TQOJQ&issuer=Code", folder = fid)
        login("Test app", "alex", "9#vQm!2xR@7pLz&4", "androidapp://com.example.testapp")
        val nid = UUID.randomUUID().toString()
        a.ciphers[nid] = stamp(buildJsonObject {
            put("id", nid); put("type", 2); put("name", enc("Wi-Fi at home", k)); put("notes", enc("Network: TEST-NET\nKey: not-a-real-key", k))
            put("secureNote", buildJsonObject { put("type", 0) }); put("edit", true); put("viewPassword", true); put("favorite", false); put("creationDate", Dates.isoNow())
        })
        val cid = UUID.randomUUID().toString()
        a.ciphers[cid] = stamp(buildJsonObject {
            put("id", cid); put("type", 3); put("name", enc("Test card", k)); put("edit", true); put("viewPassword", true); put("favorite", false); put("creationDate", Dates.isoNow())
            put("card", buildJsonObject { put("cardholderName", enc("Alex Test", k)); put("brand", enc("Visa", k)); put("number", enc("4111111111111111", k)); put("expMonth", enc("12", k)); put("expYear", enc("2030", k)); put("code", enc("123", k)) })
        })
        val oid = UUID.randomUUID().toString()
        a.ciphers[oid] = stamp(buildJsonObject {
            put("id", oid); put("type", 1); put("organizationId", a.orgId); put("name", enc("Family streaming", a.orgKey)); put("edit", true); put("viewPassword", true)
            put("favorite", false); put("creationDate", Dates.isoNow()); put("collectionIds", JsonArray(a.collections.keys.map(::JsonPrimitive)))
            put("login", buildJsonObject { put("username", enc("family@example.test", a.orgKey)); put("password", enc("Shared-Pass-42", a.orgKey)) })
        })
        // A Send with a file, for the Send tab.
        val secret = Rand.bytes(16)
        val sk = SymKey.shareable(secret, "send", "send")
        val sid = UUID.randomUUID().toString()
        a.sends[sid] = stamp(buildJsonObject {
            put("id", sid); put("accessId", B64.url(Rand.bytes(16))); put("type", 0); put("key", EncString.encrypt(secret, k).toString())
            put("name", enc("Directions", sk)); put("text", buildJsonObject { put("text", enc("Second door on the left", sk)); put("hidden", false) })
            put("deletionDate", Dates.iso(Dates.now() + 7 * 86400)); put("accessCount", 0); put("disabled", false); put("hideEmail", false)
        })
        a.files["unused"] = encryptBuffer(ByteArray(1), sk)
    }

    companion object {
        /** Standalone, for emulator checks: `MockBitwarden <port>` (reached from the emulator through `adb reverse`). */
        @JvmStatic
        fun main(args: Array<String>) {
            val m = MockBitwarden(args.firstOrNull()?.toInt() ?: 18431)
            // A second argument sets the first account's PBKDF2 rounds (to try the KDF guard: start with 600000, then again with less).
            val a = m.add(Account("alex@example.test", "correct horse battery staple", Kdf.Pbkdf2(args.getOrNull(1)?.toInt() ?: 600_000)))
            m.seedDemo(a)
            m.add(Account("twostep@example.test", "correct horse battery staple", Kdf.Argon2id(3, 64, 4), totpSecret = "JBSWY3DPEHPK3PXP", newDeviceCheck = false))
            m.start()
            println("mock Bitwarden on ${m.base}")
            Thread.currentThread().join()
        }
    }
}
