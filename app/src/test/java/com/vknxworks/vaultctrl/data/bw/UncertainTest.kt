package com.vknxworks.vaultctrl.data.bw

import com.vknxworks.vaultctrl.mock.MockBitwarden
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Changes whose answer doesn't come or doesn't fit, against [MockBitwarden]: nothing looks done that isn't, and nothing is done twice. */
class UncertainTest {
    private lateinit var mock: MockBitwarden
    private lateinit var s: Session

    @Before
    fun up() {
        mock = MockBitwarden().start()
        mock.seedDemo(mock.add(MockBitwarden.Account("alex@example.test", SessionMockTest.PW, Kdf.Pbkdf2(5000))))
        val p = Pending.start("self", mock.base, "d", "Test phone", "alex@example.test", SessionMockTest.PW)
        s = Session.fromLogin(p, (p.login() as Login.Ok).ok, SessionMockTest.MemStore()).also { it.sync() }
    }

    @After
    fun down() = mock.stop()

    private fun item(name: String) = s.vault().items.first { it.name == name }
    private fun new(name: String) = Item.new(ItemType.LOGIN).copy(name = name, login = LoginData(username = "alex", password = "made-up", uris = listOf(Uri("https://example.test"))))
    private fun text(name: String) = Send(name = name, text = "hello", deletion = "2030-01-01T00:00:00.000Z")

    /** Every kind of change, and whether the vault shows it as done. */
    private fun changes(): List<Triple<String, () -> Unit, () -> Boolean>> {
        val mail = item("Example mail")
        val folder = s.vault().folders.single()
        val send = s.vault().sends.single()
        return listOf(
            Triple("new item", { s.saveItem(new("New one"), emptyList()) }, { s.vault().items.any { it.name == "New one" } }),
            Triple("edit", { s.saveItem(item("Router admin").copy(name = "Renamed"), emptyList()) }, { s.vault().items.any { it.name == "Renamed" } }),
            Triple("new folder", { s.saveFolder(null, "Shop") }, { s.vault().folders.any { it.name == "Shop" } }),
            Triple("rename folder", { s.saveFolder(folder.id, "Office") }, { s.vault().folders.any { it.name == "Office" } }),
            Triple("delete folder", { s.deleteFolder(folder.id) }, { s.vault().folders.none { it.id == folder.id } }),
            Triple("new Send", { s.saveSend(text("Note"), null, null) }, { s.vault().sends.any { it.name == "Note" } }),
            Triple("delete Send", { s.deleteSend(send.id) }, { s.vault().sends.none { it.id == send.id } }),
            Triple("trash", { s.trash(mail.id) }, { item("Example mail").deleted != null }),
            Triple("restore", { s.restore(mail.id) }, { item("Example mail").deleted == null }),
            Triple("delete forever", { s.deleteForever(mail.id) }, { s.vault().items.none { it.id == mail.id } }),
        )
    }

    private fun sent(before: Int) = mock.log.drop(before).filter { !it.startsWith("GET") && it.contains("/api/") }

    @Test
    fun aWebPageIsNeverDone() {
        for ((name, act, done) in changes()) {
            if (name == "restore") { mock.trouble = null; s.trash(item("Example mail").id) }
            val was = done()
            mock.trouble = "page"
            val n = mock.log.size
            val e = runCatching { act() }.exceptionOrNull()
            assertTrue("$name: $e", e is UncertainException && e.why == UncertainException.Why.PAGE && e.synced)
            assertEquals(name, was, done())
            assertEquals(name, 1, sent(n).size)
        }
    }

    @Test
    fun nothingDoneAndNoAnswerSaysSo() {
        for ((name, act, done) in changes()) {
            if (name == "restore") { mock.trouble = null; s.trash(item("Example mail").id) }
            mock.trouble = "lost"
            val n = mock.log.size
            val e = runCatching { act() }.exceptionOrNull()
            assertTrue("$name: $e", e is UncertainException && e.why == UncertainException.Why.NO_ANSWER && e.synced)
            assertFalse(name, done())
            assertEquals(name, 1, sent(n).size)
        }
    }

    @Test
    fun doneWithoutAnAnswerIsSeenAfterASync() {
        for (t in listOf("hang", "gateway")) {
            down(); up()
            for ((name, act, done) in changes()) {
                mock.trouble = t
                val n = mock.log.size
                act()
                assertTrue("$t $name", done())
                assertEquals("$t $name", 1, sent(n).size)
            }
        }
    }

    @Test
    fun noOtherChangeBeforeASyncWorks() {
        mock.trouble = "lost"
        mock.troubleSync = true
        val e = runCatching { s.saveItem(new("New one"), emptyList()) }.exceptionOrNull()
        assertTrue("$e", e is UncertainException && !e.synced)
        mock.trouble = null
        val n = mock.log.size
        assertTrue(runCatching { s.saveItem(new("New one"), emptyList()) }.isFailure)
        assertEquals("nothing sent", emptyList<String>(), sent(n))
        mock.troubleSync = false
        s.saveItem(new("New one"), emptyList())
        assertEquals(1, s.vault().items.count { it.name == "New one" })
    }

    /** The first save arrived without an answer and the sync failed as well: the second save goes to the same item. */
    @Test
    fun aSaveThatArrivedAfterAllIsNotMadeTwice() {
        val makes = listOf<Pair<() -> Unit, () -> Int>>(
            { s.saveItem(new("New one"), emptyList()); Unit } to { s.vault().items.count { it.name == "New one" } },
            { s.saveFolder(null, "Shop") } to { s.vault().folders.count { it.name == "Shop" } },
            { s.saveSend(text("Note"), null, null); Unit } to { s.vault().sends.count { it.name == "Note" } },
        )
        for ((make, count) in makes) {
            mock.trouble = "hang"
            mock.troubleSync = true
            assertTrue(runCatching { make() }.exceptionOrNull() is UncertainException)
            mock.trouble = null
            mock.troubleSync = false
            make()
            s.sync()
            assertEquals(1, count())
        }
    }

    /** A folder made in between doesn't make VaultCtrl forget the item that had no answer. */
    @Test
    fun anotherKindOfChangeInBetweenForgetsNothing() {
        mock.trouble = "hang"
        mock.troubleSync = true
        assertTrue(runCatching { s.saveItem(new("New one"), emptyList()) }.exceptionOrNull() is UncertainException)
        assertTrue(runCatching { s.saveFolder(null, "Shop") }.isFailure)
        mock.trouble = null
        mock.troubleSync = false
        s.saveFolder(null, "Shop")
        s.saveItem(new("New one"), emptyList())
        assertEquals(1, s.vault().items.count { it.name == "New one" })
        assertEquals(1, s.vault().folders.count { it.name == "Shop" })
    }

    /** No empty attachment or Send stays when the file itself doesn't arrive. */
    @Test
    fun aFileThatDoesNotArriveLeavesNothingBehind() {
        val item = item("Router admin").id
        mock.trouble = "upload"
        for (act in listOf<() -> Unit>(
            { s.uploadAttachment(item, "a.txt", ByteArray(9)) },
            { s.saveSend(Send(kind = 1, name = "File", deletion = "2030-01-01T00:00:00.000Z"), "a.txt" to ByteArray(9), null) },
        )) {
            val e = runCatching { act() }.exceptionOrNull()
            assertTrue("$e", e is ApiException && e !is UncertainException)
        }
        s.sync()
        assertEquals(0, s.vault().items.first { it.id == item }.attachments.size)
        assertTrue(s.vault().sends.none { it.name == "File" })
    }
}
