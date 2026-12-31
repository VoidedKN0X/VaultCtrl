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
        var cacheFull = false
        override fun saveCache(v: JsonObject): Boolean = !cacheFull.also { if (!it) cache = v }
        var shut = false
        override fun cacheShut() = shut
        var copy: VaultCopy? = null
        var full = false
        override fun loadCopy(): SavedCopy = copy?.let { SavedCopy.Here(it) } ?: SavedCopy.None
        override fun saveCopy(c: VaultCopy): Boolean = !full.also { if (!it) copy = c }
        override fun dropCopy(): Boolean = true.also { copy = null }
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

    private fun login(email: String, password: String): Session {
        val p = Pending.start("self", mock.base, "11111111-2222-4333-8444-555555555555", "Test phone", email, password)
        return Session.fromLogin(p, (p.login() as Login.Ok).ok, MemStore())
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
    fun whatCantBeReadIsntSavedOver() {
        val s = login("alex@example.test")
        val item = s.vault().items.first()
        val send = s.vault().sends.first()
        val n = mock.log.size
        for (act in listOf<() -> Unit>({ s.saveItem(item.copy(broken = true), emptyList()) }, { s.saveSend(send.copy(broken = true), null, "") }))
            try { act(); fail() } catch (e: ApiException) { assertTrue("${e.message}", e.message!!.contains("can't be read")) }
        assertEquals(n, mock.log.size)
    }

    @Test
    fun lockUnlockAndPin() {
        val store = MemStore()
        val s = login("alex@example.test", store)
        val user = s.userKey()!!
        val keysBefore = Session::class.java.getDeclaredField("keys").apply { isAccessible = true }.get(s) as Keys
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
        try { s.unlockWithKey(SymKey.generate()); fail() } catch (e: KeyChangedException) {}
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

    private fun JsonObject.items(f: (JsonObject) -> JsonObject?) = with("ciphers", kotlinx.serialization.json.JsonArray(arr("ciphers").mapNotNull { f(it as JsonObject) }))

    private fun JsonObject.set(name: String, v: String) = with(name, kotlinx.serialization.json.JsonPrimitive(v))

    @Test
    fun anEmptyVaultFromTheServerNeverCostsTheCopy() {
        val store = MemStore()
        val s = login("alex@example.test", store)
        val full = store.cache!!
        val names = s.vault().items.map { it.name }
        assertTrue(names.isNotEmpty())
        val none = full.items { null }

        // No room for the copy: nothing changes.
        store.full = true
        assertTrue(runCatching { s.applySync(none) }.exceptionOrNull() is ApiException)
        assertEquals(full, store.cache)
        store.full = false

        s.applySync(none)
        assertTrue(s.vault().items.isEmpty())
        val copy = s.copiedVault()!!
        assertEquals(names, copy.items.map { it.name })
        assertEquals("Shared-Pass-42", copy.items.first { it.name == "Family streaming" }.login.password)
        assertEquals("Work", copy.folders.single().name)
        assertEquals("Family", copy.collections.single().name)

        // Again empty, and then one new item: the copy stays, also after a restart.
        s.applySync(none)
        val one = full.items { o -> o.takeIf { it.str("id") == full.arr("ciphers").first().str("id") } }
        s.applySync(one)
        assertNotNull(store.copy)
        val again = Session.resume(store.account!!, Tokens(), store.cache!!, store, "Test phone")
        again.unlockWithPassword(PW)
        assertEquals(names, again.copiedVault()!!.items.map { it.name })

        // Empty once more, with something new on the phone: never over the first copy.
        val e = runCatching { s.applySync(none) }.exceptionOrNull()
        assertTrue("$e", e is ApiException)
        assertEquals(one, store.cache)
        assertEquals(full, store.copy!!.vault)

        // Everything back, but not saved on the phone: the copy stays.
        store.cacheFull = true
        s.applySync(full)
        assertNotNull(store.copy)
        store.cacheFull = false

        // Everything back: it goes by itself.
        s.applySync(full)
        assertNull(store.copy)
    }

    @Test
    fun aSyncThatWasEndedAfterSavingTheCopyGoesOn() {
        val store = MemStore()
        val s = login("alex@example.test", store)
        store.copy = VaultCopy(s.account(), store.cache!!)
        s.applySync(store.cache!!.items { null })
        assertTrue(s.vault().items.isEmpty())
        assertNotNull(s.copiedVault())
    }

    @Test
    fun theCopyOnlyGoesWhenNothingInItCanBeLost() {
        fun item(id: String, revision: String?, deleted: String? = null, files: Int = 0) = buildJsonObject {
            put("id", id)
            revision?.let { put("revisionDate", it) }
            deleted?.let { put("deletedDate", it) }
            put("attachments", kotlinx.serialization.json.JsonArray(List(files) { buildJsonObject { put("id", "f$it") } }))
        }
        fun vault(vararg items: JsonObject) = buildJsonObject { put("ciphers", kotlinx.serialization.json.JsonArray(items.toList())) }
        val old = "2026-12-01T10:00:00.000Z"
        val new = "2026-12-20T10:00:00.000Z"
        val copy = vault(item("a", new, files = 2), item("b", old, deleted = old))
        assertTrue(allBack(copy, vault(item("b", old, deleted = old), item("a", new, files = 2), item("c", old))))
        assertTrue(allBack(copy, vault(item("a", new, files = 3), item("b", new))))
        assertFalse(allBack(copy, vault(item("a", new, files = 2))))
        // From an older backup.
        assertFalse(allBack(copy, vault(item("a", old, files = 2), item("b", old, deleted = old))))
        assertFalse(allBack(copy, vault(item("a", new, deleted = new, files = 2), item("b", old))))
        assertFalse(allBack(copy, vault(item("a", new, files = 1), item("b", old))))
        assertFalse(allBack(copy, vault(item("a", null, files = 2), item("b", old))))
        assertFalse(allBack(vault(item("a", null)), vault(item("a", new))))
    }

    /** Another key for the account, as after a rotation or a new password: the copy still opens with what it had then. */
    @Test
    fun theCopyOpensWithTheMasterPasswordOfThen() {
        val store = MemStore()
        val s = login("alex@example.test", store)
        val names = s.vault().items.map { it.name }
        s.applySync(store.cache!!.items { null })
        val other = login("new-key@example.test".also { m -> mock.add(MockBitwarden.Account(m, "another password", Kdf.Pbkdf2(5000))) }, "another password")
        store.account = other.account()
        val now = Session.resume(other.account(), Tokens(), store.cache!!, store, "Test phone")
        now.unlockWithPassword("another password")
        assertNull(now.copiedVault())
        assertTrue(runCatching { now.copiedVault("another password") }.exceptionOrNull() is WrongSecretException)
        assertEquals(names, now.copiedVault(PW)!!.items.map { it.name })
    }

    /** The password was changed on the server: without a sync the phone doesn't know, and the old one keeps working. */
    @Test
    fun offlineTheOldMasterPasswordWorksUntilASync() {
        val store = MemStore()
        val s = login("alex@example.test", store)
        val offline = Session.resume(store.account!!, Tokens(), store.cache!!, store, "Test phone")
        offline.checkPassword(PW).wipe()
        val key = s.userKey()!!
        val changed = protectUserKey(kdfKey("changed password", s.account().salt(), s.account().kdf()), key)
        val profile = (store.cache!!["profile"] as JsonObject).set("key", changed)
        s.applySync(store.cache!!.with("profile", profile))
        s.checkPassword("changed password").wipe()
        assertTrue(runCatching { s.checkPassword(PW) }.exceptionOrNull() is WrongSecretException)
        offline.checkPassword(PW).wipe()
    }

    private class Plain : com.vknxworks.vaultctrl.data.crypto.KeyWrapper {
        override fun wrap(plain: ByteArray) = byteArrayOf(1) + plain
        override fun unwrap(wrapped: ByteArray) = wrapped.drop(1).toByteArray()
        override fun isBusy(error: Throwable) = false
    }

    /** Who knows the old master password can open the copy with it, but gets no more guesses at the new one. */
    @Test
    fun theOldPasswordOfTheCopyGivesNoNewTries() {
        val dir = java.nio.file.Files.createTempDirectory("vault").toFile()
        try {
            val store = com.vknxworks.vaultctrl.data.VaultStore(dir, com.vknxworks.vaultctrl.data.crypto.DataKeyStore(dir, Plain()) { System.currentTimeMillis() }) { 1L }
            val s = login("alex@example.test", store)
            val full = store.loadCache()
            val profile = full["profile"] as JsonObject
            val changed = protectUserKey(kdfKey("changed password", s.account().salt(), s.account().kdf()), s.userKey()!!)
            fun now(p: String) = store.tryPassword(s) { s.checkPassword(p).wipe(); true }
            fun copy(p: String) = store.tryPassword(s) { checkNotNull(s.copiedVault(p)); s.copyHasPasswordOfNow() }
            val right = com.vknxworks.vaultctrl.data.VaultStore.PasswordTry.RIGHT
            val wrong = com.vknxworks.vaultctrl.data.VaultStore.PasswordTry.WRONG
            val limit = com.vknxworks.vaultctrl.data.VaultStore.PasswordTry.LIMIT

            // The same password as now: the count is 0 again.
            s.applySync(full.items { null })
            repeat(4) { assertEquals(wrong, now("guess $it")) }
            assertEquals(right, copy(PW))
            repeat(4) { assertEquals(wrong, now("guess $it")) }
            assertEquals(right, now(PW))

            // Changed on the server since: opening the copy takes back only its own try.
            s.applySync(full.items { null }.with("profile", profile.set("key", changed)))
            repeat(4) { assertEquals(wrong, now("guess $it")) }
            assertEquals(right, copy(PW))
            assertEquals(right, copy(PW))
            assertFalse(store.passwordOnly())
            assertEquals(limit, now("guess 5"))
            assertTrue(store.passwordOnly())
            assertEquals(limit, copy(PW))
            assertEquals(limit, now("changed password"))
            // A wrong one for the copy counts too; the vault itself opened with the right one sets it back.
            store.passwordRight()
            repeat(4) { assertEquals(wrong, copy("guess $it")) }
            assertEquals(limit, now("guess"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aRefusedLoginSaysTheItemsHereMayBeTheLast() {
        val store = MemStore()
        val s = login("alex@example.test", store)
        val cache = store.cache
        assertFalse(s.mayBeLast())
        // Starting, or a proxy's page: nobody has to log in again for that.
        for (status in listOf(302, 403, 404, 502, 503)) {
            mock.tokenStatus = status
            val e = runCatching { s.sync() }.exceptionOrNull()
            assertTrue("$status $e", e is ApiException && e.status != 401 && !e.message!!.contains("log in again"))
            assertFalse("$status", s.mayBeLast())
        }
        mock.tokenStatus = 0
        mock.strange = true
        val refusedWith = runCatching { s.sync() }.exceptionOrNull()
        mock.strange = false
        assertEquals("$refusedWith", 401, (refusedWith as ApiException).status)
        assertTrue(s.mayBeLast())
        assertEquals(cache, store.cache)
        // Known on the lock screen after a new start too, before any sync.
        val again = Session.resume(store.account!!, Tokens(), store.cache!!, store, "Test phone")
        assertFalse(again.unlocked)
        assertTrue(again.mayBeLast())
        // Nothing here: nothing to lose.
        assertFalse(Session.resume(store.account!!, Tokens(), JsonObject(emptyMap()), store, "Test phone").mayBeLast())
        // Accepted again.
        s.applySync(store.cache!!)
        assertFalse(s.mayBeLast())
        assertFalse(store.account!!.refused)
    }

    @Test
    fun aRefusedLoginIsNotSentAgainByItself() {
        val store = MemStore()
        val s = login("alex@example.test", store)
        fun asked(): Int {
            val before = mock.log.count { it == "POST /identity/connect/token" }
            assertTrue(runCatching { s.sync() }.isFailure)
            return mock.log.count { it == "POST /identity/connect/token" } - before
        }
        s.api.setTokens(s.api.tokens().copy(expires = 0))
        // A page in between is no refusal: tried again every time.
        for (status in listOf(401, 502)) {
            mock.tokenStatus = status
            assertEquals("$status", listOf(1, 1), listOf(asked(), asked()))
        }
        mock.tokenStatus = 0
        mock.strange = true
        try {
            assertEquals(1, asked())
            val before = mock.log.size
            repeat(3) { asked() }
            assertEquals("nothing goes out at all", before, mock.log.size)
            assertEquals(401, (runCatching { s.sync() }.exceptionOrNull() as ApiException).status)
            // Asked for by you: once more, then quiet again.
            s.allowLogin()
            assertEquals(listOf(1, 0), listOf(asked(), asked()))
        } finally {
            mock.strange = false
        }
        s.allowLogin()
        s.sync()
        assertTrue(s.api.tokens().access.isNotEmpty())
    }

    @Test
    fun anotherAccountsVaultSaysTheItemsHereMayBeTheLast() {
        val store = MemStore()
        val s = login("alex@example.test", store)
        val other = Session.resume(s.account().copy(userId = "someone-else"), store.tokens!!, store.cache!!, store, "Test phone")
        assertTrue(runCatching { other.sync() }.exceptionOrNull() is OtherVaultException)
        assertTrue(other.mayBeLast())
        assertTrue(store.account!!.refused)
    }

    private fun phone(dir: java.io.File) = com.vknxworks.vaultctrl.data.VaultStore(dir, com.vknxworks.vaultctrl.data.crypto.DataKeyStore(dir, Plain()) { System.currentTimeMillis() }) { 1L }

    /** Files of an account on the disk, also set-aside ones; not the key and what is kept over a log-out. */
    private fun left(dir: java.io.File) = java.io.File(dir, "vault").list().orEmpty().filter { n -> com.vknxworks.vaultctrl.data.VaultStore.ALL.any { n.startsWith(it) } }.sorted()

    /** A sync was still under way at the log-out: its answer, whatever it is, brings nothing back. */
    @Test
    fun aLateAnswerWritesNothingAfterLoggingOut() {
        val other = "late-${System.nanoTime()}@example.test".also { mock.add(MockBitwarden.Account(it, PW, Kdf.Pbkdf2(5000))) }
        for (answer in listOf("401", "200", "empty", "token")) for (again in listOf(false, true)) {
            val name = "$answer, new login $again"
            val dir = java.nio.file.Files.createTempDirectory("vault").toFile()
            try {
                val store = phone(dir)
                val s = login("alex@example.test", store)
                assertTrue(name, left(dir).size >= 3)
                mock.waiting = java.util.concurrent.CountDownLatch(1)
                mock.hold = java.util.concurrent.CountDownLatch(1)
                var ended: Throwable? = null
                val late = Thread { ended = runCatching { s.sync() }.exceptionOrNull() }.also { it.start() }
                assertTrue(name, mock.waiting.await(10, java.util.concurrent.TimeUnit.SECONDS))
                s.logout()
                s.afterLastWrite { store.forgetAll() }
                assertEquals(name, emptyList<String>(), left(dir))
                val hold = mock.hold!!
                mock.hold = null
                val next = if (again) login(other, store) else null
                val before = java.io.File(dir, "vault").listFiles()!!.associate { it.name to it.readBytes().toList() }
                when (answer) {
                    "401" -> mock.strange = true
                    "empty" -> assertTrue(name, runCatching { s.applySync(nothing(s)) }.isFailure)
                    "token" -> s.api.onTokens!!(Tokens("late", "late", 1))
                }
                hold.countDown()
                late.join(20_000)
                mock.strange = false
                assertFalse(name, late.isAlive)
                if (answer == "401") assertTrue("$name $ended", ended is ApiException)
                s.keep()
                assertEquals(name, before, java.io.File(dir, "vault").listFiles()!!.associate { it.name to it.readBytes().toList() })
                if (next == null) assertEquals(name, emptyList<String>(), left(dir)) else assertEquals(name, other, phone(dir).loadAccount()!!.email)
                assertNull(name, s.ifLoggedIn { 1 })
            } finally {
                mock.hold = null
                mock.strange = false
                dir.deleteRecursively()
            }
        }
    }

    private fun nothing(s: Session): JsonObject = buildJsonObject {
        put("profile", buildJsonObject { put("id", s.account().userId) })
        put("ciphers", kotlinx.serialization.json.JsonArray(emptyList()))
    }

    /** Deleting waits for a write that is under way, and no write starts after it. */
    @Test
    fun deletingComesAfterTheLastWrite() {
        val began = java.util.concurrent.CountDownLatch(1)
        val go = java.util.concurrent.CountDownLatch(1)
        val order = java.util.Collections.synchronizedList(mutableListOf<String>())
        var slow = false
        val inner = MemStore()
        val s = login("alex@example.test", object : Store by inner {
            override fun saveAccount(a: Account) {
                if (slow) { began.countDown(); go.await(10, java.util.concurrent.TimeUnit.SECONDS) }
                order += "account"
                inner.saveAccount(a)
            }
            override fun saveCache(v: JsonObject): Boolean = inner.saveCache(v).also { order += "cache" }
        })
        order.clear()
        slow = true
        val sync = Thread { runCatching { s.sync() } }.also { it.start() }
        assertTrue(began.await(10, java.util.concurrent.TimeUnit.SECONDS))
        s.logout()
        val delete = Thread { s.afterLastWrite { order += "deleted" } }.also { it.start() }
        Thread.sleep(200)
        assertEquals(emptyList<String>(), order.toList())
        go.countDown()
        sync.join(10_000)
        delete.join(10_000)
        assertEquals(listOf("account", "deleted"), order.toList())
    }

    /** The master password is being checked while a sync comes in: neither may wait for the other for good. */
    @Test
    fun checkingThePasswordAndASyncDoNotBlockEachOther() {
        val dir = java.nio.file.Files.createTempDirectory("vault").toFile()
        try {
            val store = phone(dir)
            val s = login("alex@example.test", store)
            val cache = store.loadCache()
            val inside = java.util.concurrent.CountDownLatch(1)
            val go = java.util.concurrent.CountDownLatch(1)
            var result: com.vknxworks.vaultctrl.data.VaultStore.PasswordTry? = null
            val check = kotlin.concurrent.thread(isDaemon = true) {
                result = store.tryPassword(s) {
                    inside.countDown()
                    go.await()
                    s.checkPassword(PW).wipe()
                    true
                }
            }
            assertTrue(inside.await(10, java.util.concurrent.TimeUnit.SECONDS))
            val sync = kotlin.concurrent.thread(isDaemon = true) { s.applySync(cache) }
            // Done, or standing still with the session's lock in its hands.
            for (i in 1..100) if (sync.isAlive && sync.state != Thread.State.BLOCKED) Thread.sleep(20)
            go.countDown()
            check.join(10_000)
            sync.join(10_000)
            assertFalse("both stand still", check.isAlive || sync.isAlive)
            assertEquals(com.vknxworks.vaultctrl.data.VaultStore.PasswordTry.RIGHT, result)

            // Logged out in between: nothing is counted and nothing written.
            val late = store.tryPassword(s) {
                s.logout()
                s.afterLastWrite { store.forgetAll() }
                throw WrongSecretException()
            }
            assertEquals(com.vknxworks.vaultctrl.data.VaultStore.PasswordTry.NOT_CHECKED, late)
            assertEquals(emptyList<String>(), left(dir))
            assertFalse(store.passwordOnly())
        } finally {
            dir.deleteRecursively()
        }
    }

    /** The copy on the phone can't be opened now: an empty answer isn't taken over it, a vault with items is. */
    @Test
    fun anEmptyAnswerNeverReplacesACopyThatCannotBeRead() {
        val dir = java.nio.file.Files.createTempDirectory("vault").toFile()
        try {
            login("alex@example.test", phone(dir))
            val good = phone(dir).loadCache()
            val f = java.io.File(dir, "vault/" + com.vknxworks.vaultctrl.data.VaultStore.CACHE)
            val sealed = f.readBytes()
            f.writeBytes(sealed.copyOf().also { it[it.size - 1] = (it.last() + 1).toByte() })
            val broken = f.readBytes()
            val store = phone(dir)
            assertTrue(store.loadCache().isEmpty())
            val s = Session.resume(store.loadAccount()!!, store.loadTokens(), store.loadCache(), store, "Test phone")
            val e = runCatching { s.applySync(good.items { null }) }.exceptionOrNull()
            assertTrue("$e", e is ApiException)
            assertTrue(broken.contentEquals(f.readBytes()))
            // It opens again after all.
            f.writeBytes(sealed)
            assertEquals(good, phone(dir).loadCache())
            f.writeBytes(broken)
            s.applySync(good)
            assertEquals(good, phone(dir).loadCache())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun theAccountIdIsComparedWithoutCase() {
        val store = MemStore()
        val s = login("alex@example.test", store)
        val profile = store.cache!!["profile"] as JsonObject
        s.applySync(store.cache!!.with("profile", profile.set("id", profile.str("id")!!.uppercase())))
        s.applySync(store.cache!!.with("profile", profile.set("id", profile.str("id")!!.lowercase())))
        assertFalse(s.mayBeLast())
    }

    /**
     * The account got another key on another device: the old one is dropped, for nobody could open what it would save now.
     * Only a whole private key that this key doesn't fit says so.
     */
    @Test
    fun anotherAccountKeyLocksAndABadAnswerDoesNot() {
        val new = SymKey.fromBytes(ByteArray(64) { 2 })
        val whole = EncString.encrypt("private".toByteArray(), new).toString()
        val profile = { store: MemStore -> store.cache!!["profile"] as JsonObject }
        // The same key, wrapped anew; none; and what can't be read.
        for (bad in listOf<String?>("again", null, "", "garbage", "2.a|b|c", whole.dropLast(9), "4.AAAA", "7.AAAA")) {
            val store = MemStore()
            val s = login("alex@example.test", store)
            val pk = if (bad == "again") EncString.encrypt("private".toByteArray(), s.userKey()!!).toString() else bad
            val p = JsonObject(profile(store).filterKeys { !it.equals("privateKey", ignoreCase = true) })
            s.applySync(store.cache!!.with("profile", if (pk == null) p else p.set("privateKey", pk)))
            assertTrue("$bad", s.unlocked)
            assertFalse("$bad", s.takeKeyChanged())
            assertTrue("$bad", s.vault().items.isNotEmpty())
        }

        val store = MemStore()
        val s = login("alex@example.test", store)
        val old = s.userKey()!!
        val changed = store.cache!!.with("profile", profile(store).set("privateKey", whole))
        assertTrue(runCatching { s.applySync(changed) }.exceptionOrNull() is KeyChangedException)
        assertFalse(s.unlocked)
        assertTrue(s.takeKeyChanged())
        assertFalse("said once", s.takeKeyChanged())
        assertTrue(runCatching { s.saveFolder(null, "nothing goes out") }.exceptionOrNull() is LockedException)
        // What the server sent is kept, and the PIN's or the fingerprint's old key opens nothing, also after a restart.
        assertEquals(changed, store.cache)
        val again = Session.resume(store.account!!, Tokens(), store.cache!!, store, "Test phone")
        for (x in listOf(s, again)) {
            assertTrue(runCatching { x.unlockWithKey(old.copy()) }.exceptionOrNull() is KeyChangedException)
            assertFalse(x.unlocked)
        }
        // The new one does, and the same answer again changes nothing.
        s.unlockWithKey(new.copy())
        s.applySync(changed)
        assertTrue(s.unlocked)
        assertFalse(s.takeKeyChanged())
    }

    /** Changed again, or a backup of the server put back: the same rule every time. */
    @Test
    fun aKeyChangedTwiceLocksTwice() {
        val store = MemStore()
        val s = login("alex@example.test", store)
        val old = s.userKey()!!
        val new = SymKey.fromBytes(ByteArray(64) { 3 })
        val profile = store.cache!!["profile"] as JsonObject
        val pk = { k: SymKey -> store.cache!!.with("profile", profile.set("privateKey", EncString.encrypt("private".toByteArray(), k).toString())) }
        assertTrue(runCatching { s.applySync(pk(new)) }.isFailure)
        s.unlockWithKey(new.copy())
        assertTrue(s.unlocked)
        assertTrue(runCatching { s.applySync(pk(old)) }.exceptionOrNull() is KeyChangedException)
        assertFalse(s.unlocked)
    }

    /** An account of its own: these tests leave things on the server. */
    private fun own(name: String = "own-${System.nanoTime()}") = mock.add(MockBitwarden.Account("$name@example.test", PW, Kdf.Pbkdf2(5000))).also(mock::seedDemo)

    /** A save that had the old key in hand when a sync found the new one: long texts, so that the key changes while they are encrypted. */
    @Test
    fun nothingEncryptedWithTheOldKeyIsSentAfterTheNewOneWasFound() {
        val store = MemStore()
        val s = login(own().email, store)
        val old = s.userKey()!!
        val same = store.cache!!
        val changed = same.with("profile", (same["profile"] as JsonObject).set("privateKey", EncString.encrypt("private".toByteArray(), SymKey.fromBytes(ByteArray(64) { 4 })).toString()))
        val long = "words ".repeat(1_000_000)
        val item = s.vault().items.first { it.kind == ItemType.LOGIN && it.orgId == null }
        val send = s.vault().sends.first { it.kind == 0 }
        val new = Send(name = "S", text = long, deletion = "2030-01-01T00:00:00.000Z")
        val saves = listOf<Pair<String, () -> Unit>>(
            "new item" to { s.saveItem(Item.new(ItemType.NOTE).copy(name = "N", notes = long), emptyList(), Draft()) },
            "item" to { s.saveItem(item.copy(notes = long), emptyList()) },
            "new folder" to { s.saveFolder(null, long, Draft()) },
            "folder" to { s.saveFolder(s.vault().folders.first().id, long) },
            "attachment" to { s.uploadAttachment(item.id, "a.txt", ByteArray(20_000_000)) },
            "new Send" to { s.saveSend(new, null, null, Draft()) },
            "Send" to { s.saveSend(send.copy(text = long), null, "") },
            "file Send" to { s.saveSend(new.copy(kind = 1, text = ""), "a.txt" to ByteArray(20_000_000), null) },
        )
        for ((what, save) in saves) {
            var refused = false
            for (n in 1..40) {
                s.applySync(same)
                s.unlockWithKey(old.copy())
                val sent = java.util.concurrent.atomic.AtomicInteger()
                mock.before = { sent.incrementAndGet() }
                var end: Throwable? = null
                val saving = Thread { end = runCatching(save).exceptionOrNull() }.apply { start() }
                Thread.sleep(n % 20L)
                val before = sent.get()
                assertTrue(runCatching { s.applySync(changed) }.exceptionOrNull() is KeyChangedException)
                saving.join()
                mock.before = null
                // (Too early: it found no key any more. Too late: it was on its way already.)
                if (before > 0) continue
                assertTrue("$what: $end", end is KeyChangedException || end is LockedException)
                assertEquals(what, 0, sent.get())
                refused = end is KeyChangedException
                if (refused) break
            }
            assertTrue("$what never had the old key in hand", refused)
        }
    }

    /** An ordinary sync, a lock and unlocking again don't stop a save. */
    @Test
    fun anOrdinarySyncOrLockStopsNoSave() {
        val store = MemStore()
        val s = login(own().email, store)
        val old = s.userKey()!!
        val since = s.keyCount()
        s.applySync(store.cache!!)
        s.lock()
        s.applySync(store.cache!!)
        s.unlockWithKey(old.copy())
        s.sameKey(since)
    }

    /** The key changes between the entry and its file: the file isn't sent, and the entry goes again. */
    @Test
    fun aFileWhoseEntryHasTheOldKeyIsTakenBack() {
        val a = own("file")
        for (what in listOf("attachment", "file Send")) {
            val store = MemStore()
            val s = login(a.email, store)
            val item = s.vault().items.first { it.kind == ItemType.LOGIN && it.orgId == null }
            val same = store.cache!!
            val changed = same.with("profile", (same["profile"] as JsonObject).set("privateKey", EncString.encrypt("private".toByteArray(), SymKey.fromBytes(ByteArray(64) { 4 })).toString()))
            val files = a.files.size
            val sends = a.sends.size
            mock.before = { if (it.endsWith("/v2")) runCatching { s.applySync(changed) } }
            val end = runCatching {
                if (what == "attachment") s.uploadAttachment(item.id, "a.txt", ByteArray(500))
                else s.saveSend(Send(name = "S", kind = 1, deletion = "2030-01-01T00:00:00.000Z"), "a.txt" to ByteArray(500), null)
            }.exceptionOrNull()
            mock.before = null
            assertTrue("$what: $end", end is KeyChangedException)
            assertEquals(what, files, a.files.size)
            assertEquals(what, sends, a.sends.size)
            assertEquals(what, item.attachments.size, a.ciphers[item.id].arr("attachments").size)
        }
    }
}
