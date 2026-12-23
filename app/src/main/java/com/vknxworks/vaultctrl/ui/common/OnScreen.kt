package com.vknxworks.vaultctrl.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.flow.first

/**
 * For anything a page repeats by itself (a clock, a question to a server): call the result in the loop, and it waits
 * there while the app isn't on screen. The loop goes on as soon as you are back.
 */
@Composable
fun rememberOnScreen(): suspend () -> Unit {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return remember(lifecycle) { { lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) } } }
}
