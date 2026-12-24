package com.vknxworks.vaultctrl.ui.nav

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class EditorShelfTest {
    private class Typed(var text: String = "")

    @Test fun whatYouTypedIsThereAgainAfterAnotherPage() {
        val shelf = EditorShelf()
        shelf.page("a").keep("edit") { Typed() }.text = "Alice"
        assertEquals("Alice", shelf.page("a").keep("edit") { Typed() }.text)
    }

    @Test fun twoEditorsDoNotShareTheirText() {
        val shelf = EditorShelf()
        shelf.page("a").keep("edit") { Typed() }.text = "Alice"
        assertEquals("", shelf.page("b").keep("edit") { Typed() }.text)
        assertEquals("Alice", shelf.page("a").keep("edit") { Typed() }.text)
    }

    @Test fun nothingStaysOfASavedEditor() {
        val page = EditorShelf().page("a")
        val first = page.keep("edit") { Typed("Alice") }
        assertSame(first, page.keep("edit") { Typed() })
        page.forget()
        assertNotSame(first, page.keep("edit") { Typed() })
    }

    /** A page is drawn in a snapshot of its own: what it starts keeping there has to be readable at once. */
    @Test fun aPageCanReadWhatItJustStartedToKeep() {
        val page = EditorShelf().page("a")
        val drawing = Snapshot.takeMutableSnapshot()
        drawing.enter { assertEquals("", page.keep("edit") { mutableStateOf("") }.value) }
        drawing.apply().check()
        drawing.dispose()
        assertEquals("", page.keep("edit") { mutableStateOf("other") }.value)
    }

    /** Drawing can be given up halfway; what was started is kept, and has to work the next time. */
    @Test fun drawingThatWasGivenUpLeavesSomethingThatWorks() {
        val page = EditorShelf().page("a")
        val drawing = Snapshot.takeMutableSnapshot()
        drawing.enter { page.keep("edit") { mutableStateOf("") } }
        drawing.dispose()
        val text = page.keep("edit") { mutableStateOf("other") }
        assertEquals("", text.value)
        text.value = "Alice"
        val next = Snapshot.takeMutableSnapshot()
        next.enter { assertEquals("Alice", page.keep("edit") { mutableStateOf("") }.value) }
        next.dispose()
    }
}
