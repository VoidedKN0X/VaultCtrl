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

    /** A login page in front of the server answers a change with a redirect: it isn't followed, and nothing counts as done. */
    @Test
    fun aRedirectIsNeverFollowedOrDone() {
        for (code in listOf(301, 302, 303, 307, 308)) {
            down(); up()
            for ((name, act, done) in changes()) {
                if (name == "restore") { mock.trouble = null; s.trash(item("Example mail").id) }
                val was = done()
                mock.trouble = "redirect$code"
                val n = mock.log.size
                assertTrue("$code $name", runCatching { act() }.isFailure)
                assertEquals("$code $name", was, done())
                assertEquals("$code $name", 1, sent(n).size)
                assertEquals("$code $name", emptyList<String>(), mock.log.drop(n).filter { it.startsWith("GET") })
            }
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

    private fun note(name: String, text: String) = Item.new(ItemType.NOTE).copy(name = name, notes = text)

    /** Done, no answer, and the sync fails too: it isn't known. */
    private fun unknown(act: () -> Unit) {
        mock.trouble = "hang"
        mock.troubleSync = true
        val e = runCatching { act() }.exceptionOrNull()
        assertTrue("$e", e is UncertainException && !e.synced)
        mock.trouble = null
        mock.troubleSync = false
    }

    /** The same editor again: one entry, with the newest text. */
    @Test
    fun theSameEditorAgainMakesOne() {
        val d = Draft()
        unknown { s.saveItem(note("Router", "first"), emptyList(), d) }
        unknown { s.saveItem(note("Router", "second"), emptyList(), d) }
        s.saveItem(note("Router in the hut", "third"), emptyList(), d)
        s.sync()
        assertEquals(listOf("Router in the hut" to "third"), s.vault().items.filter { it.kind == ItemType.NOTE && it.name.startsWith("Router") }.map { it.name to it.notes })
        assertTrue(d.isEmpty())

        val f = Draft()
        unknown { s.saveFolder(null, "Shop", f) }
        s.saveFolder(null, "Shops", f)
        assertEquals(listOf("Shops"), s.vault().folders.map { it.name }.filter { it.startsWith("Shop") })

        val t = Draft()
        unknown { s.saveSend(text("Note"), null, "pw", t) }
        val r = s.saveSend(text("Note").copy(text = "newest"), null, "", t)
        s.sync()
        val n = s.vault().sends.single { it.name == "Note" }
        assertEquals("newest", n.text)
        assertFalse(n.hasPassword)
        assertEquals(n.id, r.id)
    }

    /** What was typed before stays in the item's password history. */
    @Test
    fun theSameEditorAgainKeepsTheEarlierPassword() {
        val d = Draft()
        unknown { s.saveItem(new("New one"), emptyList(), d) }
        val i = s.saveItem(new("New one").copy(login = LoginData(username = "alex", password = "made-up-2")), emptyList(), d)
        assertEquals("made-up-2", i.login.password)
        assertEquals(listOf("made-up"), i.history.map { it.password })
    }

    /** Two notes called the same, the first one's answer lost, then found or not: both stay. */
    @Test
    fun anotherEditorNeverTakesOverTheSameName() {
        mock.trouble = "hang"
        s.saveItem(note("Wi-Fi", "home"), emptyList(), Draft())
        mock.trouble = null
        s.saveItem(note("Wi-Fi", "work"), emptyList(), Draft())
        // Left while it wasn't known, and started anew.
        unknown { s.saveItem(note("Wi-Fi", "cabin"), emptyList(), Draft()) }
        s.saveItem(note("Wi-Fi", "boat"), emptyList(), Draft())
        s.sync()
        assertEquals(setOf("home", "work", "cabin", "boat"), s.vault().items.filter { it.name == "Wi-Fi" }.map { it.notes }.toSet())

        unknown { s.saveSend(text("Note").copy(text = "one"), null, null, Draft()) }
        s.saveSend(text("Note").copy(text = "two"), null, null, Draft())
        assertEquals(setOf("one", "two"), s.vault().sends.filter { it.name == "Note" }.map { it.text }.toSet())
    }

    /** The item was changed somewhere else since: it isn't ours to write over any more. */
    @Test
    fun anItemChangedElsewhereIsNotTakenOver() {
        val d = Draft()
        unknown { s.saveItem(note("Wi-Fi", "mine"), emptyList(), d) }
        s.sync()
        s.saveItem(s.vault().items.single { it.name == "Wi-Fi" }.copy(notes = "changed elsewhere"), emptyList())
        s.saveItem(note("Wi-Fi", "mine again"), emptyList(), d)
        assertEquals(setOf("changed elsewhere", "mine again"), s.vault().items.filter { it.name == "Wi-Fi" }.map { it.notes }.toSet())
    }

    /** What was put in the trash meanwhile stays there; the save makes a new item you can see. */
    @Test
    fun anItemInTheTrashIsNotTakenOver() {
        val d = Draft()
        unknown { s.saveItem(note("Hut", "first"), emptyList(), d) }
        s.sync()
        s.trash(s.vault().items.single { it.name == "Hut" }.id)
        val i = s.saveItem(note("Hut", "second"), emptyList(), d)
        assertEquals(null, i.deleted)
        assertEquals(2, s.vault().items.count { it.name == "Hut" })
    }

    /** A new thing answered with 200 and nothing usable isn't "saved" either. */
    @Test
    fun anAnswerWithoutTheItemIsNotSaved() {
        for (body in listOf("{}", "", "[]", "{\"id\":\"\"}", "{\"id\":\"x\"}")) {
            mock.trouble = "odd"
            mock.odd = body
            for (act in listOf<() -> Unit>({ s.saveItem(new("New one"), emptyList(), Draft()) }, { s.saveFolder(null, "Shop", Draft()) }, { s.saveSend(text("Note"), null, null, Draft()) })) {
                val e = runCatching { act() }.exceptionOrNull()
                assertTrue("$body: $e", e is UncertainException && e.why == UncertainException.Why.OTHER)
            }
        }
        assertTrue(s.vault().items.none { it.name == "New one" })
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
