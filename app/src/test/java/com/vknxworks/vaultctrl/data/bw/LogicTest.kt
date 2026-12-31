package com.vknxworks.vaultctrl.data.bw

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** VaultCtrl-Linux's tests for TOTP, the generator, vault health, SSH keys, the model and the API helpers. */
class LogicTest {
    // ------------------------------------------------------------------ TOTP

    @Test
    fun rfc6238Vectors() {
        // RFC 6238 appendix B, 8 digits.
        val t = Totp.parse("otpauth://totp/x?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ&digits=8")!!
        assertEquals("94287082", t.codeAt(59).first)
        assertEquals("07081804", t.codeAt(1111111109).first)
        val s256 = "otpauth://totp/x?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZA&digits=8&algorithm=SHA256"
        assertEquals("46119246", Totp.parse(s256)!!.codeAt(59).first)
        val s512 = "otpauth://totp/x?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNA&digits=8&algorithm=SHA512"
        assertEquals("90693936", Totp.parse(s512)!!.codeAt(59).first)
    }

    @Test
    fun totpPlainAndLabels() {
        val t = Totp.parse("JBSW Y3DP EHPK 3PXP")!!
        assertEquals(6, t.digits)
        assertEquals(30L, t.codeAt(0).second)
        val l = Totp.parse("otpauth://totp/ACME%20Co:alex%40example.org?secret=JBSWY3DPEHPK3PXP&issuer=ACME%20Co&period=60")!!
        assertEquals("ACME Co", l.issuer)
        assertEquals("alex@example.org", l.account)
        assertEquals(60L, l.period)
        assertNull(Totp.parse("not base32 !"))
        assertNull(Totp.parse(""))
        val s = Totp.parse("steam://JBSWY3DPEHPK3PXP")!!
        val c = s.codeAt(1_700_000_000).first
        assertEquals(5, c.length)
        assertTrue(c.all { it in Totp.STEAM_CHARS })
        assertEquals("123 456", Totp.spaced("123456"))
        assertEquals("ABCDE", Totp.spaced("ABCDE"))
    }

    // ------------------------------------------------------------------ generator

    @Test
    fun passwordRules() {
        val o = GeneratorOptions(length = 20, special = true, minNumbers = 3, minSpecial = 2, avoidAmbiguous = true)
        repeat(200) {
            val p = Generator.password(o)
            assertEquals(20, p.length)
            assertTrue(p.count { it.isDigit() } >= 3)
            assertTrue(p.count { it in "!@#$%^&*" } >= 2)
            assertTrue(p.any { it.isUpperCase() })
            assertTrue(p.any { it.isLowerCase() })
            assertFalse(p.any { it in "IlO01" })
        }
        val p = Generator.password(GeneratorOptions(length = 5, upper = false, lower = false, numbers = true, special = false, minNumbers = 9))
        assertEquals(9, p.length)
        assertTrue(p.all { it.isDigit() })
    }

    @Test
    fun passphraseRules() {
        assertEquals(7776, Generator.words.size)
        val p = Generator.passphrase(GeneratorOptions(words = 4, separator = "_", capitalize = true, includeNumber = true))
        val parts = p.split('_')
        assertEquals(4, parts.size)
        assertTrue(parts.all { it.first().isUpperCase() })
        assertEquals(1, p.count { it.isDigit() })
    }

    @Test
    fun usernames() {
        val u = Generator.username(GeneratorOptions(usernameKind = "plus", email = "alex@example.org"))
        assertTrue(u.startsWith("alex+") && u.endsWith("@example.org"))
        assertTrue(Generator.username(GeneratorOptions(usernameKind = "catchall", domain = "example.org")).endsWith("@example.org"))
        assertEquals("", Generator.username(GeneratorOptions(usernameKind = "plus", email = "nope")))
    }

    @Test
    fun generatorOptionsJsonMatchesLinux() {
        val j = BwJson.encodeToString(GeneratorOptions.serializer(), GeneratorOptions())
        for (k in listOf("min_numbers", "min_special", "avoid_ambiguous", "include_number", "username_kind", "username_capitalize", "username_number")) assertTrue(k, j.contains("\"$k\""))
        val back = BwJson.decodeFromString(GeneratorOptions.serializer(), """{"kind":"passphrase","words":9,"min_numbers":4}""")
        assertEquals(9, back.words)
        assertEquals(4, back.minNumbers)
        assertEquals("-", back.separator)
    }

    // ------------------------------------------------------------------ health

    @Test
    fun scores() {
        assertEquals(0, Health.score("password"))
        assertEquals(0, Health.score("Password123!"))
        assertTrue(Health.score("qwertyuiop") <= 1)
        assertTrue(Health.weak("alexsmith2024", listOf("alex.smith@example.org", "alexsmith")))
        assertTrue(Health.score("correct-horse-battery-staple-orbit") >= 3)
        assertTrue(Health.score("9#vQm!2xR@7pLz&4") >= 4)
        assertFalse(Health.weak(""))
    }

    @Test
    fun hibp() {
        // SHA-1("password") = 5BAA61E4C9B93F3F0682250B6CF8331B7EE68FD8
        val (p, s) = Health.hibpParts("password")
        assertEquals("5BAA6", p)
        assertEquals("1E4C9B93F3F0682250B6CF8331B7EE68FD8", s)
        val body = "0018A45C4D1DEF81644B54AB7F969B88D65:1\r\n1E4C9B93F3F0682250B6CF8331B7EE68FD8:10434004\r\n"
        assertEquals(10434004L, Health.countInRange(body, s))
        assertEquals(0L, Health.countInRange(body, "FFFF"))
    }

    @Test
    fun reports() {
        val items = listOf(
            Item(id = "a", kind = ItemType.LOGIN, login = LoginData(password = "same-Pass-0rd!x", uris = listOf(Uri("http://router.lan")))),
            Item(id = "b", kind = ItemType.LOGIN, login = LoginData(password = "same-Pass-0rd!x")),
            Item(id = "c", kind = ItemType.LOGIN, login = LoginData(password = "same-Pass-0rd!x"), deleted = "2026-01-01T00:00:00Z"),
            Item(id = "d", kind = ItemType.LOGIN, login = LoginData(password = "123456")),
        )
        assertEquals(setOf("a", "b"), Health.reusedItems(items).map { it.first }.toSet())
        assertEquals(listOf("a"), Health.unsecuredItems(items))
        assertTrue(Health.weakItems(items, "x@y.z").any { it.first == "d" })
    }

    // ------------------------------------------------------------------ SSH

    @Test
    fun ed25519Rfc8032() {
        val seed = "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val pk = Ed25519.publicKey(seed).joinToString("") { "%02x".format(it) }
        assertEquals("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a", pk)
        val seed2 = "4ccd089b28ff96da9db6c346ec114e0f5b8a319f35aba624da8cf6ed4fb8a6fb".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertEquals("3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c", Ed25519.publicKey(seed2).joinToString("") { "%02x".format(it) })
    }

    @Test
    fun generatedKeyReadsBack() {
        val (pem, public, fp) = Ssh.generateEd25519()
        assertTrue(pem.startsWith("-----BEGIN OPENSSH PRIVATE KEY-----"))
        assertTrue(public.startsWith("ssh-ed25519 AAAAC3NzaC1lZDI1NTE5"))
        assertTrue(fp.startsWith("SHA256:"))
        assertEquals(public to fp, Ssh.publicOf(pem))
        assertEquals(fp, Ssh.fingerprintOfPublic("$public alex@phone"))
        assertNull(Ssh.publicOf("not a key"))
    }

    // ------------------------------------------------------------------ model

    private fun keys() = Keys(SymKey.generate(), emptyMap())

    @Test
    fun itemRoundtripKeepsUnknownParts() {
        val ks = keys()
        val it0 = Item.new(ItemType.LOGIN).copy(
            name = "Example",
            login = LoginData(username = "alex", password = "s3cret", totp = "JBSWY3DPEHPK3PXP", uris = listOf(Uri("https://example.org/login", 1))),
            fields = listOf(Field("PIN", "1234", 1)),
        )
        var body = encryptItem(it0, ks)
        // The server answers with the item; pretend it also has a passkey and an id.
        body = body.with("id", JsonPrimitive("00000000-0000-0000-0000-000000000001"))
            .with("login", body["login"]!!.jsonObject.with("fido2Credentials", JsonArray(listOf(buildJsonObject { put("credentialId", "2.x|y|z") }))))
            .with("revisionDate", JsonPrimitive("2026-12-14T10:00:00.000Z"))
        val back = decryptItem(body, ks)
        assertFalse(back.broken)
        assertEquals("Example", back.name)
        assertEquals("s3cret", back.login.password)
        assertEquals("https://example.org/login", back.login.uris[0].uri)
        assertEquals(1, back.login.uris[0].match)
        assertEquals("1234", back.fields[0].value)
        assertEquals(1, back.login.passkeys)
        val edited = recordHistory(back, back.copy(login = back.login.copy(password = "n3w")), "2026-12-14T11:00:00.000Z")
        val again = encryptItem(edited, ks)
        assertEquals(body["login"]!!.jsonObject["fido2Credentials"], again["login"]!!.jsonObject["fido2Credentials"])
        assertEquals("2026-12-14T10:00:00.000Z", again["lastKnownRevisionDate"]!!.jsonPrimitive.content)
        val after = decryptItem(again, ks)
        assertEquals("s3cret", after.history[0].password)
        assertEquals("n3w", after.login.password)
        // The URI checksum is the SHA-256 of the URI, encrypted.
        val sum = again["login"]!!.jsonObject["uris"]!!.jsonArray[0].jsonObject["uriChecksum"]!!.jsonPrimitive.content
        assertEquals(uriChecksum("https://example.org/login"), dec(sum, ks.user))
    }

    @Test
    fun itemKeyIsUsedAndKept() {
        val ks = keys()
        val ik = SymKey.generate()
        val wrapped = EncString.encrypt(ik.toBytes(), ks.user).toString()
        val raw = buildJsonObject {
            put("id", "a"); put("type", 2); put("key", wrapped); put("name", enc("Note", ik)); put("notes", enc("text", ik)); put("secureNote", buildJsonObject { put("type", 0) })
        }
        val it = decryptItem(raw, ks)
        assertEquals("text", it.notes)
        val body = encryptItem(it, ks)
        assertEquals(raw["key"], body["key"])
        assertEquals("Note", dec(body["name"]!!.jsonPrimitive.content, ik))
    }

    @Test
    fun wrongKeyMarksBroken() {
        val raw = buildJsonObject { put("id", "a"); put("type", 2); put("name", enc("x", SymKey.generate())) }
        assertTrue(decryptItem(raw, keys()).broken)
        // An organisation item without the organisation's key is broken too, never decrypted with the user key.
        val ks = keys()
        val org = buildJsonObject { put("id", "b"); put("type", 2); put("organizationId", "org1"); put("name", enc("x", ks.user)) }
        assertTrue(decryptItem(org, ks).broken)
    }

    @Test
    fun historyKeepsFiveAndHiddenFields() {
        val old = Item(id = "x", kind = ItemType.LOGIN, login = LoginData(password = "p0"), fields = listOf(Field("pin", "1", 1)),
            history = (1..5).map { HistoryEntry("h$it", "2020") })
        val n = recordHistory(old, old.copy(login = old.login.copy(password = "p1"), fields = listOf(Field("pin", "2", 1))), "now")
        assertEquals(5, n.history.size)
        assertEquals("pin: 1", n.history[0].password)
        assertEquals("p0", n.history[1].password)
        assertEquals("now", n.login.passwordRevision)
    }

    @Test
    fun sendRoundtrip() {
        val user = SymKey.generate()
        val secret = Rand.bytes(16)
        val key = SymKey.shareable(secret, "send", "send")
        val raw = buildJsonObject {
            put("id", "s"); put("accessId", "acc"); put("type", 0); put("key", EncString.encrypt(secret, user).toString())
            put("name", enc("Hello", key)); put("text", buildJsonObject { put("text", enc("body", key)); put("hidden", true) })
            put("password", "hash"); put("deletionDate", "2027-01-01T00:00:00Z")
        }
        val s = decryptSend(raw, user)
        assertEquals("Hello", s.name)
        assertEquals("body", s.text)
        assertTrue(s.hidden && s.hasPassword)
        assertArrayEquals(secret, s.secret)
        assertTrue(decryptSend(raw, SymKey.generate()).broken)
    }

    @Test
    fun extraTypesKeepPlainValues() {
        val ks = keys()
        val raw = buildJsonObject {
            put("id", "p"); put("type", ItemType.PASSPORT); put("name", enc("Pass", ks.user))
            put("passport", buildJsonObject { put("passportNumber", enc("X123", ks.user)); put("country", "BE") })
        }
        val it = decryptItem(raw, ks)
        assertEquals(setOf(Extra("passportNumber", "X123"), Extra("country", "BE")), it.extra.toSet())
        val body = encryptItem(it.copy(extra = it.extra.map { if (it.key == "passportNumber") it.copy(value = "Y9") else it }), ks)
        val p = body["passport"]!!.jsonObject
        assertEquals("Y9", dec(p["passportNumber"]!!.jsonPrimitive.content, ks.user))
    }

    // ------------------------------------------------------------------ API helpers

    @Test
    fun dates() {
        assertEquals("1970-01-01T00:00:00.000Z", Dates.iso(0))
        assertEquals(1_797_243_630L, Dates.parse("2026-12-14T10:20:30.123456Z"))
        assertEquals("2026-12-14T10:20:30.000Z", Dates.iso(1_797_243_630))
        assertEquals(Dates.parse("2024-02-28T23:00:00Z"), Dates.parse("2024-02-29T00:00:00+01:00"))
        assertNull(Dates.parse("nope"))
    }

    @Test
    fun urls() {
        assertEquals("https://vault.example.org/api", Urls.of("self", "vault.example.org/").api)
        assertTrue(runCatching { Urls.of("self", "http://vault.example.org") }.isFailure)
        assertTrue(runCatching { Urls.of("self", "http://10.0.2.2:8080") }.isFailure)
        assertTrue(runCatching { Urls.of("self", "http://127.0.0.1.example.org") }.isFailure)
        assertTrue(runCatching { Urls.of("self", "ftp://vault.example.org") }.isFailure)
        assertTrue(runCatching { Urls.of("self", "") }.isFailure)
        assertEquals("http://127.0.0.1:8080/identity", Urls.of("self", "http://127.0.0.1:8080").identity)
        assertEquals("http://localhost:8080/api", Urls.of("self", "http://localhost:8080").api)
        assertEquals("https://api.bitwarden.eu", Urls.of("eu", "").api)
    }

    @Test
    fun errors() {
        val v = BwJson.parseToJsonElement("""{"message": "The model state is invalid.", "validationErrors": {"": ["Username or password is incorrect. Try again"]}}""")
        assertEquals("Username or password is incorrect. Try again", errorMessage(v))
        val v2 = BwJson.parseToJsonElement("""{"error": "invalid_grant", "ErrorModel": {"Message": "new device verification required"}}""")
        assertEquals("new device verification required", errorMessage(v2))
    }

    @Test
    fun caseInsensitiveFields() {
        val v = BwJson.parseToJsonElement("""{"Key":"k","kdfIterations":"5000","Nothing":null}""") as JsonObject
        assertEquals("k", v.str("key"))
        assertEquals(5000L, v.long("KdfIterations"))
        assertNull(v.field("nothing"))
        assertEquals("x", v.with("key", JsonPrimitive("x")).str("Key"))
        assertEquals(1, v.with("key", JsonPrimitive("x")).keys.count { it.equals("key", true) })
    }

    // ------------------------------------------------------------------ autofill matching

    @Test
    fun uriMatching() {
        val web = UriMatch.Target(null, "login.example.co.uk")
        assertEquals("example.co.uk", UriMatch.baseDomain("login.example.co.uk"))
        assertEquals("example.org", UriMatch.baseDomain("a.b.example.org"))
        assertEquals("alice.github.io", UriMatch.baseDomain("alice.github.io"))
        assertEquals("198.51.100.1", UriMatch.baseDomain("198.51.100.1"))
        assertTrue(UriMatch.matches(Uri("https://www.example.co.uk/x"), web, null))
        assertFalse(UriMatch.matches(Uri("https://other.co.uk"), web, null))
        assertFalse(UriMatch.matches(Uri("https://www.example.co.uk"), web, UriMatch.HOST))
        assertTrue(UriMatch.matches(Uri("https://login.example.co.uk"), web, UriMatch.HOST))
        assertFalse(UriMatch.matches(Uri("https://www.example.co.uk", UriMatch.NEVER), web, null))
        assertTrue(UriMatch.matches(Uri("https://login.example.co.uk", UriMatch.EXACT), web, null))
        // "Starts with" stops at the end of the host: a prefix of the host name is not the same site.
        assertTrue(UriMatch.matches(Uri("https://login.example.co.uk/", UriMatch.STARTS_WITH), web, null))
        assertFalse(UriMatch.matches(Uri("https://login.example", UriMatch.STARTS_WITH), web, null))
        assertFalse(UriMatch.matches(Uri("https://bank.com", UriMatch.STARTS_WITH), UriMatch.Target(null, "bank.com.evil.net"), null))
        assertFalse(UriMatch.matches(Uri("https://bank.co", UriMatch.STARTS_WITH), UriMatch.Target(null, "bank.com"), null))
        assertTrue(UriMatch.matches(Uri("^https://login\\.example\\.co\\.uk$", UriMatch.REGEX), web, null))
        // GitHub Pages sites are separate owners.
        val gh = UriMatch.Target(null, "mallory.github.io")
        assertFalse(UriMatch.matches(Uri("https://alice.github.io"), gh, null))
        // Apps only by androidapp://, and never a website's login.
        val app = UriMatch.Target("com.example.app", null)
        assertTrue(UriMatch.matches(Uri("androidapp://com.example.app"), app, null))
        assertFalse(UriMatch.matches(Uri("https://example.app"), app, null))
        assertFalse(UriMatch.matches(Uri("androidapp://com.example.app"), web, null))
        assertFalse(UriMatch.matches(Uri("androidapp://com.example.app.evil"), app, null))
        // Country registries missing from the built-in list: com.co, co.ke, org.ng… are suffixes, not one site.
        assertEquals("bank.com.co", UriMatch.baseDomain("login.bank.com.co"))
        assertFalse(UriMatch.matches(Uri("https://bank.com.co"), UriMatch.Target(null, "evil.com.co"), null))
        assertFalse(UriMatch.matches(Uri("https://bank.co.ke"), UriMatch.Target(null, "evil.co.ke"), null))
        assertTrue(UriMatch.matches(Uri("https://bank.co.ke"), UriMatch.Target(null, "www.bank.co.ke"), null))
        // An ordinary domain with a ccTLD still matches its subdomains.
        assertTrue(UriMatch.matches(Uri("https://web.de"), UriMatch.Target(null, "login.web.de"), null))
        val items = listOf(
            Item(id = "1", name = "B", kind = ItemType.LOGIN, login = LoginData(uris = listOf(Uri("example.co.uk")))),
            Item(id = "2", name = "A", kind = ItemType.LOGIN, login = LoginData(uris = listOf(Uri("https://login.example.co.uk")))),
            Item(id = "3", name = "C", kind = ItemType.LOGIN, login = LoginData(uris = listOf(Uri("https://login.example.co.uk"))), deleted = "x"),
        )
        assertEquals(listOf("2", "1"), UriMatch.logins(items, web, null).map { it.id })
    }

    @Test
    fun onlyBrowsersMayClaimAWebsite() {
        // Any app can put any web domain in its own screen; only a browser's is believed.
        val bank = Item(id = "b", name = "Bank", kind = ItemType.LOGIN, login = LoginData(username = "me", password = "pw", uris = listOf(Uri("https://bank.example"))))
        val fake = UriMatch.target("com.evil.flashlight", "bank.example", "https", trusted = true)
        assertFalse(fake.isWeb)
        assertEquals("com.evil.flashlight", fake.packageName)
        assertTrue(UriMatch.logins(listOf(bank), fake, null).isEmpty())
        val chrome = UriMatch.target("com.android.chrome", "bank.example", "https", trusted = true)
        assertTrue(chrome.isWeb)
        assertEquals(listOf("b"), UriMatch.logins(listOf(bank), chrome, null).map { it.id })
        // An app without a web domain is matched by its package, browser or not.
        assertEquals("org.mozilla.firefox", UriMatch.target("org.mozilla.firefox", null, null, trusted = true).packageName)
        assertFalse(UriMatch.target("org.mozilla.firefox", " ", null, trusted = true).isWeb)
        // A browser's name on an app whose identity didn't check out: treated as an app.
        val named = UriMatch.target("com.android.chrome", "bank.example", "https", trusted = false)
        assertFalse(named.isWeb)
        assertTrue(UriMatch.logins(listOf(bank), named, null).isEmpty())
    }

    @Test
    fun aBrowserIsItsNameAndItsCertificate() {
        val chrome = "f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83"
        val other = "00".repeat(32)
        assertEquals(UriMatch.Browser.TRUSTED, UriMatch.browser("com.android.chrome", setOf(chrome), system = false, confirmed = null))
        // Chrome's name with another certificate, sideloaded: not believed, also not after a confirmation of a third certificate.
        assertEquals(UriMatch.Browser.UNVERIFIED, UriMatch.browser("com.android.chrome", setOf(other), system = false, confirmed = null))
        assertEquals(UriMatch.Browser.UNVERIFIED, UriMatch.browser("com.android.chrome", setOf(other), system = false, confirmed = "11".repeat(32)))
        // The phone maker's own build, or one you confirmed with exactly this certificate.
        assertEquals(UriMatch.Browser.TRUSTED, UriMatch.browser("com.android.chrome", setOf(other), system = true, confirmed = null))
        assertEquals(UriMatch.Browser.TRUSTED, UriMatch.browser("org.torproject.torbrowser", setOf(other), system = false, confirmed = other))
        assertEquals(UriMatch.Browser.UNVERIFIED, UriMatch.browser("org.torproject.torbrowser", setOf(other), system = false, confirmed = null))
        // Not installed (no certificate readable), and apps that aren't browsers at all.
        assertEquals(UriMatch.Browser.UNVERIFIED, UriMatch.browser("com.android.chrome", emptySet(), system = false, confirmed = null))
        assertEquals(UriMatch.Browser.NO, UriMatch.browser("com.evil.flashlight", setOf(chrome), system = true, confirmed = chrome))
        // Every pinned browser is in the list of browsers, and every pin is a SHA-256 in lower-case hex.
        assertTrue(UriMatch.TRUSTED_BROWSERS.containsAll(UriMatch.BROWSER_CERTS.keys))
        assertTrue(UriMatch.BROWSER_CERTS.values.flatten().all { it.matches(Regex("[0-9a-f]{64}")) })
    }

    @Test
    fun theWordSeparatorIsOneSignAndANewOneTakesItsPlace() {
        assertEquals("_", oneSign("-_", "-"))
        assertEquals("_", oneSign("_-", "-"))
        assertEquals("-", oneSign("--", "-"))
        assertEquals("-", oneSign("-", "-"))
        assertEquals("", oneSign("", "-"))
        assertEquals("a", oneSign("abc", ""))
        assertEquals("\uD83D\uDE00", oneSign("-\uD83D\uDE00", "-"))
        assertEquals("x", oneSign("\uD83D\uDE00x", "\uD83D\uDE00"))
    }
}
