package com.vknxworks.vaultctrl.ui.nav

import android.provider.Settings
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Tapping the tab you're already on (bottom bar or side rail) takes its page back to the top. The bar calls
 * [fire] with the tab's route; the tab's page listens with [ScrollToTopOnReselect] or [OnTabReselect].
 * The same in every Ctrl app.
 */
object TabReselect {
    private val taps = MutableSharedFlow<Any>(extraBufferCapacity = 1)
    val events = taps.asSharedFlow()

    fun fire(tab: Any) {
        taps.tryEmit(tab)
    }

    /** Further down than this many rows, the list jumps to the top instead of scrolling all the way. */
    const val FAR_ROWS = 25
}

/** Runs [action] each time the tab [tab] is tapped while it's already showing. */
@Composable
fun OnTabReselect(tab: Any, action: suspend () -> Unit) {
    val current = rememberUpdatedState(action)
    LaunchedEffect(tab) { TabReselect.events.collect { if (it == tab) current.value() } }
}

/** With animations turned off in Android's settings ("Remove animations"), nothing scrolls: it jumps. */
@Composable
private fun reducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}

@Composable
fun ScrollToTopOnReselect(tab: Any, list: LazyListState) {
    val still = reducedMotion()
    OnTabReselect(tab) {
        if (still || list.firstVisibleItemIndex > TabReselect.FAR_ROWS) list.scrollToItem(0) else list.animateScrollToItem(0)
    }
}

@Composable
fun ScrollToTopOnReselect(tab: Any, grid: LazyGridState) {
    val still = reducedMotion()
    OnTabReselect(tab) {
        if (still || grid.firstVisibleItemIndex > TabReselect.FAR_ROWS * 3) grid.scrollToItem(0) else grid.animateScrollToItem(0)
    }
}

@Composable
fun ScrollToTopOnReselect(tab: Any, page: ScrollState) {
    val still = reducedMotion()
    OnTabReselect(tab) {
        if (still || page.value > 12_000) page.scrollTo(0) else page.animateScrollTo(0)
    }
}

/** The scroll state of the tab [tab]'s page, which goes back to the top when the tab is tapped again. */
@Composable
fun rememberTabListState(tab: Any): LazyListState = rememberLazyListState().also { ScrollToTopOnReselect(tab, it) }

@Composable
fun rememberTabGridState(tab: Any): LazyGridState = rememberLazyGridState().also { ScrollToTopOnReselect(tab, it) }

@Composable
fun rememberTabScrollState(tab: Any): ScrollState = rememberScrollState().also { ScrollToTopOnReselect(tab, it) }
