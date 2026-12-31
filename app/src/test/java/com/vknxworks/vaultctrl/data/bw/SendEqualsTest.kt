package com.vknxworks.vaultctrl.data.bw

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** The editor keeps a Send in a Compose state, which drops a new value that equals the old one. */
class SendEqualsTest {
    private val send = Send(id = "a", name = "Note", revision = "1")

    private val changes = mapOf<String, (Send) -> Send>(
        "text" to { it.copy(text = "words") },
        "notes" to { it.copy(notes = "words") },
        "hidden" to { it.copy(hidden = true) },
        "hideEmail" to { it.copy(hideEmail = true) },
        "disabled" to { it.copy(disabled = true) },
        "maxAccess" to { it.copy(maxAccess = 3) },
        "expiration" to { it.copy(expiration = "2027-01-01T00:00:00Z") },
        "deletion" to { it.copy(deletion = "2027-01-01T00:00:00Z") },
        "accessCount" to { it.copy(accessCount = 1) },
        "secret" to { it.copy(secret = byteArrayOf(1)) },
    )

    @Test
    fun everyChangeCounts() = changes.forEach { (what, change) -> assertNotEquals(what, send, change(send)) }

    @Test
    fun theEditorKeepsEveryChange() = changes.forEach { (what, change) ->
        val changed = change(send)
        var s by mutableStateOf(send)
        s = changed
        assertSame(what, changed, s)
    }

    @Test
    fun unchangedStaysEqual() = assertEquals(send, send.copy())
}
