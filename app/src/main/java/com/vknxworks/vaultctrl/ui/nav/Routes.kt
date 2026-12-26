package com.vknxworks.vaultctrl.ui.nav

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavHostController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable

// Tabs
@Serializable data object VaultRoute
@Serializable data object SendRoute
@Serializable data object GeneratorRoute

// Opened from the profile picture: the You page, and Settings from there
@Serializable data object YouRoute
@Serializable data object SettingsRoute
@Serializable data object FoldersRoute
@Serializable data object HealthRoute

/** "Your server says this vault is empty". */
@Serializable data object EmptyVaultRoute

/**
 * A filtered list of items: "type:<n>", "folder:<id>", "nofolder", "collection:<id>", "favorites", "trash", "codes",
 * "all" (search results). With [copy] from the saved copy, which can only be read.
 */
@Serializable data class ListRoute(val filter: String, val title: String = "", val copy: Boolean = false)

@Serializable data class ItemRoute(val id: String, val copy: Boolean = false)

/** The item editor: an existing item ([id]), a new one of [kind], or a clone of [cloneOf]. */
@Serializable data class EditRoute(val id: String = "", val kind: Int = 1, val cloneOf: String = "", val folderId: String = "")

@Serializable data class SendEditRoute(val id: String = "", val kind: Int = 0)

/** One place that knows where things open. */
class Navigator(val nav: NavHostController) {
    fun navigate(route: Any) = nav.navigate(route) { launchSingleTop = true }

    /** For a launcher shortcut: a page of its own, also when one like it (an editor) is open already. */
    fun open(route: Any) = nav.navigate(route)

    /** Whether an item or a Send is being written, on this page or under it. */
    fun writing(): Boolean = runCatching { nav.getBackStackEntry<EditRoute>() }.isSuccess || runCatching { nav.getBackStackEntry<SendEditRoute>() }.isSuccess

    /**
     * Back from a pushed screen. Ignored while a navigation is still running (a second tap, or Space on a still-focused
     * back button, arrives while the previous screen animates out) and on the root screen: popping the root left an
     * empty NavHost (a blank screen).
     */
    fun back() {
        if (shouldPop(nav.previousBackStackEntry != null, nav.currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED)) nav.popBackStack()
    }

    companion object {
        /** Whether Back may pop: there is a screen under this one, and this one has finished arriving. */
        fun shouldPop(hasPrevious: Boolean, currentResumed: Boolean): Boolean = hasPrevious && currentResumed
    }
}

val LocalNavigator = staticCompositionLocalOf<Navigator> { error("No navigator") }

/**
 * What a launcher shortcut asked for, done once the vault is unlocked (never on top of the lock screen): "new:<kind>",
 * "tab:generator", "tab:send", "search".
 */
object OpenRequests {
    val pending = MutableStateFlow<String?>(null)
}
