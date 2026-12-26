package com.vknxworks.vaultctrl.data.bw

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpRetryException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** A failed request, with the server's own message when it sent one. */
open class ApiException(message: String, val status: Int = 0) : IOException(message)

/** The identity server said no in its own words, so not a proxy or a page in between. */
class RefusedException(message: String, status: Int) : ApiException(message, status)

/** The server couldn't be reached at all (no network, wrong address, TLS failure). */
class OfflineException(message: String, cause: Throwable? = null) : ApiException(message) {
    init { if (cause != null) initCause(cause) }
}

/**
 * A change went out, but whether the server carried it out isn't known. [synced]: the vault was synced after that, so
 * what is on the screen is what the server has.
 */
class UncertainException(val why: Why, val synced: Boolean = false) : ApiException(why.text) {
    enum class Why(val text: String) {
        NO_ANSWER("the server gave no answer, so it isn't known whether this was done"),
        PAGE("a web page came back instead of the server's answer"),
        OTHER("the server's answer doesn't fit, so it isn't known whether this was done"),
    }
}

/**
 * The Bitwarden server API (bitwarden/server, Vaultwarden's src/api), as the official clients call it: the
 * identity server (prelogin, /connect/token for passwords, API keys, two-step login and refresh tokens) and the
 * API (sync, items, folders, collections, attachments, Sends). A port of VaultCtrl-Linux's `bw/api.rs`.
 *
 * Requests carry the headers the official clients send (Device-Type, Bitwarden-Client-Name and -Version). The
 * access token is refreshed with the refresh token a minute before it runs out, and once more when the server
 * answers 401. Every call blocks: run it on an IO thread.
 */
object Client {
    /** DeviceType.Android = 0. */
    const val DEVICE_TYPE = 0
    /**
     * VaultCtrl announces itself like VaultCtrl for Linux: client "desktop", below the version Bitwarden requires
     * for "v2" encrypted accounts (2026.10.2 for desktop), so such an account is refused with a clear message
     * instead of logging in to data VaultCtrl can't read. Duo's answer comes back through bitwarden:// links.
     */
    const val CLIENT_NAME = "desktop"
    const val CLIENT_VERSION = "2026.9.0"
}

/** Where the servers are: Bitwarden's US or EU cloud, or a self-hosted Bitwarden or Vaultwarden. */
@Serializable
data class Urls(
    val api: String = "",
    val identity: String = "",
    val vault: String = "",
    val icons: String = "",
    /** The start of Send links, followed by "<access id>/<key>". */
    val send: String = "",
) {
    companion object {
        /** [region] is "us", "eu" or "self"; [base] the self-hosted address. */
        fun of(region: String, base: String): Urls = when (region) {
            "us" -> Urls("https://api.bitwarden.com", "https://identity.bitwarden.com", "https://vault.bitwarden.com", "https://icons.bitwarden.net", "https://send.bitwarden.com/#")
            "eu" -> Urls("https://api.bitwarden.eu", "https://identity.bitwarden.eu", "https://vault.bitwarden.eu", "https://icons.bitwarden.eu", "https://vault.bitwarden.eu/#/send/")
            else -> {
                var b = base.trim().trimEnd('/')
                if (b.isEmpty()) throw ApiException("server address missing")
                if (!b.contains("://")) b = "https://$b"
                val u = runCatching { URI(b) }.getOrNull()?.takeIf { it.host != null } ?: throw ApiException("not a valid server address")
                if (u.scheme != "https" && !(u.scheme == "http" && isLoopback(u.host))) {
                    throw ApiException("use https:// (plain http only for this device itself, 127.0.0.1)")
                }
                if (u.scheme != "https" && u.scheme != "http") throw ApiException("not a valid server address")
                Urls("$b/api", "$b/identity", b, "$b/icons", "$b/#/send/")
            }
        }

        /** Only the device itself: 127.0.0.0/8, ::1 and "localhost". Never a name that merely resolves there. */
        fun isLoopback(host: String): Boolean {
            val h = host.trim('[', ']').lowercase()
            if (h == "localhost") return true
            if (h == "::1" || h == "0:0:0:0:0:0:0:1") return true
            val parts = h.split('.')
            return parts.size == 4 && parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true && p.length <= 3 } && parts[0] == "127"
        }
    }
}

/** The tokens from the identity server. */
@Serializable
data class Tokens(val access: String = "", val refresh: String = "", /** Unix seconds when the access token runs out. */ val expires: Long = 0) {
    override fun toString(): String = "Tokens(…)"
}

/** A successful login: the tokens and the account's keys (still encrypted). */
class LoginOk(
    val tokens: Tokens,
    /** The user key, encrypted with the stretched master key. */
    val key: String?,
    /** The RSA private key, encrypted with the user key. */
    val privateKey: String?,
    val kdf: Kdf?,
    /** "Remember me" token for two-step login, when asked for. */
    val twoFactorToken: String?,
)

sealed class Login {
    class Ok(val ok: LoginOk) : Login()
    /**
     * Two-step login needed: the provider numbers (0 authenticator, 1 e-mail, 2 Duo, 3 YubiKey, 6 organisation
     * Duo, 7 WebAuthn/FIDO2, 8 recovery code) and their details.
     */
    class TwoFactor(val providers: List<Int>, val details: JsonObject) : Login()
    /** Bitwarden's new-device check: a code was e-mailed. */
    data object NewDevice : Login()
}

class Api(val urls: Urls, val deviceId: String, val deviceName: String, private val userAgent: String = "VaultCtrl (Android)") {
    @Volatile private var tokens = Tokens()
    /** Called with new tokens after a login or refresh, to keep them. */
    @Volatile var onTokens: ((Tokens) -> Unit)? = null
    /** "desktop" or, for API-key logins, the client id kept to refresh. */
    @Volatile private var clientId = Client.CLIENT_NAME
    private val refreshLock = Any()

    /**
     * The refresh token the server refused. It isn't sent again by itself: a server that blocks an address after a few
     * wrong tries would lock you out. Ends with a new login, [allowLogin] or a new start.
     */
    @Volatile private var refused: String? = null

    fun allowLogin() { refused = null }

    private fun failWhenRefused(t: Tokens) {
        if (t.refresh.isNotEmpty() && t.refresh == refused) throw ApiException("your session ended: log in again", 401)
    }

    fun setTokens(t: Tokens) { tokens = t }
    fun tokens(): Tokens = tokens

    private fun storeTokens(t: Tokens) {
        tokens = t
        onTokens?.invoke(t)
    }

    // ------------------------------------------------------------------------------- HTTP

    class Response(val status: Int, val body: ByteArray) {
        val ok get() = status in 200..299
        private val parsed: JsonElement? by lazy {
            runCatching { if (body.isEmpty()) JsonNull else BwJson.parseToJsonElement(body.toString(Charsets.UTF_8)) }.getOrNull()
                ?.takeIf { it is JsonObject || it is JsonArray || it is JsonNull }
        }
        fun json(): JsonElement = parsed ?: JsonNull

        /**
         * The answer of a request that worked: JSON, or JsonNull when it's empty. Anything else came from something in
         * between, such as a proxy's sign-in page, and says nothing about what the server did.
         */
        fun answer(): JsonElement = parsed ?: throw UncertainException(UncertainException.Why.PAGE)
    }

    private fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?, contentType: String?, bitwarden: Boolean = true, change: Boolean = false): Response {
        // The request went out whole. When no answer comes after that, it isn't known whether it was carried out.
        var sent = false
        val c = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: Exception) {
            throw OfflineException("not a valid server address", e)
        }
        try {
            c.requestMethod = method
            c.connectTimeout = 15_000
            c.readTimeout = 60_000
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.setRequestProperty("User-Agent", userAgent)
            if (bitwarden) {
                c.setRequestProperty("Device-Type", Client.DEVICE_TYPE.toString())
                c.setRequestProperty("Bitwarden-Client-Name", Client.CLIENT_NAME)
                c.setRequestProperty("Bitwarden-Client-Version", Client.CLIENT_VERSION)
                c.setRequestProperty("Accept", "application/json")
                c.setRequestProperty("Cache-Control", "no-store")
            }
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            val out = body ?: if (change) ByteArray(0) else null
            if (out != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", contentType ?: "application/json")
                // Streamed, also when it's empty: a request kept in memory can be sent again by the phone itself.
                c.setFixedLengthStreamingMode(out.size)
                c.outputStream.use {
                    it.write(out)
                    sent = true
                }
            }
            val status = try { c.responseCode } catch (e: HttpRetryException) { e.responseCode() }
            val stream = if (status >= 400) c.errorStream else c.inputStream
            val answer = ByteArrayOutputStream()
            stream?.use { s ->
                val buf = ByteArray(16384)
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    answer.write(buf, 0, n)
                    if (answer.size() > MAX_BODY) throw ApiException("the answer is too big")
                }
            }
            return Response(status, answer.toByteArray())
        } catch (e: ApiException) {
            throw e
        } catch (e: IOException) {
            if (change && sent) throw UncertainException(UncertainException.Why.NO_ANSWER)
            throw OfflineException("couldn't reach the server", e)
        } finally {
            c.disconnect()
        }
    }

    private fun jsonBody(v: JsonElement) = BwJson.encodeToString(JsonElement.serializer(), v).toByteArray(Charsets.UTF_8)

    private fun failure(r: Response): Nothing =
        throw ApiException(errorMessage(r.json()) ?: "the server answered ${r.status}", r.status)

    // ------------------------------------------------------------------------------- identity

    /** The account's KDF settings, and the salt when the server keeps one apart from the e-mail. */
    fun prelogin(email: String): Pair<Kdf, String?> {
        val r = request("POST", "${urls.identity}/accounts/prelogin", emptyMap(), jsonBody(buildJsonObject { put("email", email.trim()) }), "application/json")
        if (!r.ok) failure(r)
        val v = r.json()
        val kdf = Kdf.fromServer(v.long("kdf") ?: 0, v.long("kdfIterations"), v.long("kdfMemory"), v.long("kdfParallelism"))
        return kdf to v.str("salt")?.takeIf { it.isNotEmpty() }
    }

    private fun form(fields: List<Pair<String, String>>): ByteArray =
        fields.joinToString("&") { (k, v) -> URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8") }.toByteArray(Charsets.UTF_8)

    private fun token(fields: List<Pair<String, String>>): Login {
        val r = request("POST", "${urls.identity}/connect/token", emptyMap(), form(fields), "application/x-www-form-urlencoded; charset=utf-8")
        val v = r.json()
        if (r.ok) {
            val t = Tokens(
                access = v.str("access_token") ?: throw ApiException("no access token in the answer"),
                refresh = v.str("refresh_token") ?: "",
                expires = Dates.now() + (v.long("expires_in") ?: 3600),
            )
            storeTokens(t)
            val kdf = v.long("Kdf")?.let { Kdf.fromServer(it, v.long("KdfIterations"), v.long("KdfMemory"), v.long("KdfParallelism")) }
            // Newer servers put the protected user key under UserDecryptionOptions too.
            val key = v.str("Key") ?: v.obj("UserDecryptionOptions").obj("MasterPasswordUnlock").str("MasterKeyEncryptedUserKey")
            val pk = v.str("PrivateKey") ?: v.obj("AccountKeys").obj("publicKeyEncryptionKeyPair").str("wrappedPrivateKey")
            return Login.Ok(LoginOk(t, key, pk, kdf, v.str("TwoFactorToken")))
        }
        val providers = v.obj("TwoFactorProviders2")
        if (providers != null && providers.isNotEmpty()) {
            return Login.TwoFactor(providers.keys.mapNotNull { it.toIntOrNull() }.sorted(), providers)
        }
        val said = errorMessage(v)
        val msg = said ?: "the server answered ${r.status}"
        if (msg.equals("new device verification required", ignoreCase = true)) return Login.NewDevice
        if (v.field("SsoOrganizationIdentifier") != null) throw ApiException("this account must sign in with SSO, which VaultCtrl doesn't support", r.status)
        if (said != null && (r.status == 400 || r.status == 401)) throw RefusedException(msg, r.status)
        throw ApiException(msg, r.status)
    }

    private fun deviceFields() = listOf("deviceType" to Client.DEVICE_TYPE.toString(), "deviceIdentifier" to deviceId, "deviceName" to deviceName)

    /** Logs in with the e-mail and the master password hash. [twoFactor] is (provider, code, remember). */
    fun loginPassword(email: String, passwordHash: String, twoFactor: Triple<Int, String, Boolean>? = null, newDeviceOtp: String? = null): Login {
        clientId = Client.CLIENT_NAME
        val f = mutableListOf("grant_type" to "password", "username" to email.trim(), "password" to passwordHash, "scope" to "api offline_access", "client_id" to Client.CLIENT_NAME)
        f += deviceFields()
        if (twoFactor != null) {
            f += "twoFactorToken" to twoFactor.second
            f += "twoFactorProvider" to twoFactor.first.toString()
            f += "twoFactorRemember" to if (twoFactor.third) "1" else "0"
        }
        if (newDeviceOtp != null) f += "newDeviceOtp" to newDeviceOtp
        return token(f)
    }

    /** Logs in with a personal API key ("user.…" client id and its secret). */
    fun loginApiKey(id: String, secret: String): Login {
        val f = mutableListOf("grant_type" to "client_credentials", "client_id" to id.trim(), "client_secret" to secret.trim(), "scope" to "api")
        f += deviceFields()
        val r = token(f)
        clientId = id.trim()
        return r
    }

    /** Asks for the e-mail with a two-step login code (provider 1). */
    fun sendEmailCode(email: String, passwordHash: String) {
        anonymous("POST", "/two-factor/send-email-login", buildJsonObject { put("email", email.trim()); put("masterPasswordHash", passwordHash); put("deviceIdentifier", deviceId) })
    }

    /** Asks Bitwarden to e-mail the new-device code again. */
    fun resendNewDeviceCode(email: String, passwordHash: String) {
        anonymous("POST", "/accounts/resend-new-device-otp", buildJsonObject { put("email", email.trim()); put("masterPasswordHash", passwordHash) })
    }

    private fun anonymous(method: String, path: String, body: JsonElement): JsonElement {
        val r = request(method, urls.api + path, emptyMap(), jsonBody(body), "application/json")
        if (!r.ok) failure(r)
        return r.json()
    }

    /** Gets a new access token with the refresh token. */
    fun refresh() = synchronized(refreshLock) {
        val t = tokens
        if (t.refresh.isEmpty()) throw ApiException("signed out: log in again", 401)
        failWhenRefused(t)
        val id = clientId.let { if (it.startsWith("user.")) Client.CLIENT_NAME else it }
        val res = try {
            token(listOf("grant_type" to "refresh_token", "client_id" to id, "refresh_token" to t.refresh))
        } catch (e: RefusedException) {
            refused = t.refresh
            throw ApiException("your session ended: log in again (${e.message})", 401)
        } catch (e: ApiException) {
            // Not a refusal: a server that is starting or a proxy's page doesn't mean that you have to log in again.
            throw if (e.status == 401) ApiException(e.message ?: "the server answered 401") else e
        }
        when (res) {
            // Bitwarden may not send a new refresh token: keep the one we have.
            is Login.Ok -> if (res.ok.tokens.refresh.isEmpty()) storeTokens(res.ok.tokens.copy(refresh = t.refresh))
            else -> throw ApiException("the server wants you to log in again", 401)
        }
    }

    // ------------------------------------------------------------------------------- the API

    private fun ensureToken(): String {
        val t = tokens
        if (t.access.isEmpty()) throw ApiException("signed out: log in again", 401)
        failWhenRefused(t)
        if (t.expires - Dates.now() < 60) {
            refresh()
            return tokens.access
        }
        return t.access
    }

    private fun authed(method: String, url: String, body: ByteArray?, contentType: String?): Response {
        var retried = false
        while (true) {
            val token = ensureToken()
            val r = request(method, url, mapOf("Authorization" to "Bearer $token"), body, contentType, change = method != "GET")
            // A proxy gave up waiting for the server behind it: that may still have done it.
            if (method != "GET" && (r.status in 502..504 || r.status in 520..524)) throw UncertainException(UncertainException.Why.NO_ANSWER)
            if (r.status == 401 && !retried) {
                retried = true
                refresh()
                continue
            }
            return r
        }
    }

    /** An authenticated API call; [path] starts with "/". Returns the JSON answer (JsonNull when empty). A change goes out once. */
    fun call(method: String, path: String, body: JsonElement? = null): JsonElement {
        val r = authed(method, urls.api + path, body?.let(::jsonBody), if (body != null) "application/json" else null)
        if (!r.ok) failure(r)
        return r.answer()
    }

    fun sync(): JsonElement = call("GET", "/sync?excludeDomains=true")

    /**
     * Downloads bytes from a full or server-relative URL (attachments, Send files). Only addresses on the account's
     * own server get the token; Bitwarden's own storage (Azure) URLs are signed and get none.
     */
    fun download(url: String): ByteArray {
        val full = if (url.startsWith("http")) url else urls.vault + url
        if (!full.startsWith("https://") && !(full.startsWith("http://") && runCatching { Urls.isLoopback(URI(full).host) }.getOrDefault(false))) {
            throw ApiException("refused a download address that isn't https")
        }
        val ours = listOf(urls.api, urls.vault, urls.identity).any { full.startsWith("$it/") || full == it }
        val r = if (ours) authed("GET", full, null, null) else request("GET", full, emptyMap(), null, null, bitwarden = false)
        if (!r.ok) throw ApiException("the server answered ${r.status}", r.status)
        return r.body
    }

    /** Uploads an encrypted file in a multipart form (Vaultwarden and self-hosted "direct" uploads). */
    fun upload(path: String, fileName: String, data: ByteArray) {
        val boundary = "----VaultCtrl" + B64.url(Rand.bytes(12))
        val out = ByteArrayOutputStream()
        val safeName = fileName.replace("\"", "").replace("\r", "").replace("\n", "")
        out.write("--$boundary\r\nContent-Disposition: form-data; name=\"data\"; filename=\"$safeName\"\r\nContent-Type: application/octet-stream\r\n\r\n".toByteArray())
        out.write(data)
        out.write("\r\n--$boundary--\r\n".toByteArray())
        val url = if (path.startsWith("http")) path else urls.api + path
        val r = authed("POST", url, out.toByteArray(), "multipart/form-data; boundary=$boundary")
        if (!r.ok) failure(r)
        r.answer()
    }

    /** Uploads to Bitwarden's cloud storage (Azure block blob, "fileUploadType": 1). */
    fun uploadAzure(url: String, data: ByteArray) {
        if (!url.startsWith("https://")) throw ApiException("refused an upload address that isn't https")
        val date = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneOffset.UTC))
        val r = request("PUT", url, mapOf("x-ms-blob-type" to "BlockBlob", "x-ms-version" to "2020-04-08", "x-ms-date" to date), data, "application/octet-stream", bitwarden = false, change = true)
        if (!r.ok) throw ApiException("the storage answered ${r.status}", r.status)
        // Azure answers a stored file with 201 and nothing in it.
        if (r.body.isNotEmpty()) throw UncertainException(UncertainException.Why.PAGE)
    }

    /** Fetches a website icon from the icon service (only when "Show website icons" is on). */
    fun icon(host: String): ByteArray? {
        if (!host.matches(Regex("^[A-Za-z0-9.-]{1,253}$"))) return null
        val r = runCatching { request("GET", "${urls.icons}/$host/icon.png", emptyMap(), null, null, bitwarden = false) }.getOrNull() ?: return null
        return if (r.ok && r.body.size < 512 * 1024) r.body else null
    }

    companion object {
        private const val MAX_BODY = 256 * 1024 * 1024

        /** Have I Been Pwned's range answer for a 5-character prefix (padded, so its size says nothing). */
        fun pwnedRange(prefix: String): String {
            require(prefix.matches(Regex("^[0-9A-F]{5}$")))
            val c = URL("https://api.pwnedpasswords.com/range/$prefix").openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                c.setRequestProperty("Add-Padding", "true")
                c.setRequestProperty("User-Agent", "VaultCtrl (Android)")
                if (c.responseCode != 200) throw ApiException("Have I Been Pwned answered ${c.responseCode}", c.responseCode)
                return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            } catch (e: ApiException) {
                throw e
            } catch (e: IOException) {
                throw OfflineException("couldn't reach Have I Been Pwned", e)
            } finally {
                c.disconnect()
            }
        }
    }
}
