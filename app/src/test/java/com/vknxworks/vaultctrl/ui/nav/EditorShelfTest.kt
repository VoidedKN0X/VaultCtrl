package com.vknxworks.vaultctrl.ui.nav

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

    @Test fun nothingStaysOfAClosedEditor() {
        val page = EditorShelf().page("a")
        val first = page.keep("edit") { Typed("Alice") }
        assertSame(first, page.keep("edit") { Typed() })
        page.forget()
        assertNotSame(first, page.keep("edit") { Typed() })
    }
}
