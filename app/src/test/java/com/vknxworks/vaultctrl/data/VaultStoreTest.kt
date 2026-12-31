package com.vknxworks.vaultctrl.data

import com.vknxworks.vaultctrl.data.bw.Account
import com.vknxworks.vaultctrl.data.bw.Kdf
import com.vknxworks.vaultctrl.data.bw.Tokens
import com.vknxworks.vaultctrl.data.crypto.DataKeyStore
import com.vknxworks.vaultctrl.data.crypto.KeyWrapper
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** What VaultCtrl keeps on the phone: not readable never means empty, and nothing that can't be read is written over. */
class VaultStoreTest {
    private class Busy : Exception()

    private class Hardware : KeyWrapper {
        var made = 0
        val dead = HashSet<Int>()
        var busy = false
        override fun wrap(plain: ByteArray): ByteArray {
            if (busy) throw Busy()
            return byteArrayOf('N'.code.toByte(), (++made).toByte()) + plain.reversedArray()
        }
        override fun unwrap(wrapped: ByteArray): ByteArray {
            if (busy) throw Busy()
            check(wrapped[1].toInt() !in dead)
            return wrapped.drop(2).reversed().toByteArray()
        }
        override fun isBusy(error: Throwable) = error is Busy
    }

    @get:Rule
    val folder = TemporaryFolder()
    private val hw = Hardware()
    private var now = 1_000_000L
    private var notSaved = 0

    /** A new start of the app. */
    private fun start() = VaultStore(folder.root, DataKeyStore(folder.root, hw) { now += 5_000; now }) { now }.also { it.onNotSaved = { notSaved++ } }

    private val account = Account(email = "alex@example.test", protectedKey = "2.made-up")
    private fun VaultStore.fill() {
        saveAccount(account)
        saveTokens(Tokens())
        saveCache(buildJsonObject { put("ciphers", JsonPrimitive("made up")) })
        assertTrue(setPinProtected("wrapped-by-pin", persistent = true, length = 6, pinEncrypted = "x"))
        rememberKdf("one", Kdf.Pbkdf2(600_000))
        repeat(3) { assertNotNull(updateUnlock { it.copy(pinFailures = it.pinFailures + 1) }) }
    }

    private fun disk() = folder.root.walkTopDown().filter { it.isFile }.associate { it.relativeTo(folder.root).path to it.readBytes().toList() }
    private fun killKeys() { hw.dead += 1..hw.made }

    @Test
    fun nothingChangesWhileThePhoneDoesNotAnswer() {
        start().fill()
        val before = disk()
        hw.busy = true
        val s = start()
        assertEquals(Trouble.BUSY, s.trouble())
        assertNull(s.unlockStateOrNull())
        assertNull(s.updateUnlock { it.copy(pinFailures = 0) })
        assertNull(s.updateUnlock(renew = true) { it.copy(pinFailures = 0) })
        assertFalse(s.setPinProtected("other", persistent = false, length = 4, pinEncrypted = ""))
        assertFalse(s.pinAvailable())
        s.markSecretUsed(1)
        s.saveAccount(account.copy(email = "other@example.test"))
        s.saveTokens(Tokens())
        s.saveCache(buildJsonObject { })
        s.rememberKdf("two", Kdf.Pbkdf2(1))
        s.confirmBrowser("a", "b")
        try { s.rememberedKdf("one"); fail("the comparison was skipped") } catch (e: StorageBusyException) { }
        assertEquals(before, disk())
        assertTrue(notSaved > 0)
        hw.busy = false
        val later = start()
        assertNull(later.trouble())
        assertEquals(3, later.unlockState().pinFailures)
        assertEquals("wrapped-by-pin", later.pinProtected())
        assertEquals(account, later.loadAccount())
        assertNotNull(later.rememberedKdf("one"))
    }

    @Test
    fun aLostKeyLeavesEverythingAndItComesBack() {
        start().fill()
        val before = disk()
        killKeys()
        val s = start()
        assertEquals(Trouble.LOST, s.trouble())
        assertNull(s.updateUnlock { it.copy(pinFailures = 0) })
        assertEquals(before, disk())
        hw.dead.clear()
        assertNull(start().trouble())
        assertEquals(3, start().unlockState().pinFailures)
    }

    @Test
    fun loggingInAgainKeepsTheOldFilesAndWorks() {
        start().fill()
        val old = disk()
        killKeys()
        val s = start()
        assertEquals(VaultStore.StartOver.LOG_IN, s.startOver())
        assertFalse(s.hasAccount())
        // Every old file is still there, under another name, byte for byte.
        val after = disk()
        for ((name, bytes) in old) assertTrue(name, after.any { (n, b) -> n.startsWith("$name.unreadable-") && b == bytes })
        s.fill()
        assertEquals(account, start().loadAccount())
        // Lost again: the first ones stay as well.
        killKeys()
        assertEquals(VaultStore.StartOver.LOG_IN, start().startOver())
        assertEquals(2, File(folder.root, "vault").list()!!.count { it.startsWith("account.bin.unreadable-") })
        for ((name, bytes) in old) assertTrue(name, disk().any { (n, b) -> n.startsWith("$name.unreadable-") && b == bytes })
    }

    /** The key answers just when you chose to log in again: nothing is set aside, the vault simply opens. */
    @Test
    fun loggingInAgainIsNotNeededWhenTheKeyAnswers() {
        start().fill()
        killKeys()
        val s = start()
        assertEquals(Trouble.LOST, s.trouble())
        hw.dead.clear()
        val before = disk().keys
        assertEquals(VaultStore.StartOver.OPENS_AFTER_ALL, s.startOver())
        assertEquals(before, disk().keys)
        assertEquals(3, s.unlockState().pinFailures)
    }

    /** The app ends halfway through setting aside, or the phone doesn't answer then: it asks again, nothing is gone. */
    @Test
    fun halfwayThroughLoggingInAgain() {
        start().fill()
        val old = disk()
        killKeys()
        hw.busy = true
        assertEquals(VaultStore.StartOver.FAILED, start().startOver())
        hw.busy = false
        assertEquals(Trouble.LOST, start().trouble())
        val values = disk().values.toList()
        for ((name, bytes) in old) assertTrue(name, bytes in values)
        // Its key works again after all.
        hw.dead.clear()
        val s = start()
        assertNull(s.trouble())
        assertEquals(account, s.loadAccount())
        assertEquals(3, s.unlockState().pinFailures)
    }

    @Test
    fun aDamagedUnlockFileGivesNoFreshTries() {
        start().fill()
        val f = File(folder.root, "vault/unlock.bin")
        val bytes = f.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        f.writeBytes(bytes)
        val s = start()
        assertNull(s.trouble())
        assertTrue(s.damaged(VaultStore.UNLOCK))
        assertNull(s.unlockStateOrNull())
        assertFalse(s.pinAvailable())
        assertNull(s.updateUnlock { it.copy(pinFailures = it.pinFailures + 1) })
        assertTrue(f.readBytes().contentEquals(bytes))
        // Only the master password begins a new one; the damaged one is kept.
        s.markSecretUsed(1)
        assertEquals(false, s.unlockStateOrNull()?.pinSet)
        assertTrue(File(folder.root, "vault").listFiles()!!.any { it.name.startsWith("unlock.bin.unreadable-") && it.readBytes().contentEquals(bytes) })
    }

    @Test
    fun aDamagedAccountIsNotALostKey() {
        start().fill()
        File(folder.root, "vault/account.bin").writeBytes("nonsense".toByteArray())
        assertEquals(Trouble.DAMAGED, start().trouble())
    }

    /** Logged out, and the key stopped working since: the next login must be saved, not asked for at every start. */
    @Test
    fun aLoginAfterTheKeyWasLostIsSaved() {
        start().run { fill(); forgetAll() }
        killKeys()
        val s = start()
        assertFalse(s.hasAccount())
        s.saveAccount(account)
        s.saveTokens(Tokens())
        assertEquals(VaultStore.Kept.YES, s.accountKept())
        assertEquals(0, notSaved)
        val again = start()
        assertNull(again.trouble())
        assertEquals(account, again.loadAccount())
        again.rememberKdf("two", Kdf.Pbkdf2(600_000))
        assertNotNull(start().rememberedKdf("two"))
        assertTrue("the old key is kept", folder.root.list()!!.any { it.startsWith("data.key.unreadable-") })
    }

    @Test
    fun aLoginWhileThePhoneDoesNotAnswerRenewsNothingAndSaysSo() {
        start().run { fill(); forgetAll() }
        val before = disk()
        hw.busy = true
        val s = start()
        s.saveAccount(account)
        assertEquals(VaultStore.Kept.NO_ANSWER, s.accountKept())
        assertTrue(notSaved > 0)
        assertEquals(before, disk())
        // "Try again" when it answers.
        hw.busy = false
        s.askAgain()
        s.saveAccount(account)
        assertEquals(VaultStore.Kept.YES, s.accountKept())
        assertEquals(account, start().loadAccount())
        assertFalse(folder.root.list()!!.any { ".unreadable" in it })
    }

    /** A key that answers at the second question isn't lost. */
    @Test
    fun aKeyThatAnswersAfterAllIsNotRenewed() {
        start().run { fill(); forgetAll() }
        val s = start()
        killKeys()
        assertNull(s.rememberedKdf("one"))
        hw.dead.clear()
        s.saveAccount(account)
        assertEquals(account, start().loadAccount())
        assertFalse(folder.root.list()!!.any { ".unreadable" in it })
    }

    @Test
    fun loggingOutDeletesWhatWasSetAsideOfTheAccount() {
        start().fill()
        killKeys()
        assertEquals(VaultStore.StartOver.LOG_IN, start().startOver())
        File(folder.root, "vault/tokens.bin.unreadable").writeText("from an earlier version")
        val s = start()
        s.fill()
        s.forgetAll()
        assertEquals(setOf("kdf.bin", "kdf.bin.unreadable"), File(folder.root, "vault").list()!!.map { it.substringBefore("-") }.toSet())
    }

    @Test
    fun loggingOutLeavesNothingOfTheAccount() {
        val s = start()
        s.fill()
        s.forgetAll()
        assertFalse(s.hasAccount())
        assertEquals(setOf("kdf.bin"), File(folder.root, "vault").list()!!.toSet())
        // Ended halfway: finished at the next start.
        File(folder.root, "vault/account.bin.gone").writeText("rest")
        start().sweep()
        assertEquals(setOf("kdf.bin"), File(folder.root, "vault").list()!!.toSet())
    }

    @Test
    fun nothingReadableIsOnTheDisk() {
        start().fill()
        for ((name, bytes) in disk()) {
            val text = String(bytes.toByteArray(), Charsets.ISO_8859_1)
            for (secret in listOf("alex@example.test", "made up", "wrapped-by-pin")) assertFalse("$name: $secret", secret in text)
        }
    }

    @Test fun wrongMasterPasswordsAreCountedAndOnlyTheRightOneStartsAnew() {
        val s = start()
        s.fill()
        s.updateUnlock { it.copy(pinFailures = 0, bioWrapped = "finger") }
        s.markSecretUsed(1)
        assertTrue(s.pinAvailable() && s.fingerprintAllowed(1))
        repeat(4) { assertEquals(it + 1, s.countPasswordTry()) }
        assertFalse(s.passwordOnly())
        // One that couldn't be checked doesn't count.
        assertEquals(5, s.countPasswordTry())
        s.uncountPasswordTry()
        assertFalse(s.passwordOnly())
        assertEquals(5, s.countPasswordTry())
        for (now in listOf(s, start())) {
            assertTrue(now.passwordOnly())
            assertFalse(now.pinAvailable())
            // The right PIN, or a new fingerprint, doesn't start the count anew.
            now.markSecretUsed(1)
            assertFalse(now.fingerprintAllowed(1))
        }
        // Nothing was deleted, and the right master password is still what opens the vault.
        val last = start()
        assertEquals(account, last.loadAccount())
        assertTrue(last.loadCache().isNotEmpty())
        assertTrue(last.unlockState().pinSet && last.unlockState().bioWrapped == "finger")
        last.passwordRight()
        assertFalse(start().passwordOnly())
        assertTrue(start().pinAvailable())
    }

    @Test fun triesThatCannotBeSavedStillCountWhileTheAppRuns() {
        val s = start()
        s.fill()
        hw.busy = true
        // Its files don't open now, so nothing can be written down.
        val again = start()
        repeat(5) { again.countPasswordTry() }
        assertTrue(again.passwordOnly())
        assertTrue(notSaved > 0)
        hw.busy = false
        assertTrue(again.passwordOnly())
    }

    @Test fun theCopyOfTheVaultIsSealedAndGoesOnlyWhenAsked() {
        val s = start()
        s.fill()
        val c = com.vknxworks.vaultctrl.data.bw.VaultCopy(account, buildJsonObject { put("ciphers", JsonPrimitive("made up copy")) })
        assertTrue(s.saveCopy(c))
        assertFalse(disk().values.any { "made up copy" in String(it.toByteArray()) })
        hw.busy = true
        val busy = start()
        assertTrue(busy.hasCopy() && busy.loadCopy() == com.vknxworks.vaultctrl.data.bw.SavedCopy.Shut)
        assertFalse(busy.saveCopy(c.copy(account = Account())))
        hw.busy = false
        assertEquals(c, (start().loadCopy() as com.vknxworks.vaultctrl.data.bw.SavedCopy.Here).copy)
        assertTrue(start().dropCopy())
        assertFalse(start().hasCopy())
        assertTrue(s.saveCopy(c))
        s.forgetAll()
        assertFalse(start().hasCopy())
    }

    @Test fun theTimeoutNeverDeletesWhatMayBeTheLast() {
        for (copy in listOf(false, true)) for (last in listOf(false, true)) {
            assertEquals(AtTimeout.LOCK, atTimeout("lock", copy, last))
            assertEquals(if (copy || last) AtTimeout.LOCK_FOR_PASSWORD else AtTimeout.LOG_OUT, atTimeout("logout", copy, last))
        }
    }

    @Test fun afterSuchALockOnlyTheMasterPasswordOpens() {
        val s = start()
        s.fill()
        assertNotNull(s.updateUnlock { it.copy(bioWrapped = "finger", autoWrapped = "never", secretUsedAt = now, secretUsedBoot = 1) })
        assertTrue(s.pinAvailable() && s.fingerprintAllowed(1) && !s.passwordOnly())
        s.askPasswordNext()
        for (x in listOf(s, start())) {
            assertTrue(x.passwordOnly())
            assertFalse("not too many tries", x.tooManyTries())
            assertFalse(x.pinAvailable() || x.fingerprintAllowed(1))
        }
        // Another unlock's bookkeeping doesn't take it away; the master password does.
        s.markSecretUsed(1)
        assertTrue(start().passwordOnly())
        s.passwordRight()
        for (x in listOf(s, start())) assertTrue(!x.passwordOnly() && x.pinAvailable() && x.fingerprintAllowed(1))
    }

    @Test fun whenThatCannotBeSavedThePinIsGoneAsAfterALogOut() {
        start().fill()
        val s = start()
        hw.busy = true
        s.askPasswordNext()
        assertTrue(s.passwordOnly())
        hw.busy = false
        val next = start()
        assertFalse(next.pinAvailable() || next.unlockState().pinSet)
        assertEquals(account, next.loadAccount())
    }

    /** As 0.1.6 wrote them, without the fields of today. */
    @Test fun filesOfTheVersionBeforeStillOpen() {
        val files = VaultFiles(File(folder.root, "vault").apply { mkdirs() }, folder.root, DataKeyStore(folder.root, hw) { now += 5_000; now })
        assertTrue(files.write(VaultStore.ACCOUNT, """{"region":"self","base":"https://vault.example.test","urls":{},"email":"alex@example.test","name":"Alex","userId":"an-id","kdfType":0,"kdfIterations":600000,"kdfMemory":64,"kdfParallelism":4,"protectedKey":"2.made-up","deviceId":"d","premium":true,"lastSync":1766000000}""".toByteArray()))
        assertTrue(files.write(VaultStore.UNLOCK, """{"pinProtected":"wrapped-by-pin","pinSet":true,"pinEncrypted":"x","pinLength":6,"pinFailures":2,"bioWrapped":"finger","autoWrapped":"never","secretUsedAt":7,"secretUsedBoot":3}""".toByteArray()))
        val s = start()
        assertNull(s.trouble())
        val a = s.loadAccount()!!
        assertEquals("an-id", a.userId)
        assertFalse(a.refused)
        assertEquals(UnlockState("wrapped-by-pin", true, "x", 6, 2, bioWrapped = "finger", autoWrapped = "never", secretUsedAt = 7, secretUsedBoot = 3), s.unlockStateOrNull())
        assertTrue(s.pinAvailable() && !s.passwordOnly() && !s.tooManyTries())
    }

    /** The account got another key elsewhere: PIN, fingerprint and "Never" go, also after a restart; the count of wrong passwords stays. */
    @Test
    fun anotherAccountKeyDropsWhatHoldsTheOldOne() {
        val s = start()
        assertTrue(s.setPinProtected("wrapped-by-pin", persistent = true, length = 6, pinEncrypted = "x"))
        s.updateUnlock { it.copy(bioWrapped = "bio", autoWrapped = "auto", passwordFailures = 2) }
        assertTrue(s.dropOldKey())
        for (x in listOf(s, start())) {
            assertNull(x.pinProtected())
            assertFalse(x.pinAvailable())
            assertEquals(UnlockState(passwordFailures = 2), x.unlockState())
        }
        // Only in memory: gone too.
        assertTrue(s.setPinProtected("wrapped-by-pin", persistent = false, length = 6, pinEncrypted = "x"))
        assertTrue(s.dropOldKey())
        assertNull(s.pinProtected())
    }
}
