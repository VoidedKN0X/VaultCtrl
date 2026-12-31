package com.vknxworks.vaultctrl.data.bw

import com.vknxworks.vaultctrl.mock.MockBitwarden
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

/** Locking overwrites the keys, at any moment of a save: what reaches the server is encrypted with the account's key or isn't sent. */
class LockWhileSavingTest {
    private lateinit var mock: MockBitwarden
    private lateinit var account: MockBitwarden.Account
    private lateinit var s: Session

    @Before
    fun up() {
        mock = MockBitwarden().start()
        account = mock.add(MockBitwarden.Account("alex@example.test", SessionMockTest.PW, Kdf.Pbkdf2(5000)))
        val p = Pending.start("self", mock.base, "d", "Test phone", "alex@example.test", SessionMockTest.PW)
        s = Session.fromLogin(p, (p.login() as Login.Ok).ok, SessionMockTest.MemStore()).also { it.sync() }
    }

    @After
    fun down() = mock.stop()

    @Test
    fun nothingIsEncryptedWithAnOverwrittenKey() {
        val user = s.userKey()!!
        val stop = AtomicBoolean()
        val locking = Thread { while (!stop.get()) { s.lock(); Thread.sleep(0, 50_000); s.unlockWithKey(user.copy()); Thread.sleep(0, 300_000) } }.apply { start() }
        val until = System.nanoTime() + 8_000_000_000
        var sent = 0
        try {
            var n = 0
            while (System.nanoTime() < until) {
                n++
                runCatching { s.saveItem(Item.new(ItemType.NOTE).copy(name = "Note $n", notes = "words"), emptyList()) }.onSuccess { sent++ }
                runCatching { s.saveFolder(null, "Folder $n") }
                runCatching { s.saveSend(Send(name = "Send $n", text = "words", deletion = "2030-01-01T00:00:00.000Z"), null, null) }
                runCatching { s.userKey()?.let { assertTrue(it.toBytes().contentEquals(user.toBytes())); it.wipe() } }.onFailure { if (it is AssertionError) throw it }
            }
        } finally {
            stop.set(true)
            locking.join()
        }
        assertTrue("$sent saved", sent > 20)
        s.unlockWithKey(user.copy())
        val p = Pending.start("self", mock.base, "e", "Other phone", "alex@example.test", SessionMockTest.PW)
        val other = Session.fromLogin(p, (p.login() as Login.Ok).ok, SessionMockTest.MemStore()).also { it.sync() }.vault()
        assertTrue(other.items.size >= sent)
        assertEquals("items", emptyList<String>(), other.items.filter { it.broken || !it.name.startsWith("Note ") }.map { it.id })
        assertEquals("folders", emptyList<String>(), other.folders.filter { !it.name.startsWith("Folder ") }.map { it.id })
        assertEquals("sends", emptyList<String>(), other.sends.filter { it.broken || it.text != "words" }.map { it.id })
    }
}
