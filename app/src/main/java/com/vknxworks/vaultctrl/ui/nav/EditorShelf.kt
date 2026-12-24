package com.vknxworks.vaultctrl.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavBackStackEntry

/** What is being typed in one editor page. */
class EditorPage {
    private val kept = HashMap<String, Any>()

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> keep(name: String, make: () -> T): T = kept.getOrPut(name) { Snapshot.global { make() } } as T

    /** Saved or given up: nothing of it stays. */
    fun forget() = kept.clear()
}

/**
 * Keeps what is typed in an editor while another page lies on top of it (a launcher shortcut).
 * Only in memory: closing the editor forgets it, and so does locking, which removes the whole main page.
 */
class EditorShelf {
    private val pages = HashMap<String, EditorPage>()

    fun page(id: String): EditorPage = pages.getOrPut(id) { EditorPage() }
}

val LocalEditorShelf = staticCompositionLocalOf<EditorShelf?> { null }

/** The page this editor is on; without a shelf (an editor in a window of its own) it lives as long as the screen. */
@Composable
fun rememberEditorPage(): EditorPage {
    val shelf = LocalEditorShelf.current
    val entry = LocalLifecycleOwner.current as? NavBackStackEntry
    val id = entry?.id
    val page = remember(shelf, id) { if (shelf == null || id == null) EditorPage() else shelf.page(id) }
    // The page is closed (not just covered): what was typed in it, passwords too, is let go right away.
    DisposableEffect(page, entry) {
        entry?.lifecycle?.addObserver(LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_DESTROY) page.forget() })
        onDispose { }
    }
    return page
}

/** Something typed or chosen in this editor. */
@Composable
fun <T> EditorPage.typed(name: String, start: () -> T): MutableState<T> = remember(this) { keep(name) { mutableStateOf(start()) } }
