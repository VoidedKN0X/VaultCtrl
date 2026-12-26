package com.vknxworks.vaultctrl.ui.nav

import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import com.vknxworks.vaultctrl.data.VaultManager
import com.vknxworks.vaultctrl.ui.common.errorText
import com.vknxworks.vaultctrl.ui.common.toast
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.vknxworks.vaultctrl.R
import com.vknxworks.vaultctrl.container
import com.vknxworks.vaultctrl.ui.components.CtrlBottomBar
import com.vknxworks.vaultctrl.ui.components.LocalBottomClearance
import com.vknxworks.vaultctrl.ui.components.TabItem
import com.vknxworks.vaultctrl.ui.generator.GeneratorScreen
import com.vknxworks.vaultctrl.ui.send.SendEditScreen
import com.vknxworks.vaultctrl.ui.send.SendScreen
import com.vknxworks.vaultctrl.ui.settings.FoldersScreen
import com.vknxworks.vaultctrl.ui.settings.HealthScreen
import com.vknxworks.vaultctrl.ui.settings.SettingsScreen
import com.vknxworks.vaultctrl.ui.settings.YouScreen
import com.vknxworks.vaultctrl.ui.theme.CtrlColors
import com.vknxworks.vaultctrl.ui.theme.LocalCtrlColors
import com.vknxworks.vaultctrl.ui.theme.PulseStatusBar
import com.vknxworks.vaultctrl.ui.theme.islandSource
import com.vknxworks.vaultctrl.ui.theme.pulseBackground
import com.vknxworks.vaultctrl.ui.theme.pulseGlow
import com.vknxworks.vaultctrl.ui.vault.EditScreen
import com.vknxworks.vaultctrl.ui.vault.EmptyVaultScreen
import com.vknxworks.vaultctrl.ui.vault.ItemListScreen
import com.vknxworks.vaultctrl.ui.vault.ItemScreen
import com.vknxworks.vaultctrl.ui.vault.VaultScreen

/** How a sync went, on every page: "Sync now" is on the You page as well. */
@Composable
private fun VaultMessages(vault: VaultManager) {
    val context = LocalContext.current
    val texts = LocalResources.current
    LaunchedEffect(Unit) {
        vault.messages.collect { m ->
            when (m) {
                VaultManager.MSG_SYNCED -> toast(context, R.string.vault_synced)
                VaultManager.MSG_OFFLINE -> toast(context, texts.getString(R.string.couldnt_sync, texts.getString(R.string.err_unreachable)))
                VaultManager.MSG_SESSION_ENDED -> toast(context, R.string.err_session_ended)
                VaultManager.MSG_NOT_SAVED -> toast(context, R.string.not_saved)
                else -> toast(context, texts.getString(R.string.couldnt_sync, errorText(context, Exception(m))))
            }
        }
    }
}

/** The unlocked app. Locking removes it from the screen entirely, so every screen closes with the keys. */
@Composable
fun AppRoot() {
    Surface(Modifier.fillMaxSize().pulseBackground(), color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground) {
        MainScaffold()
    }
}

private data class TopDest(val route: Any, @StringRes val label: Int, val icon: ImageVector, val selectedIcon: ImageVector)

@Composable
private fun TopDest.item(): TabItem = TabItem(stringResource(label), icon, selectedIcon)

/** Only content tabs: Settings and About open from the profile picture. */
private val topDestinations = listOf(
    TopDest(VaultRoute, R.string.tab_vault, Icons.Outlined.Shield, Icons.Filled.Shield),
    TopDest(SendRoute, R.string.tab_send, Icons.AutoMirrored.Outlined.Send, Icons.AutoMirrored.Filled.Send),
    TopDest(GeneratorRoute, R.string.tab_generator, Icons.Outlined.Autorenew, Icons.Filled.Autorenew),
)

@Composable
private fun MainScaffold() {
    val navController = rememberNavController()
    val navigator = remember(navController) { Navigator(navController) }
    val backStack by navController.currentBackStackEntryAsState()
    val dest = backStack?.destination
    val selectedIndex = topDestinations.indexOfFirst { top -> dest?.hierarchy?.any { it.hasRoute(top.route::class) } == true }

    fun selectTab(i: Int) {
        // The tab you're already on: back to the top of its page.
        if (i == selectedIndex) {
            TabReselect.fire(topDestinations[i].route)
            return
        }
        navController.navigate(topDestinations[i].route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    // Launcher shortcuts, once unlocked.
    val request by OpenRequests.pending.collectAsStateWithLifecycle()
    LaunchedEffect(request) {
        val r = request ?: return@LaunchedEffect
        OpenRequests.pending.value = null
        when {
            // While something is being written the tab goes on top of it, and Back returns to what you typed.
            r == "tab:generator" -> if (navigator.writing()) navigator.navigate(GeneratorRoute) else selectTab(2)
            r == "tab:send" -> if (navigator.writing()) navigator.navigate(SendRoute) else selectTab(1)
            r == "search" -> navigator.navigate(ListRoute("all"))
            r.startsWith("new:") -> navigator.open(EditRoute(kind = r.removePrefix("new:").toIntOrNull() ?: 1))
        }
    }

    // Only here, with the vault open. Starting over is nothing for whoever finds the phone.
    val settingsHere = androidx.compose.ui.platform.LocalContext.current.container.settings
    val vaultHere = androidx.compose.ui.platform.LocalContext.current.container.vault
    com.vknxworks.vaultctrl.ui.components.SettingsNotice(settingsHere.safe) {
        // "Never" is gone with the old settings, and so is the copy of the key it was for.
        settingsHere.known()?.let { vaultHere.timeoutChanged(it.vaultTimeout) }
    }
    com.vknxworks.vaultctrl.ui.components.NotSavedNotice(settingsHere.notSaved)

    VaultMessages(vaultHere)

    // After a login with key-stretching settings below Bitwarden's defaults: say so once, with what to do.
    val adviceVault = androidx.compose.ui.platform.LocalContext.current.container.vault
    val kdfAdvice by adviceVault.kdfAdvice.collectAsStateWithLifecycle()
    kdfAdvice?.let { k ->
        com.vknxworks.vaultctrl.ui.components.CtrlAlertDialog(
            onDismissRequest = { adviceVault.kdfAdvice.value = null },
            title = { Text(stringResource(R.string.kdf_advice_title), style = MaterialTheme.typography.titleLarge) },
            text = { Text(stringResource(R.string.kdf_advice_body, com.vknxworks.vaultctrl.data.bw.KdfGuard.describe(k))) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { adviceVault.kdfAdvice.value = null }) { Text(stringResource(R.string.kdf_advice_ok)) } },
        )
    }

    // A login that couldn't be saved is gone when VaultCtrl closes: said here, where it can't be missed.
    val notKept by adviceVault.notKept.collectAsStateWithLifecycle()
    var notKeptSeen by remember { mutableStateOf(false) }
    var keeping by remember { mutableStateOf(false) }
    val keepScope = androidx.compose.runtime.rememberCoroutineScope()
    val here = androidx.compose.ui.platform.LocalContext.current
    notKept?.takeIf { !notKeptSeen }?.let { why ->
        com.vknxworks.vaultctrl.ui.components.CtrlAlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.not_kept_title), style = MaterialTheme.typography.titleLarge) },
            text = { Text(stringResource(if (why == com.vknxworks.vaultctrl.data.VaultStore.Kept.NO_ANSWER) R.string.not_kept_busy else R.string.not_kept_disk)) },
            confirmButton = {
                androidx.compose.material3.TextButton(enabled = !keeping, onClick = {
                    keeping = true
                    keepScope.launch {
                        val ok = adviceVault.keepAgain()
                        keeping = false
                        com.vknxworks.vaultctrl.ui.common.toast(here, if (ok) R.string.kept_now else R.string.not_saved)
                    }
                }) { Text(stringResource(R.string.unreadable_try)) }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { notKeptSeen = true }) { Text(stringResource(R.string.not_kept_later)) } },
        )
    }

    val shelf = remember(navController) { EditorShelf() }
    CompositionLocalProvider(LocalNavigator provides navigator, LocalEditorShelf provides shelf) {
        // One navigation host for both layouts: turning the phone keeps the page you were on, with what you typed.
        val host = remember(navController) { androidx.compose.runtime.movableContentOf { AppNavHost(navController) } }
        BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).pulseGlow(LocalCtrlColors.current.isDark).windowInsetsPadding(sideInsets())) {
            if (maxWidth >= 600.dp) {
                Row(Modifier.fillMaxSize()) {
                    NavigationRail(containerColor = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground, modifier = Modifier.fillMaxHeight().statusBarsPadding()) {
                        Spacer(Modifier.weight(1f))
                        topDestinations.forEachIndexed { i, d ->
                            val top = d.item()
                            val selected = i == selectedIndex
                            NavigationRailItem(
                                selected = selected,
                                onClick = { selectTab(i) },
                                icon = { Icon(if (selected) top.selectedIcon else top.icon, contentDescription = top.label) },
                                label = { Text(top.label) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = CtrlColors.OnAccent,
                                    selectedTextColor = CtrlColors.Text,
                                    indicatorColor = CtrlColors.Accent,
                                    unselectedIconColor = CtrlColors.Muted,
                                    unselectedTextColor = CtrlColors.Muted,
                                ),
                            )
                        }
                        Spacer(Modifier.weight(1f))
                    }
                    Box(Modifier.weight(1f).fillMaxHeight().navigationBarsPadding()) { host() }
                }
            } else {
                PhoneLayout(host, showTabs = selectedIndex >= 0, selectedIndex = selectedIndex, onSelect = ::selectTab)
            }
            PulseStatusBar(LocalCtrlColors.current.isDark)
        }
    }
}

/** Phones: content runs edge to edge and scrolls under the floating bottom bar, shown on the main tabs. */
@Composable
private fun PhoneLayout(host: @Composable () -> Unit, showTabs: Boolean, selectedIndex: Int, onSelect: (Int) -> Unit) {
    val density = LocalDensity.current
    var overlayHeight by remember { mutableStateOf(0.dp) }
    CompositionLocalProvider(LocalBottomClearance provides if (showTabs) overlayHeight else 0.dp) {
        Box(Modifier.fillMaxSize()) {
            host()
            AnimatedVisibility(
                visible = showTabs,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
                modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { overlayHeight = with(density) { it.height.toDp() } },
            ) {
                Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 12.dp)) {
                    CtrlBottomBar(items = topDestinations.map { it.item() }, selectedIndex = selectedIndex, onSelect = onSelect)
                }
            }
        }
    }
}

@Composable
private fun AppNavHost(navController: NavHostController) {
    NavHost(navController, startDestination = VaultRoute, modifier = Modifier.islandSource()) {
        composable<VaultRoute> { VaultScreen() }
        composable<SendRoute> { SendScreen() }
        composable<GeneratorRoute> { GeneratorScreen() }
        composable<YouRoute> { YouScreen() }
        composable<SettingsRoute> { SettingsScreen() }
        composable<FoldersRoute> { FoldersScreen() }
        composable<HealthRoute> { HealthScreen() }
        composable<ListRoute> { ItemListScreen(it.toRoute<ListRoute>()) }
        composable<ItemRoute> { it.toRoute<ItemRoute>().let { r -> ItemScreen(r.id, r.copy) } }
        composable<EmptyVaultRoute> { EmptyVaultScreen() }
        composable<EditRoute> { EditScreen(it.toRoute<EditRoute>()) }
        composable<SendEditRoute> { SendEditScreen(it.toRoute<SendEditRoute>()) }
    }
}

/**
 * Sideways, the navigation buttons and the camera cutout sit at the left or right edge: the screens keep clear of
 * them (the background still runs edge to edge).
 */
@Composable
private fun sideInsets(): androidx.compose.foundation.layout.WindowInsets =
    androidx.compose.foundation.layout.WindowInsets.navigationBars.union(androidx.compose.foundation.layout.WindowInsets.displayCutout)
        .only(androidx.compose.foundation.layout.WindowInsetsSides.Horizontal)
