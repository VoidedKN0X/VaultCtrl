package com.vknxworks.vaultctrl.ui.vault

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vknxworks.vaultctrl.R
import com.vknxworks.vaultctrl.container
import com.vknxworks.vaultctrl.data.VaultManager
import com.vknxworks.vaultctrl.ui.common.toast
import com.vknxworks.vaultctrl.ui.components.ConfirmDialog
import com.vknxworks.vaultctrl.ui.components.Group
import com.vknxworks.vaultctrl.ui.components.GroupRow
import com.vknxworks.vaultctrl.ui.components.ScreenTopBar
import com.vknxworks.vaultctrl.ui.lock.RepromptDialog
import com.vknxworks.vaultctrl.ui.nav.EmptyVaultRoute
import com.vknxworks.vaultctrl.ui.nav.ListRoute
import com.vknxworks.vaultctrl.ui.nav.LocalNavigator
import com.vknxworks.vaultctrl.ui.theme.CtrlColors
import com.vknxworks.vaultctrl.ui.theme.Gutter
import kotlinx.coroutines.launch

private fun day(context: Context, unixSeconds: Long): String =
    DateUtils.formatDateTime(context, unixSeconds * 1000, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_ABBREV_MONTH)

/** On top of the list as long as there is a saved copy. */
@Composable
fun SavedCopyRow() {
    val context = LocalContext.current
    val nav = LocalNavigator.current
    val copy by context.container.vault.copy.collectAsStateWithLifecycle()
    val c = copy ?: return
    Group {
        GroupRow(
            stringResource(R.string.server_vault_empty),
            stringResource(R.string.copy_read_only) + if (c.savedAt > 0) " · " + day(context, c.savedAt) else "",
            icon = Icons.Outlined.CloudOff,
            showChevron = true,
            onClick = { nav.navigate(EmptyVaultRoute) },
        )
    }
}

/** The server says the vault is empty while the phone still had items: look at them, or take the server's vault. */
@Composable
fun EmptyVaultScreen() {
    val context = LocalContext.current
    val vm = context.container.vault
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val copy by vm.copy.collectAsStateWithLifecycle()
    var password by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val title = stringResource(R.string.copy_read_only)
    fun show() = nav.navigate(ListRoute("copy", title, copy = true))
    // Taken, or everything came back from the server.
    LaunchedEffect(copy == null) { if (copy == null) nav.back() }
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(stringResource(R.string.server_vault_empty))
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp)) {
            val c = copy ?: return@Column
            val settings by context.container.settings.settings.collectAsStateWithLifecycle()
            Text(
                (if (c.items >= 0) stringResource(R.string.server_vault_empty_body, day(context, c.savedAt)) else stringResource(R.string.copy_shut)) +
                    if (settings.timeoutAction == "logout") " " + stringResource(R.string.copy_only_locks) else "",
                style = MaterialTheme.typography.bodyMedium,
                color = CtrlColors.Muted,
                modifier = Modifier.padding(horizontal = Gutter + 16.dp, vertical = 8.dp),
            )
            Group {
                if (c.items >= 0) GroupRow(
                    stringResource(R.string.copy_show),
                    icon = Icons.Outlined.Inventory2,
                    showChevron = true,
                    onClick = { scope.launch { if (vm.openCopy()) show() else password = true } },
                )
                GroupRow(stringResource(R.string.copy_use_server), icon = Icons.Outlined.CloudDone, titleColor = CtrlColors.Error, onClick = { confirm = true })
            }
        }
    }
    if (password) RepromptDialog(R.string.copy_old_password, check = vm::openCopy, onDismiss = { password = false }) {
        password = false
        show()
    }
    if (confirm) ConfirmDialog(stringResource(R.string.copy_use_server), stringResource(R.string.copy_delete_q), stringResource(R.string.delete), { confirm = false }) {
        confirm = false
        scope.launch { if (!vm.dropCopy()) toast(context, R.string.not_saved) }
    }
}

/** The vault a page shows: the one in use, or the saved copy (opened again when the page came back without it). */
@Composable
fun shownVault(vm: VaultManager, copy: Boolean): com.vknxworks.vaultctrl.data.bw.Vault? {
    val vault by (if (copy) vm.copyVault else vm.vault).collectAsStateWithLifecycle()
    LaunchedEffect(copy) { if (copy && vm.copyVault.value == null) vm.openCopy() }
    return vault
}
