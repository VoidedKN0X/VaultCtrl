package com.vknxworks.vaultctrl.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

class ChosenFileTest {
    @Test fun onlyAnEmptyFileMayGo() {
        assertTrue(ChosenFile.mayDelete(0, -1))
        // An earlier export that was picked again.
        assertFalse(ChosenFile.mayDelete(5_000_000, 'P'.code))
        assertFalse(ChosenFile.mayDelete(1, 0))
        // Two answers that don't agree, or one that is missing: it stays.
        assertFalse(ChosenFile.mayDelete(0, 'P'.code))
        assertFalse(ChosenFile.mayDelete(120, -1))
        assertFalse(ChosenFile.mayDelete(null, -1))
        assertFalse(ChosenFile.mayDelete(0, null))
        assertFalse(ChosenFile.mayDelete(null, null))
    }

    private fun run(open: () -> OutputStream?, write: (OutputStream) -> Unit): Pair<List<String>, Boolean> {
        val did = mutableListOf<String>()
        val ok = runCatching { ChosenFile.write(open, { did += "deleted" }, { did += "untouched" }, write) }.isSuccess
        return did to ok
    }

    @Test fun aWrittenFileStays() {
        val out = ByteArrayOutputStream()
        assertEquals(emptyList<String>() to true, run({ out }) { it.write(byteArrayOf(1, 2)) })
        assertArrayEquals(byteArrayOf(1, 2), out.toByteArray())
    }

    @Test fun onlyAHalfWrittenFileIsDeleted() {
        assertEquals(listOf("deleted") to false, run({ ByteArrayOutputStream() }) { throw IOException("full") })
        // The last bytes can fail as late as the closing.
        assertEquals(listOf("deleted") to false, run({ object : ByteArrayOutputStream() { override fun close() = throw IOException("full") } }) { it.write(1) })
        // It never opened: nothing was written.
        assertEquals(listOf("untouched") to false, run({ null }) {})
        assertEquals(listOf("untouched") to false, run({ throw SecurityException("refused") }) {})
    }
}
