package com.vknxworks.vaultctrl.data

import com.vknxworks.vaultctrl.data.crypto.DataKeyStore
import com.vknxworks.vaultctrl.data.crypto.SealedFile
import com.vknxworks.vaultctrl.data.crypto.openSealed
import java.io.File
import java.io.IOException

/** Why a file that is there can't be opened. None of these ever means "empty". */
enum class Trouble {
    /** The phone's secure storage (or the disk) doesn't answer right now. */
    BUSY,
    /** Its key is there no more. It is still tried again: that can't be told for certain. */
    LOST,
    /** The key works, and this file doesn't open with it. */
    DAMAGED,
}

/** What reading a file gave. */
sealed interface Reading {
    data object Absent : Reading
    class Open(val plain: ByteArray) : Reading
    class Shut(val why: Trouble) : Reading
}

/**
 * The sealed files in [dir], each written in one step. A file that can't be opened is never written over and never
 * deleted: it moves aside under a name of its own (`<name>.unreadable-<time>`), and nothing at all is written while the
 * phone's secure storage doesn't answer. Nothing is ever written unencrypted, and a plain file is never read.
 */
class VaultFiles(private val dir: File, private val keyDir: File, private val keys: DataKeyStore) {
    fun file(name: String) = File(dir, name)

    /** [check] says whether what came out makes sense; if not, the file counts as damaged. */
    @Synchronized
    fun read(name: String, check: (ByteArray) -> Boolean = { true }): Reading {
        val f = file(name)
        if (!f.exists()) return Reading.Absent
        val bytes = try {
            f.readBytes()
        } catch (e: IOException) {
            return Reading.Shut(Trouble.BUSY)
        }
        if (!SealedFile.isSealed(bytes)) return Reading.Shut(Trouble.DAMAGED)
        keys.openSealed(bytes)?.let { plain ->
            if (check(plain)) return Reading.Open(plain)
            plain.fill(0)
            return Reading.Shut(Trouble.DAMAGED)
        }
        return Reading.Shut(
            when (keys.state) {
                DataKeyStore.State.BUSY -> Trouble.BUSY
                // The key of today works: the file is damaged, or belongs to a key from before that is kept aside.
                DataKeyStore.State.OPEN -> if (keysAside()) Trouble.LOST else Trouble.DAMAGED
                else -> Trouble.LOST
            },
        )
    }

    /** The disk gives [name], or it isn't there. Doesn't open it. */
    fun answers(name: String): Boolean = !file(name).exists() || runCatching { file(name).inputStream().use { it.read() } }.isSuccess

    private fun keysAside() = keyDir.list().orEmpty().any { it.startsWith(DataKeyStore.FILE) && ".unreadable" in it }

    /** Seals [plain] and writes it in one step. False: nothing changed on the disk. */
    @Synchronized
    fun write(name: String, plain: ByteArray, check: (ByteArray) -> Boolean = { true }): Boolean {
        // No key of today: making another one is only for [renewKey].
        val key = keys.get(create = true) ?: return false
        val now = read(name, check)
        if (now is Reading.Open) now.plain.fill(0)
        if (now is Reading.Shut && (now.why == Trouble.BUSY || !setAside(name))) return false
        val sealed = SealedFile.sealChecked(key, plain) ?: return false
        return runCatching { SealedFile.writeAtomic(file(name), File(dir, "$name.tmp"), sealed) }.isSuccess
    }

    /** Moves [name] out of the way, never over an earlier one. True when it is no longer there. */
    @Synchronized
    fun setAside(name: String): Boolean {
        val f = file(name)
        if (!f.exists()) return true
        var time = System.currentTimeMillis()
        while (File(dir, "$name$ASIDE$time").exists()) time++
        return f.renameTo(File(dir, "$name$ASIDE$time"))
    }

    /** Asks the secure storage again at the next read, however short ago it failed. */
    fun askAgain() = keys.reset()

    /** A key that works, after you chose to log in again: the one there is if it opens after all, or else a new one (the old stays, renamed). */
    fun renewKey(): Boolean = keys.startNew() != null

    /**
     * For a login with nothing saved yet: a key that is lost (asked twice, and not one that only doesn't answer) makes way
     * for a new one. Nobody else would ever do that, and no login could be saved again.
     */
    @Synchronized
    fun renewLostKey() {
        if (keys.get(create = true) != null) return
        keys.reset()
        if (keys.get(create = true) == null && keys.state == DataKeyStore.State.LOST) keys.startNew()
    }

    /** The last answer of the secure storage was none. */
    val noAnswer: Boolean get() = keys.state == DataKeyStore.State.BUSY

    /** Overwrites and deletes [name] with every copy of it that was set aside (logging out). It gets another name first: half an account file would look damaged. */
    @Synchronized
    fun forget(name: String) {
        for (old in dir.listFiles().orEmpty().filter { it.name.startsWith("$name.unreadable") }) {
            val g = if (old.name.endsWith(GONE)) old else File(dir, old.name + GONE)
            if (old == g || old.renameTo(g)) sweep(g) else old.delete()
        }
        val gone = File(dir, "$name$GONE")
        val f = file(name)
        if (f.exists() && !f.renameTo(gone)) f.delete()
        sweep(gone)
        File(dir, "$name.tmp").delete()
    }

    /** Finishes a [forget] the app was ended in. */
    @Synchronized
    fun sweep() = dir.listFiles().orEmpty().filter { it.name.endsWith(GONE) }.forEach(::sweep)

    private fun sweep(gone: File) {
        if (!gone.exists()) return
        runCatching { gone.writeBytes(ByteArray(gone.length().toInt())) }
        gone.delete()
    }

    private companion object {
        const val ASIDE = ".unreadable-"
        const val GONE = ".gone"
    }
}
