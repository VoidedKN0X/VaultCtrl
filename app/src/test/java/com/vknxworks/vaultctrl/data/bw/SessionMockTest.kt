package com.vknxworks.vaultctrl.data.bw

import com.vknxworks.vaultctrl.mock.MockBitwarden
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.AfterClass
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.BeforeClass
import org.junit.Test

/**
 * The protocol end to end against [MockBitwarden] (127.0.0.1, synthetic accounts): logins with two-step and
 * new-device codes, API keys, refresh tokens, sync with organisation keys, every kind of change, attachments, Sends,
 * locking and the PIN. Never a real server or account.
 */
class SessionMockTest {
    class MemStore : Store {
        var account: Account? = null
        var tokens: Tokens? = null
        var cache: JsonObject? = null
        override fun saveAccount(a: Account) { account = a }
        override fun saveTokens(t: Tokens) { tokens = t }
        override fun saveCache(v: JsonObject) { cache = v }
    }

    companion object {
        const val PW = "correct horse battery staple"
        lateinit var mock: MockBitwarden
        lateinit var plain: MockBitwarden.Account
        lateinit var twoStep: MockBitwarden.Account
        lateinit var newDevice: MockBitwarden.Account
        lateinit var apiKey: MockBitwarden.Account

        @BeforeClass
        @JvmStatic
        fun up() {
            mock = MockBitwarden().start()
            plain = mock.add(MockBitwarden.Account("alex@example.test", PW, Kdf.Pbkdf2(5000)))
            mock.seedDemo(plain)
            twoStep = mock.add(MockBitwarden.Account("two@example.test", PW, Kdf.Argon2id(2, 16, 2), totpSecret = "JBSWY3DPEHPK3PXP"))
            newDevice = mock.add(MockBitwarden.Account("new@example.test", PW, Kdf.Pbkdf2(5000), newDeviceCheck = true))
            apiKey = mock.add(MockBitwarden.Account("api@example.test", PW, Kdf.Pbkdf2(5000), apiKey = "user.0001" to "s3cr3t"))
        }

        @AfterClass
        @JvmStatic
        fun down() = mock.stop()
    }

    private fun login(email: String, store: Store = MemStore(), device: String = "11111111-2222-4333-8444-555555555555"): Session {
        val p = Pending.start("self", mock.base, device, "Test phone", email, PW)
        val ok = (p.login() as? Login.Ok)?.ok ?: error("not logged in")
        return Session.fromLogin(p, ok, store).also { it.sync() }
    }

    @Test
    fun loginSyncAndOrganisations() {
        val store = MemStore()
        val s = login("Alex@Example.test ", store)
        val v = s.vault()
        val names = v.items.map { it.name }
        assertTrue(names.containsAll(listOf("Example mail", "Router admin", "Wi-Fi at home", "Test card", "Family streaming")))
        assertTrue(v.items.none { it.broken })
        val fam = v.items.first { it.name == "Family streaming" }
        assertEquals("Shared-Pass-42", fam.login.password)
        assertEquals("Family", v.collections.single().name)
        assertEquals("Work", v.folders.single().name)
        assertEquals("Directions", v.sends.single().name)
        assertEquals("Second door on the left", v.sends.single().text)
        assertEquals(1, v.orgs.size)
        assertEquals("alex@example.test", store.account!!.email)
        assertNotNull(store.tokens)
        assertNotNull(store.cache)
        // The client's identity headers.
        val h = mock.headers.last()
        assertEquals("desktop", h["bitwarden-client-name"])
        assertEquals("0", h["device-type"])
        assertEquals(Client.CLIENT_VERSION, h["bitwarden-client-version"])
    }

    @Test
    fun wrongPasswordIsRefused() {
        try {
            Pending.start("self", mock.base, "d", "Test", "alex@example.test", "wrong").login()
            fail()
        } catch (e: ApiException) {
            assertEquals("Username or password is incorrect. Try again", e.message)
        }
    }

    @Test
    fun hostileKdfIsRefusedBeforeDeriving() {
        mock.preloginOverride = buildJsonObject { put("kdf", 0); put("kdfIterations", 1) }
        try {
            Pending.start("self", mock.base, "d", "Test", "alex@example.test", PW)
            fail()
        } catch (e: CryptoException) {
            assertEquals(CryptoException.Kind.BAD_KDF, e.kind)
        } finally {
            mock.preloginOverride = null
        }
        mock.preloginOverride = buildJsonObject { put("kdf", 1); put("kdfIterations", 3); put("kdfMemory", 100_000); put("kdfParallelism", 4) }
        try {
            Pending.start("self", mock.base, "d", "Test", "alex@example.test", PW)
            fail()
        } catch (e: CryptoException) {
            assertEquals(CryptoException.Kind.BAD_KDF, e.kind)
        } finally {
            mock.preloginOverride = null
        }
    }

    @Test
    fun twoStepLogin() {
        val p = Pending.start("self", mock.base, "dev-2", "Test", "two@example.test", PW)
        val tf = p.login() as Login.TwoFactor
        assertEquals(listOf(0, 1, 7), tf.providers)
        assertTrue(p.login(Triple(0, "000000", false)) is Login.TwoFactor)
        val code = Totp.parse("JBSWY3DPEHPK3PXP")!!.code().first
        val ok = (p.login(Triple(0, code, true)) as Login.Ok).ok
        val s = Session.fromLogin(p, ok, MemStore())
        s.sync()
        assertEquals("two@example.test", s.account().email)
        assertEquals(Kdf.Argon2id(2, 16, 2), s.account().kdf())
        // E-mail codes too.
        val p2 = Pending.start("self", mock.base, "dev-2", "Test", "two@example.test", PW)
        p2.sendEmailCode()
        assertTrue(p2.login(Triple(1, "424242", false)) is Login.Ok)
    }

    @Test
    fun newDeviceCode() {
        val p = Pending.start("self", mock.base, "dev-new", "Test", "new@example.test", PW)
        assertEquals(Login.NewDevice, p.login())
        p.resendNewDeviceCode()
        assertEquals(Login.NewDevice, p.login(newDeviceOtp = "111111"))
        assertTrue(p.login(newDeviceOtp = "777777") is Login.Ok)
        // Known afterwards.
        assertTrue(Pending.start("self", mock.base, "dev-new", "Test", "new@example.test", PW).login() is Login.Ok)
    }

    @Test
    fun apiKeyLogin() {
        val s = Session.fromApiKey("self", mock.base, "dev-api", "Test", "user.0001", "s3cr3t", PW, MemStore())
        assertEquals("api@example.test", s.account().email)
        assertTrue(s.unlocked)
        s.vault()
        try {
            Session.fromApiKey("self", mock.base, "dev-api", "Test", "user.0001", "s3cr3t", "wrong", MemStore())
            fail()
        } catch (e: WrongSecretException) {
        }
    }

    @Test
    fun refreshTokens() {
        val store = MemStore()
        val s = login("alex@example.test", store)
        val before = store.tokens!!
        mock.tokenLifetime = 1
        try {
            // Expires within a minute: refreshed before the call.
            s.api.setTokens(s.api.tokens().copy(expires = Dates.now() + 10))
            s.sync()
            assertTrue(mock.log.isNotEmpty())
            assertFalse(store.tokens!!.access == before.access)
        } finally {
            mock.tokenLifetime = 3600
        }
        // A token the server forgot: 401, refresh, retry.
        s.api.setTokens(s.api.tokens().copy(access = "forgotten", expires = Dates.now() + 3600))
        s.sync()
        assertFalse(s.api.tokens().access == "forgotten")
    }

    @Test
    fun itemsFoldersAndTrash() {
        val s = login("alex@example.test")
        val created = s.saveItem(Item.new(ItemType.LOGIN).copy(name = "New one", login = LoginData(username = "u", password = "p1", uris = listOf(Uri("https://new.example.test")))), emptyList())
        assertEquals("p1", created.login.password)
        val edited = recordHistory(created, created.copy(login = created.login.copy(password = "p2")), Dates.isoNow())
        val saved = s.saveItem(edited, emptyList())
        assertEquals("p2", saved.login.password)
        assertEquals("p1", saved.history.first().password)
        // A stale copy is refused by the server (lastKnownRevisionDate).
        Thread.sleep(1100)
        val again = s.saveItem(saved.copy(notes = "n"), emptyList())
        try {
            s.saveItem(saved.copy(notes = "stale"), emptyList())
            fail()
        } catch (e: ApiException) {
            assertTrue(e.message!!.contains("out of date"))
        }
        assertEquals("n", again.notes)
        s.trash(again.id)
        assertNotNull(s.vault().items.first { it.id == again.id }.deleted)
        s.restore(again.id)
        assertNull(s.vault().items.first { it.id == again.id }.deleted)
        // Folders: add, rename, delete moves the items out.
        s.saveFolder(null, "Temp")
        val f = s.vault().folders.first { it.name == "Temp" }
        s.saveItem(s.vault().items.first { it.id == again.id }.copy(folderId = f.id), emptyList())
        s.saveFolder(f.id, "Temp 2")
        assertEquals("Temp 2", s.vault().folders.first { it.id == f.id }.name)
        s.deleteFolder(f.id)
        assertNull(s.vault().items.first { it.id == again.id }.folderId)
        s.deleteForever(again.id)
        assertTrue(s.vault().items.none { it.id == again.id })
        // A synced copy agrees with the local cache.
        s.sync()
        assertTrue(s.vault().items.none { it.id == again.id })
    }

    @Test
    fun organisationItemsAndCollections() {
        val s = login("alex@example.test")
        val v = s.vault()
        val col = v.collections.single()
        try {
            s.saveItem(Item.new(ItemType.NOTE).copy(name = "Shared", orgId = col.orgId), emptyList())
            fail()
        } catch (e: ApiException) {
        }
        val it = s.saveItem(Item.new(ItemType.NOTE).copy(name = "Shared", notes = "for the family", orgId = col.orgId), listOf(col.id))
        assertEquals("for the family", it.notes)
        assertEquals(col.orgId, it.orgId)
        s.setCollections(it.id, emptyList())
        assertTrue(s.vault().items.first { x -> x.id == it.id }.collectionIds.isEmpty())
    }

    @Test
    fun attachments() {
        val s = login("alex@example.test")
        val item = s.vault().items.first { it.name == "Wi-Fi at home" }
        val data = ByteArray(5000) { (it % 251).toByte() }
        s.uploadAttachment(item.id, "router.pdf", data)
        val att = s.vault().items.first { it.id == item.id }.attachments.single()
        assertEquals("router.pdf", att.fileName)
        // The server only ever had the encrypted file.
        assertFalse(plain.files.values.any { it.contentEquals(data) })
        assertArrayEquals(data, s.downloadAttachment(item.id, att.id))
        s.deleteAttachment(item.id, att.id)
        assertTrue(s.vault().items.first { it.id == item.id }.attachments.isEmpty())
    }

    @Test
    fun sends() {
        val s = login("alex@example.test")
        val deletion = Dates.iso(Dates.now() + 86400)
        var t = s.saveSend(Send(kind = 0, name = "Note", text = "hello", hidden = true, deletion = deletion, maxAccess = 3), null, "pw")
        assertTrue(t.hasPassword)
        assertEquals("hello", t.text)
        val link = s.sendLink(t)
        assertTrue(link.startsWith("${mock.base}/#/send/${t.accessId}/"))
        assertArrayEquals(t.secret, B64.unurl(link.substringAfterLast('/')))
        // Edit and keep the password, then remove it.
        t = s.saveSend(t.copy(name = "Note 2"), null, "")
        assertTrue(t.hasPassword)
        assertEquals("Note 2", t.name)
        t = s.saveSend(t, null, null)
        assertFalse(t.hasPassword)
        // A file Send: encrypted before upload.
        val bytes = "file body".toByteArray()
        val f = s.saveSend(Send(kind = 1, name = "File", deletion = deletion), "notes.txt" to bytes, null)
        assertEquals("notes.txt", f.fileName)
        assertTrue(plain.files.isNotEmpty())
        assertFalse(plain.files.values.any { it.contentEquals(bytes) })
        s.deleteSend(f.id)
        s.deleteSend(t.id)
        assertTrue(s.vault().sends.none { it.id == f.id || it.id == t.id })
    }

    @Test
    fun lockUnlockAndPin() {
        val store = MemStore()
        val s = login("alex@example.test", store)
        val user = s.userKey()!!
        val keysBefore = s.keys()!!
        s.lock()
        assertFalse(s.unlocked)
        assertTrue("locking overwrites the keys", keysBefore.user.enc.all { it == 0.toByte() })
        try { s.vault(); fail() } catch (e: LockedException) {}
        try { s.unlockWithPassword("nope"); fail() } catch (e: WrongSecretException) {}
        s.unlockWithPassword(PW)
        assertEquals("Example mail", s.vault().items.first { it.name == "Example mail" }.name)
        // PIN: the user key wrapped by the KDF of the PIN.
        val wrapped = pinProtect("1234", s.account(), user)
        s.lock()
        try { pinUnlock("9999", s.account(), wrapped); fail() } catch (e: WrongSecretException) {}
        s.unlockWithKey(pinUnlock("1234", s.account(), wrapped))
        assertTrue(s.unlocked)
        // A key that doesn't open the account's private key is refused.
        s.lock()
        try { s.unlockWithKey(SymKey.generate()); fail() } catch (e: WrongSecretException) {}
        assertFalse(s.unlocked)
        // Resuming from what was stored: locked until a secret is given, the offline copy works.
        val r = Session.resume(store.account!!, store.tokens!!, store.cache!!, MemStore(), "Test")
        assertFalse(r.unlocked)
        r.unlockWithPassword(PW)
        assertTrue(r.vault().items.any { it.name == "Family streaming" })
    }

    @Test
    fun onlyThisAccountsWholeVaultReplacesTheCopy() {
        val store = MemStore()
        val s = login("alex@example.test", store)
        val before = store.cache!!
        fun answer(text: String) = BwJson.parseToJsonElement(text)
        val id = s.account().userId
        assertTrue(id.isNotEmpty())
        for (bad in listOf(
            "null", "[]", "{}", """{"message":"error"}""", """{"ciphers":[]}""", """{"profile":{"id":"$id"}}""",
            """{"ciphers":null,"profile":{"id":"$id"}}""", """{"ciphers":{},"profile":{"id":"$id"}}""", """{"ciphers":[],"profile":[]}""",
            """{"ciphers":[],"profile":{}}""", """{"ciphers":[],"profile":{"id":"another"}}""",
        )) {
            try {
                s.applySync(answer(bad))
                fail(bad)
            } catch (e: ApiException) {
                assertEquals(bad, before, store.cache)
                assertEquals(bad, id, s.account().userId)
            }
        }
        s.sync()
        assertTrue(s.vault().items.isNotEmpty())
    }
}
