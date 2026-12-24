package com.vknxworks.vaultctrl.data.crypto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class WriteAtomicTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun aSaveThatFailsLeavesTheLastGoodFile() {
        val target = folder.newFile("list.json").apply { writeText("the last good one") }
        val tmp = object : File(folder.root, "list.json.tmp") {
            override fun renameTo(dest: File) = false
        }
        assertTrue(runCatching { SealedFile.writeAtomic(target, tmp, "new".toByteArray()) }.exceptionOrNull() is IOException)
        assertEquals("the last good one", target.readText())
    }

    @Test
    fun aSaveTakesTheOldOnesPlace() {
        val target = folder.newFile("list.json").apply { writeText("old") }
        SealedFile.writeAtomic(target, File(folder.root, "list.json.tmp"), "new".toByteArray())
        assertEquals("new", target.readText())
        assertEquals(listOf("list.json"), folder.root.list()?.toList())
    }
}
