package com.vknxworks.vaultctrl.data.settings

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * A DataStore file with settings, for which "can't be read" is never "nothing there". Shared by the Ctrl apps: only the
 * package differs.
 *
 * While the file can't be read:
 * - [dataOrCautious] gives [cautious]: the defaults, with everything that protects the user ON ("Hide in screenshots",
 *   "Confirm changes", ...) and everything that deletes by itself off. [data] waits instead;
 * - nothing is written: [edit] throws [SettingsUnreadableException], an IOException;
 * - [notice] is true once per start, and again when a change was refused: the app then asks "Try again" ([tryAgain]) or
 *   "Start over" ([startOver]). Only show that while the app is unlocked. Starting over is the user's own choice; the
 *   file is set aside then, and stays until [wipe].
 *
 * An empty file counts as damaged: what is saved here is never empty (see [MARK]). A version before this one could leave an
 * empty file by clearing all settings, for a reset; that is asked about once too.
 *
 * What the app has to look after:
 * - [data] may wait for ever: never in runBlocking, a receiver, a worker or before the first screen;
 * - whether there is an app lock comes from its LockVault only, never from a setting in [cautious], and "ask for the PIN"
 *   doesn't go there either: without a PIN nobody would get in;
 * - accounts or servers in the same file: [cautious] looks like "signed out", so look at [unreadable] before the sign-in
 *   page is shown or anything is cleaned up;
 * - [unreadable] turns false just before the real settings arrive. Whoever acts on "these are the user's own" (cancels a job,
 *   connects, fills a field) looks at the settings themselves: `dataOrCautious.first() !== cautious`;
 * - a change starts from what [edit] hands over, never from the settings on the screen: those may be the cautious ones.
 *
 * A file that is gone altogether is a first start: that can't be told apart here. [MARK] is one of the keys, for whoever
 * lists all of them.
 *
 * Nothing else may read or write [store]. An export of the settings has to look at [unreadable] first.
 */
class SafePrefs(
    private val store: DataStore<Preferences>,
    /** The file of [store]: `files/datastore/<name>.preferences_pb`. */
    private val file: File,
    /**
     * For an app that keeps a text of its own in the file (JSON): whether it can be used. If not, the file can't be read.
     * True when that text isn't there: that is how it starts. Asked at every read, so quick, and it doesn't throw.
     */
    private val usable: (Preferences) -> Boolean = { true },
    /** What counts while the file can't be read, on top of the defaults. */
    protect: (MutablePreferences) -> Unit,
) {
    /** Also the first value for whatever shows settings before they are read: a read that fails takes a moment. */
    val cautious: Preferences = mutablePreferencesOf().also(protect).toPreferences()

    private val _unreadable = MutableStateFlow(false)
    val unreadable: StateFlow<Boolean> = _unreadable.asStateFlow()

    private val _notice = MutableStateFlow(false)
    val notice: StateFlow<Boolean> = _notice.asStateFlow()

    private val tries = MutableStateFlow(0)
    private val changing = Mutex()

    /** What [store] gives comes from a file that held something, or from this class. */
    @Volatile private var wasRead = false

    /** The settings. While they can't be read, whoever wants them waits. */
    val data: Flow<Preferences> = read(null)

    /** The settings, or [cautious] while they can't be read; the real ones follow by themselves. */
    val dataOrCautious: Flow<Preferences> = read(cautious)

    private fun read(meanwhile: Preferences?): Flow<Preferences> = flow {
        var again = false
        var late = 0
        // Taken before each read, so that a "Try again" during a read that fails isn't missed.
        var seen = 0
        emitAll(
            flow {
                failWhenEmpty()
                emitAll(store.data.onEach(::failWhenUnusable))
            }.onStart { seen = tries.value }.onEach {
                again = false
                late = 0
                good()
            }.retryWhen { e, _ ->
                if (e !is IOException) return@retryWhen false
                // Once more by itself: a read can fail for a moment.
                if (!again) {
                    again = true
                    delay(150)
                    return@retryWhen true
                }
                // Another reader has them by now, so DataStore does too: this one was only late.
                if (wasRead && late++ < 20) {
                    delay(150)
                    return@retryWhen true
                }
                bad()
                if (meanwhile != null) emit(meanwhile)
                combine(tries, _unreadable) { n, bad -> n != seen || !bad }.first { it }
                true
            },
        )
    }

    private fun failWhenEmpty() {
        if (!wasRead && file.exists() && file.length() == 0L) throw CorruptionException("${file.name} is empty")
    }

    private fun failWhenUnusable(saved: Preferences) {
        if (!usable(saved)) throw CorruptionException("what is in ${file.name} can't be used")
    }

    private fun good() {
        wasRead = true
        _unreadable.value = false
        _notice.value = false
    }

    private fun bad() {
        // The first one to find out says so.
        if (_unreadable.compareAndSet(expect = false, update = true)) _notice.value = true
    }

    /** Changes the settings. Throws an IOException, with nothing changed, when that isn't possible. */
    suspend fun edit(change: suspend (MutablePreferences) -> Unit) = changing.withLock {
        try {
            withContext(Dispatchers.IO) { failWhenEmpty() }
            // Reads first when nothing did yet, and leaves a file that can't be read as it is.
            store.edit {
                failWhenUnusable(it)
                change(it)
                // Never saves what it would refuse to read; not a file that can't be read, so nothing to ask.
                if (!usable(it)) throw IOException("what would be in ${file.name} can't be used")
                if (it.asMap().isEmpty()) it[MARK] = 1
            }
            good()
        } catch (e: CorruptionException) {
            bad()
            _notice.value = true
            throw SettingsUnreadableException(e)
        }
    }

    /** "Not now": the settings stay as they are, and [cautious] counts. */
    fun dismissNotice() {
        _notice.value = false
    }

    /** "Try again". True when the settings are there. */
    suspend fun tryAgain(): Boolean {
        val good = canRead()
        if (good) good()
        tries.update { it + 1 }
        return good
    }

    private suspend fun canRead(): Boolean = withContext(Dispatchers.IO) {
        try {
            failWhenEmpty()
            failWhenUnusable(store.data.first())
            true
        } catch (e: IOException) {
            false
        }
    }

    /**
     * "Start over", the user's own choice: the file is set aside and the settings start with their defaults. When it can be
     * read after all, it is used instead. Throws an IOException, with nothing changed, when it can't be set aside.
     */
    suspend fun startOver() = changing.withLock {
        if (!tryAgain()) {
            // Good settings are never set aside, also when a reader found them just now.
            if (wasRead) throw IOException("${file.name} was read")
            withContext(Dispatchers.IO) { if (opens()) emptyWithCopy() else if (file.exists() && !file.renameTo(aside())) throw IOException("can't put ${file.name} aside") }
            if (!tryAgain()) throw IOException("no new ${file.name}")
        }
    }

    /** The file itself can be read, only what is in it is no use: DataStore has it in memory then, so moving it isn't enough. */
    private suspend fun opens(): Boolean = try {
        failWhenEmpty()
        file.exists() && !usable(store.data.first())
    } catch (e: IOException) {
        false
    }

    /** Sets a copy aside, and only then takes the settings away. */
    private suspend fun emptyWithCopy() {
        val copy = aside()
        try {
            file.copyTo(copy)
            FileOutputStream(copy, true).use { it.fd.sync() }
            store.edit {
                it.clear()
                it[MARK] = 1
            }
        } catch (e: IOException) {
            copy.delete()
            throw e
        }
    }

    /**
     * Everything goes, for "Forgot PIN?" and the like, also what was set aside. Throws an IOException when something is left.
     * Cut off halfway, what was set aside may be there still: a reset that goes on at the next start calls this again.
     */
    suspend fun wipe() {
        startOver()
        edit { it.clear() }
        withContext(Dispatchers.IO) { asides().forEach { if (!it.delete()) throw IOException("can't delete ${it.name}") } }
    }

    private fun aside(): File {
        val name = file.name + ASIDE + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        return generateSequence(1) { it + 1 }.map { File(file.parentFile, if (it == 1) name else "$name-$it") }.first { !it.exists() }
    }

    private fun asides(): List<File> = file.parentFile?.listFiles { f -> f.name.startsWith(file.name + ASIDE) }.orEmpty().toList()

    private companion object {
        const val ASIDE = ".unreadable-"

        /** There when nothing else is: DataStore writes "no settings" as an empty file, which looks like a damaged one. */
        val MARK = intPreferencesKey("nothing_else_saved")
    }
}

/** The settings can't be read, so a change to them isn't saved either. */
class SettingsUnreadableException(cause: Throwable) : IOException("The settings can't be read", cause)
