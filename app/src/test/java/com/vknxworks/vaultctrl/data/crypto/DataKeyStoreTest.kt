package com.vknxworks.vaultctrl.data.crypto

import com.vknxworks.vaultctrl.data.crypto.DataKeyStore.State
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The data key: moved to new keys while it opens, and never lost, replaced or given up because something failed. */
class DataKeyStoreTest {
    private class Busy : Exception()

    /** Stands in for the Android Keystore: "O" + data is an old wrap, "N" + number + data a new one with its own key. */
    private class Hardware : KeyWrapper {
        var made = 0
        val dead = HashSet<Int>()
        val dropped = HashSet<Int>()
        var oldDead = false
        var busy = false
        var asked = 0
        /** The process ends at this call: nothing after it is done either. */
        var dieAt = Int.MAX_VALUE
        var step = 0
        private fun step() { if (step++ >= dieAt) throw Error("killed") }

        override fun wrap(plain: ByteArray): ByteArray {
            step()
            if (busy) throw Busy()
            return byteArrayOf('N'.code.toByte(), (++made).toByte()) + plain.reversedArray()
        }

        override fun unwrap(wrapped: ByteArray): ByteArray {
            step()
            asked++
            if (busy) throw Busy()
            if (isOld(wrapped)) {
                if (oldDead) error("dead")
                return wrapped.drop(1).toByteArray()
            }
            if (wrapped[1].toInt() in dead) error("dead")
            return wrapped.drop(2).reversed().toByteArray()
        }

        override fun isOld(wrapped: ByteArray) = wrapped[0] == 'O'.code.toByte()
        override fun isBusy(error: Throwable) = error is Busy
        override fun drop(wrapped: ByteArray) { dropped += wrapped[1].toInt() }
    }

    private lateinit var dir: File
    private val hw = Hardware()
    private var now = 0L
    private val key = ByteArray(32) { it.toByte() }
    private val one get() = File(dir, "data.key")
    private val two get() = File(dir, "data.key.2")

    @Before fun setUp() { dir = Files.createTempDirectory("keys").toFile() }
    @After fun tearDown() { dir.deleteRecursively() }

    private fun keys(h: KeyWrapper = hw) = DataKeyStore(dir, h) { now }
    private fun released() = one.writeBytes(byteArrayOf('O'.code.toByte()) + key)
    private fun files() = dir.listFiles()!!.associate { it.name to it.readBytes().toList() }

    @Test fun theKeyOfAnEarlierVersionMovesInTwoStarts() {
        released()
        val before = one.readBytes()
        val first = keys()
        repeat(3) { assertArrayEquals(key, first.get(create = false)) }
        assertArrayEquals("the first start leaves the old one", before, one.readBytes())
        assertEquals(setOf("data.key", "data.key.2"), files().keys)
        assertEquals(1, hw.made)
        val second = two.readBytes()
        assertArrayEquals(key, keys().get(create = false))
        assertFalse(hw.isOld(one.readBytes()))
        assertArrayEquals(second, two.readBytes())
        val moved = files()
        assertArrayEquals(key, keys().get(create = false))
        assertEquals("then it is done", moved, files())
        hw.oldDead = true
        for (n in 1..2) {
            hw.dead.clear(); hw.dead += n
            // Not through get(), which would replace the dead one.
            assertEquals("one of the two is enough", 1, listOf(one, two).count { f -> runCatching { hw.unwrap(f.readBytes()) }.isSuccess })
        }
    }

    @Test fun killedBetweenTheTwoStartsAndThePowerCutTakesTheNewKeys() {
        released()
        // Each start's own new Keystore key is gone again after it; whatever start it is, an earlier wrap still opens.
        repeat(4) {
            val made = hw.made
            assertArrayEquals("start $it", key, keys().get(create = false))
            hw.dead += (made + 1..hw.made)
            assertTrue(hw.isOld(one.readBytes()))
        }
        // One start where it lasts, then a power cut in the start that replaces the old one.
        keys().get(create = false)
        val made = hw.made
        keys().get(create = false)
        assertFalse(hw.isOld(one.readBytes()))
        hw.dead += (made + 1..hw.made)
        assertArrayEquals(key, keys().get(create = false))
    }

    @Test fun aNewWrapThatDoesntOpenAtTheSecondStartLeavesTheOldOne() {
        released()
        val before = one.readBytes()
        keys().get(create = false)
        hw.dead += 1
        assertArrayEquals(key, keys().get(create = false))
        assertArrayEquals(before, one.readBytes())
        assertEquals("only the dead one was made again", 2, hw.made)
        hw.dead += 2
        assertArrayEquals(key, keys().get(create = false))
        assertArrayEquals(before, one.readBytes())
    }

    @Test fun killedAnywhereInTheMoveTheKeyStillOpens() {
        for (start in 1..2) {
            var died = 0
            for (at in 0..6) {
                dir.listFiles()!!.forEach { it.delete() }
                released()
                if (start == 2) keys(Hardware()).get(create = false)
                val h = Hardware().apply { dieAt = at }
                runCatching { keys(h).get(create = false) }
                if (h.step > at) died++
                // What was being written then is still lying there.
                File(dir, "data.key.tmp").writeText("half")
                assertArrayEquals("start $start step $at", key, keys(Hardware()).get(create = true))
                assertEquals(setOf("data.key", "data.key.2"), files().keys)
            }
            assertTrue("$start: $died", died >= 3)
        }
    }

    @Test fun aFirstKeyThatCantBeMadeIsBusyNotNone() {
        hw.busy = true
        val k = keys()
        assertNull(k.get(create = true))
        assertEquals(State.BUSY, k.state)
        assertNull(k.get(create = true))
        assertEquals(State.BUSY, k.state)
        assertTrue(files().isEmpty())
        hw.busy = false
        now += DataKeyStore.PAUSE
        assertNotNull(k.get(create = true))
        assertEquals(State.OPEN, k.state)
    }

    @Test fun busyChangesNothingAndIsNotRemembered() {
        released()
        val before = files()
        hw.busy = true
        val k = keys()
        assertNull(k.get(create = true))
        assertEquals(State.BUSY, k.state)
        assertEquals(before, files())
        hw.busy = false
        assertNull("not asked again at once", k.get(create = true))
        now += DataKeyStore.PAUSE
        assertArrayEquals(key, k.get(create = true))
        assertEquals(State.OPEN, k.state)
    }

    @Test fun aLostKeyIsNeverReplacedByItself() {
        released()
        val before = files()
        hw.oldDead = true
        val k = keys()
        repeat(5) {
            assertNull(k.get(create = true))
            assertEquals(State.LOST, k.state)
            now += DataKeyStore.PAUSE
        }
        assertEquals(before, files())
        assertEquals("no new key was made", 0, hw.made)
        assertNull(k.get(create = true))
        val asked = hw.asked
        repeat(100) { k.get(create = false) }
        assertEquals("a hundred photos don't ask a hundred times", asked, hw.asked)
    }

    @Test fun aWrapThatIsOnlyBusyIsNotReplaced() {
        released()
        keys().get(create = true)
        val second = two.readBytes()
        val half = object : KeyWrapper by hw {
            override fun unwrap(wrapped: ByteArray) = if (wrapped.contentEquals(second)) throw Busy() else hw.unwrap(wrapped)
        }
        assertArrayEquals(key, keys(half).get(create = true))
        assertArrayEquals(second, two.readBytes())
    }

    @Test fun startingAgainKeepsEveryOldKeyAndTheyComeBack() {
        val all = (1..4).map {
            val k = keys()
            val mine = k.get(create = true)!!.toList()
            hw.dead += (1..hw.made)
            val lost = keys()
            assertNull(lost.get(create = true))
            assertNotNull(lost.startNew())
            mine
        }
        assertEquals(4, all.toSet().size)
        val k = keys()
        assertEquals(emptyList<ByteArray>(), k.older())
        hw.dead.clear()
        now += DataKeyStore.PAUSE
        assertEquals(all.toSet(), k.older().map { it.toList() }.toSet())
        // The name earlier versions used.
        File(dir, "data.key.unreadable").writeBytes(byteArrayOf('O'.code.toByte()) + key)
        now += DataKeyStore.PAUSE
        assertTrue(key.toList() in k.older().map { it.toList() })
    }

    @Test fun startingAgainWithAKeyThatWorksChangesNothing() {
        released()
        repeat(2) { keys().get(create = true) }
        val before = files()
        assertArrayEquals(key, keys().startNew())
        assertEquals(before, files())
    }

    @Test fun aNewWrapThatDoesntOpenIsNotUsed() {
        released()
        val h = object : KeyWrapper by hw {
            override fun unwrap(wrapped: ByteArray) = if (hw.isOld(wrapped)) hw.unwrap(wrapped) else error("made, but useless")
        }
        assertArrayEquals(key, keys(h).get(create = true))
        assertTrue(hw.isOld(one.readBytes()))
        assertEquals(setOf("data.key"), files().keys)
        assertEquals("its key is cleaned up", setOf(1), hw.dropped)
    }
}
