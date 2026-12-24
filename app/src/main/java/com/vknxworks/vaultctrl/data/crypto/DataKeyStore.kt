package com.vknxworks.vaultctrl.data.crypto

import java.io.File
import java.io.IOException
import java.security.SecureRandom

/** Wraps and unwraps the data key with a key that never leaves the phone's secure hardware. */
interface KeyWrapper {
    fun wrap(plain: ByteArray): ByteArray

    /** Throws when it can't. Reading never makes, replaces or deletes a key. */
    fun unwrap(wrapped: ByteArray): ByteArray

    /** Made the way an earlier version did; replaced while it still opens. */
    fun isOld(wrapped: ByteArray): Boolean = false

    /** [error], thrown by [unwrap], says the phone's secure storage only doesn't answer right now. */
    fun isBusy(error: Throwable): Boolean = false

    /** Removes the key of a wrap that was just made and is not going to be used. */
    fun drop(wrapped: ByteArray) {}
}

/**
 * The app's **data key**: 32 random bytes that encrypt files at rest ([SealedFile]). It is stored in the app's private
 * folder, encrypted ("wrapped") twice, each time with another key of the Android Keystore ([KeystoreWrapper]): in
 * `data.key` and `data.key.2`. Either one is enough. In memory while the app runs. It needs no fingerprint or PIN, so
 * background work can use it.
 *
 * Rules that keep data safe (the same file in every Ctrl app: only the package name differs):
 * - a wrap is only replaced when the other one, or it itself, just gave the key, so it is the same key again; and never
 *   one that only didn't answer ([State.BUSY]);
 * - a new wrap is written beside the old one, read back from the disk and opened before it takes its place;
 * - at most one wrap is made per start, and one that still opens is only replaced when the other was already there and
 *   gave the same key. A Keystore key made a moment ago may not survive a power cut: the wrap from before outlives it;
 * - when no wrap opens, there is no key and nothing changes. It is asked again at every later [get] (at most once in
 *   [PAUSE] ms), so a phone that was busy for a moment needs no restart;
 * - only [startNew], after you chose to start empty, makes another data key. The old wraps are kept under a name of
 *   their own (`data.key.unreadable-<time>`), and [older] gives their key back once one opens again.
 *
 * Rules for whoever uses it:
 * - no key (null) never means: write it unencrypted. Nothing is written then, and the app says so;
 * - sealed files while the state is [State.NONE] mean the key is lost, not that this is a first start: nothing is
 *   written over;
 * - "Start empty" keeps the sealed files aside, under a new name each time, never over an earlier one;
 * - "Start empty" is only offered at [State.LOST], or at [State.BUSY] after "Try again" failed.
 */
class DataKeyStore(
    private val dir: File,
    private val wrapper: KeyWrapper,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    enum class State {
        /** The key is there. */
        OPEN,
        /** No key was ever made. */
        NONE,
        /** There is a key, and the phone's secure storage doesn't answer right now. */
        BUSY,
        /** There is a key, and it can't be opened. It is still tried again: this can't be told for certain. */
        LOST,
    }

    private val files = listOf(File(dir, FILE), File(dir, "$FILE.2"))
    private val tmp = File(dir, "$FILE.tmp")

    private var cached: ByteArray? = null
    private var failedAt: Long? = null
    private var olderAt: Long? = null
    private var olderKeys: List<ByteArray> = emptyList()

    /** What the last [get] found. */
    @Volatile
    var state: State = State.NONE
        private set

    private class Opened(val key: ByteArray?, val busy: Boolean, val old: Boolean)

    /**
     * The data key, or null when there is none to be had ([state] says why). With [create] a new key is made when no
     * key file exists yet. Slow (it asks the secure hardware): call it off the main thread.
     */
    @Synchronized
    fun get(create: Boolean): ByteArray? {
        cached?.let { return it }
        if (failedAt?.let { clock() - it < PAUSE } == true) return null
        val there = files.filter { it.exists() }
        if (there.isEmpty()) {
            state = State.NONE
            return if (create) make() else null
        }
        val opened = there.associateWith(::open)
        val key = opened.values.firstNotNullOfOrNull { it.key }
        if (key == null) {
            failedAt = clock()
            state = if (opened.values.any { it.busy }) State.BUSY else State.LOST
            return null
        }
        have(key)
        // Left behind when the app ended while it wrote a wrap: never one that counts.
        tmp.delete()
        // Two wraps, and none of the old kind: one step per start.
        val good = files.filter { opened[it]?.key?.contentEquals(key) == true }
        // Another key that opens: should never be there, and is never written over.
        for (f in files) if (f !in good && opened[f]?.key != null && !f.renameTo(aside(f))) return key
        val next = files.firstOrNull { it !in good && opened[it]?.busy != true }
            ?: good.firstOrNull { opened[it]?.old == true && good.size == files.size }
        if (next != null) runCatching { put(next, key) }
        return key
    }

    private fun have(key: ByteArray) {
        cached = key
        failedAt = null
        state = State.OPEN
    }

    private fun make(): ByteArray? {
        val key = ByteArray(KEY_LEN).also(SecureRandom()::nextBytes)
        // One wrap is enough to count on; the second is made again at the next start if it failed.
        if (runCatching { put(files[0], key) }.isFailure) {
            failedAt = clock()
            // Not NONE: that would read as "nothing was ever encrypted here".
            state = State.BUSY
            return null
        }
        // Nothing is encrypted with this key yet, so both can be made now.
        runCatching { put(files[1], key) }
        have(key)
        return key
    }

    /** Writes a wrap of [key] beside [file], opens it again from the disk, and only then puts it in its place. */
    private fun put(file: File, key: ByteArray) {
        val wrapped = wrapper.wrap(key)
        try {
            tmp.outputStream().use {
                it.write(wrapped)
                it.fd.sync()
            }
            if (!wrapper.unwrap(tmp.readBytes()).contentEquals(key)) throw IllegalStateException("key check failed")
            if (!tmp.renameTo(file)) throw IOException("can't replace the key file")
        } catch (e: Exception) {
            runCatching { wrapper.drop(wrapped) }
            throw e
        } finally {
            tmp.delete()
        }
    }

    private fun open(file: File): Opened {
        val bytes = try {
            file.readBytes()
        } catch (e: IOException) {
            return Opened(null, busy = true, old = false)
        }
        return try {
            Opened(wrapper.unwrap(bytes).takeIf { it.size == KEY_LEN }, busy = false, old = wrapper.isOld(bytes))
        } catch (e: Exception) {
            Opened(null, busy = wrapper.isBusy(e), old = false)
        }
    }

    /** The next [get] asks the secure hardware again, however short ago it failed ("Try again"). */
    @Synchronized
    fun reset() {
        failedAt = null
        olderAt = null
    }

    /**
     * After you chose to start empty: a data key to save new things with. When the one there is can't be opened (asked
     * once more here), its wraps are kept under another name and a new key is made. Null when that didn't work.
     */
    @Synchronized
    fun startNew(): ByteArray? {
        reset()
        get(create = true)?.let { return it }
        for (f in files) if (f.exists() && !f.renameTo(aside(f))) return null
        reset()
        return get(create = true)
    }

    /** A free name to keep [file] under. */
    private fun aside(file: File): File {
        var time = System.currentTimeMillis()
        while (File(dir, file.name + ASIDE + time).exists()) time++
        return File(dir, file.name + ASIDE + time)
    }

    /** Data keys from before a [startNew] (or an earlier version's "Start empty") that can be opened (again). */
    @Synchronized
    fun older(): List<ByteArray> {
        if (olderAt?.let { clock() - it < PAUSE } == true) return olderKeys
        olderKeys = dir.listFiles().orEmpty().filter { it.name.startsWith(FILE) && ".unreadable" in it.name }
            .mapNotNull { open(it).key }.distinctBy { it.toList() }
        olderAt = clock()
        return olderKeys
    }

    companion object {
        const val FILE = "data.key"
        private const val ASIDE = ".unreadable-"
        private const val KEY_LEN = 32
        const val PAUSE = 1_000L
    }
}
