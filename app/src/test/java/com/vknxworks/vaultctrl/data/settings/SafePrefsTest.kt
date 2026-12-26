package com.vknxworks.vaultctrl.data.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafePrefsTest {
    private val dir: File = Files.createTempDirectory("prefs").toFile()
    private val file = File(dir, "app.preferences_pb")
    private val theme = stringPreferencesKey("theme")
    private val hide = booleanPreferencesKey("hide_screenshots")

    @After fun clean() { dir.deleteRecursively() }

    /** The good file is there again, in one step as DataStore does it: a reader never finds it half written. */
    private fun back(whole: ByteArray) {
        val tmp = File(dir, "back").apply { writeBytes(whole) }
        assertTrue(tmp.renameTo(file))
    }

    private fun asides() = dir.list()!!.filter { "unreadable" in it }.sorted()

    /** One start of the app. */
    private fun start(block: suspend CoroutineScope.(SafePrefs) -> Unit) = runBlocking {
        val job = Job()
        val scope = CoroutineScope(Dispatchers.IO + job)
        try {
            withTimeout(20_000) { scope.block(SafePrefs(PreferenceDataStoreFactory.create(scope = scope) { file }, file, { p -> p[theme] != "{half" }) { it[hide] = true }) }
        } finally {
            job.cancelAndJoin()
        }
    }

    private suspend fun refused(block: suspend () -> Unit) =
        assertTrue(runCatching { block() }.exceptionOrNull() is SettingsUnreadableException)

    /** Good settings, then each way of being damaged, and a start of the app with that. */
    private fun damaged(block: suspend CoroutineScope.(SafePrefs, whole: ByteArray, bad: ByteArray) -> Unit) {
        for (damage in listOf<(ByteArray) -> ByteArray>({ it.copyOf(it.size - 3) }, { ByteArray(0) }, { ByteArray(it.size) { -1 } })) {
            dir.listFiles()!!.forEach { it.delete() }
            start { it.edit { p -> p[theme] = "MINE"; p[hide] = false } }
            val whole = file.readBytes()
            val bad = damage(whole).also(file::writeBytes)
            start { s -> block(s, whole, bad) }
        }
    }

    @Test fun aFirstStartHasTheDefaultsAndSaysNothing() = start { s ->
        assertEquals(emptyMap<Preferences.Key<*>, Any>(), s.dataOrCautious.first().asMap())
        assertFalse(s.unreadable.value || s.notice.value)
        s.edit { it[theme] = "DARK" }
        assertEquals("DARK", s.data.first()[theme])
    }

    @Test fun whileUnreadableWhatProtectsIsOnAndNothingIsWritten() = damaged { s, _, bad ->
        val now = s.dataOrCautious.first()
        assertEquals(true, now[hide])
        assertNull(now[theme])
        assertTrue(s.unreadable.value && s.notice.value)
        val waits = async { s.data.first() }
        s.dismissNotice()
        // Another reader doesn't bring the question back; a change that is refused does.
        s.dataOrCautious.first()
        assertFalse(s.notice.value)
        refused { s.edit { it[theme] = "DARK" } }
        assertTrue(s.notice.value)
        assertFalse(waits.isCompleted)
        assertFalse(s.tryAgain())
        assertTrue(s.unreadable.value)
        assertArrayEquals(bad, file.readBytes())
        assertEquals(emptyList<String>(), asides())
        waits.cancel()
    }

    @Test fun aChangeBeforeAnyReadIsRefusedToo() = damaged { s, _, bad ->
        refused { s.edit { it[theme] = "DARK" } }
        assertTrue(s.unreadable.value && s.notice.value)
        assertArrayEquals(bad, file.readBytes())
    }

    @Test fun theSettingsComeBackByThemselvesForEveryReader() = damaged { s, whole, _ ->
        val shown = s.dataOrCautious.stateIn(this)
        assertEquals(true, shown.value[hide])
        val waits = async { s.data.first() }
        back(whole)
        assertTrue(s.tryAgain())
        assertEquals("MINE", shown.first { it[hide] == false }[theme])
        assertEquals("MINE", waits.await()[theme])
        assertFalse(s.unreadable.value || s.notice.value)
        s.edit { it[theme] = "DARK" }
        assertEquals("DARK", shown.first { it[theme] == "DARK" }[theme])
    }

    @Test fun startingOverKeepsTheFile() = damaged { s, _, bad ->
        val shown = s.dataOrCautious.stateIn(this)
        s.startOver()
        assertNull(shown.first { it[hide] == null }[theme])
        assertFalse(s.unreadable.value || s.notice.value)
        assertArrayEquals(bad, File(dir, asides().single()).readBytes())
        s.edit { it[theme] = "NEW" }
        assertEquals("NEW", s.data.first()[theme])
        s.wipe()
        assertEquals(emptyList<String>(), asides())
        assertNull(s.data.first()[theme])
    }

    @Test fun startingOverNeverSetsGoodSettingsAside() = damaged { s, whole, _ ->
        s.dataOrCautious.first()
        back(whole)
        s.startOver()
        assertEquals("MINE", s.data.first()[theme])
        assertEquals(emptyList<String>(), asides())
    }

    /** Many readers and many tries at once: nobody is left waiting once the settings are good. */
    @Test fun noReaderIsLeftBehind() = repeat(10) { round ->
        damaged { s, whole, _ ->
            val readers = List(20) { n -> async { delay(n * 17L); s.data.first()[theme] } }
            delay(round * 40L)
            // In one step: a file that is just being written would be read as an empty one.
            File(dir, "whole").run { writeBytes(whole); check(renameTo(file)) }
            s.tryAgain()
            assertEquals(List(20) { "MINE" }, readers.map { it.await() })
            assertFalse(s.unreadable.value || s.notice.value)
        }
    }

    /** The file opens, but the text the app keeps in it doesn't. */
    private fun unusable(block: suspend CoroutineScope.(SafePrefs, bad: ByteArray) -> Unit) {
        dir.listFiles()!!.forEach { it.delete() }
        runBlocking {
            val job = Job()
            PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }.edit { it[theme] = "{half"; it[hide] = false }
            job.cancelAndJoin()
        }
        start { s -> block(s, file.readBytes()) }
    }

    @Test fun whatCannotBeUsedIsUnreadableToo() = unusable { s, bad ->
        val now = s.dataOrCautious.first()
        assertEquals(true, now[hide])
        assertNull(now[theme])
        assertTrue(s.unreadable.value && s.notice.value)
        refused { s.edit { it[theme] = "DARK" } }
        assertFalse(s.tryAgain())
        assertArrayEquals(bad, file.readBytes())
        assertEquals(emptyList<String>(), asides())
    }

    @Test fun whatCannotBeUsedIsKeptWhenStartingOver() {
        unusable { s, bad ->
            val shown = s.dataOrCautious.stateIn(this)
            s.startOver()
            assertFalse(s.unreadable.value)
            assertArrayEquals(bad, File(dir, asides().single()).readBytes())
            withTimeout(5_000) { shown.first { it[hide] == null } }
            s.edit { it[theme] = "DARK" }
        }
        start { s ->
            assertEquals("DARK", s.data.first()[theme])
            assertNull(s.data.first()[hide])
            s.wipe()
            assertEquals(emptyList<String>(), asides())
        }
    }

    @Test fun whatCannotBeUsedStaysWhenItCannotBeSetAside() = unusable { s, bad ->
        s.dataOrCautious.first()
        dir.setWritable(false)
        try {
            assertTrue(runCatching { s.startOver() }.exceptionOrNull() is IOException)
        } finally {
            dir.setWritable(true)
        }
        assertArrayEquals(bad, file.readBytes())
        assertTrue(s.unreadable.value)
        assertEquals(emptyList<String>(), asides())
    }

    @Test fun whatCouldNotBeUsedIsNotSaved() = start { s ->
        s.edit { it[theme] = "DARK" }
        val e = runCatching { s.edit { it[theme] = "{half" } }.exceptionOrNull()
        assertTrue(e is IOException && e !is SettingsUnreadableException)
        assertEquals("DARK", s.data.first()[theme])
        assertFalse(s.unreadable.value || s.notice.value)
    }

    @Test fun aSecondDamagedFileGetsANameOfItsOwn() {
        for (n in 1..2) {
            file.writeBytes(byteArrayOf(-1, n.toByte()))
            start { s -> s.dataOrCautious.first(); s.startOver() }
        }
        assertEquals(setOf(1, 2), asides().map { File(dir, it).readBytes()[1].toInt() }.toSet())
    }

    @Test fun noSettingsLeftIsNotDamaged() {
        start { s -> s.edit { it[theme] = "MINE" }; s.edit { it.remove(theme) } }
        start { s -> assertNull(s.dataOrCautious.first()[theme]); assertFalse(s.unreadable.value) }
        start { s -> s.edit { it[theme] = "MINE" }; s.wipe() }
        start { s -> assertNull(s.dataOrCautious.first()[theme]); assertFalse(s.unreadable.value) }
    }

    @Test fun aChangeThatFailsForAnotherReasonSaysNothingAboutTheSettings() = start { s ->
        assertTrue(runCatching { s.edit { throw IOException("full") } }.exceptionOrNull() !is SettingsUnreadableException)
        assertFalse(s.unreadable.value || s.notice.value)
    }
}
