package com.vknxworks.vaultctrl.ui.vault

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOff
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vknxworks.vaultctrl.R
import com.vknxworks.vaultctrl.container
import com.vknxworks.vaultctrl.data.VaultManager
import com.vknxworks.vaultctrl.data.bw.Item
import com.vknxworks.vaultctrl.data.bw.ItemType
import com.vknxworks.vaultctrl.ui.common.errorText
import com.vknxworks.vaultctrl.ui.common.plural
import com.vknxworks.vaultctrl.ui.common.toast
import com.vknxworks.vaultctrl.ui.common.whenText
import com.vknxworks.vaultctrl.ui.components.CtrlBottomSheet
import com.vknxworks.vaultctrl.ui.components.CtrlSquareButton
import com.vknxworks.vaultctrl.ui.components.CtrlTextField
import com.vknxworks.vaultctrl.ui.components.Group
import com.vknxworks.vaultctrl.ui.components.GroupRow
import com.vknxworks.vaultctrl.ui.components.MessageView
import com.vknxworks.vaultctrl.ui.components.TabTitle
import com.vknxworks.vaultctrl.ui.components.bottomClearance
import com.vknxworks.vaultctrl.ui.nav.EditRoute
import com.vknxworks.vaultctrl.ui.nav.ItemRoute
import com.vknxworks.vaultctrl.ui.nav.ListRoute
import com.vknxworks.vaultctrl.ui.nav.LocalNavigator
import com.vknxworks.vaultctrl.ui.nav.VaultRoute
import com.vknxworks.vaultctrl.ui.nav.rememberTabListState
import com.vknxworks.vaultctrl.ui.theme.CtrlColors
import com.vknxworks.vaultctrl.ui.theme.Gutter

/**
 * The vault tab, laid out like the Bitwarden mobile app: search, favourites, item types with counts, verification
 * codes, folders, collections, items without a folder, trash.
 */
@Composable
fun VaultScreen() {
    val context = LocalContext.current
    val texts = LocalResources.current
    val c = context.container
    val nav = LocalNavigator.current
    val vault by c.vault.vault.collectAsStateWithLifecycle()
    val syncing by c.vault.syncing.collectAsStateWithLifecycle()
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var newSheet by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        c.vault.messages.collect { m ->
            when (m) {
                VaultManager.MSG_SYNCED -> toast(context, R.string.vault_synced)
                VaultManager.MSG_OFFLINE -> toast(context, texts.getString(R.string.couldnt_sync, texts.getString(R.string.err_unreachable)))
                VaultManager.MSG_SESSION_ENDED -> toast(context, R.string.err_session_ended)
                VaultManager.MSG_NOT_SAVED -> toast(context, R.string.not_saved)
                else -> toast(context, texts.getString(R.string.couldnt_sync, errorText(context, Exception(m))))
            }
        }
    }

    val v = vault
    val live = remember(v) { v?.items?.filter { it.deleted == null } ?: emptyList() }
    val results = remember(v, query) { if (query.isBlank()) emptyList() else live.filter { it.matches(query) } }
    val account = c.vault.account()

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.statusBarsPadding()) {
            TabTitle(stringResource(R.string.tab_vault), trailing = {
                if (syncing) CircularProgressIndicator(Modifier.padding(10.dp), strokeWidth = 2.dp, color = CtrlColors.AccentText)
                else CtrlSquareButton(Icons.Outlined.Sync, stringResource(R.string.sync_now), onClick = { c.vault.sync() })
                CtrlSquareButton(Icons.Outlined.Add, stringResource(R.string.new_), onClick = { newSheet = true })
            })
        }
        CtrlTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(stringResource(R.string.search_hint)) },
            leadingIcon = { Icon(Icons.Outlined.Search, null) },
            trailingIcon = if (query.isNotEmpty()) ({ IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, stringResource(R.string.clear)) } }) else null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 4.dp),
        )
        if (v == null) {
            Box(Modifier.fillMaxSize()) { CircularProgressIndicator(Modifier.padding(48.dp), color = CtrlColors.AccentText) }
            return@Column
        }
        if (query.isNotBlank()) {
            LazyColumn(state = rememberTabListState(VaultRoute), modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item { Text(plural(results.size, R.string.n_result, R.string.n_results), style = MaterialTheme.typography.bodySmall, color = CtrlColors.Muted, modifier = Modifier.padding(horizontal = Gutter + 16.dp, vertical = 8.dp)) }
                item { if (results.isEmpty()) MessageView(Icons.Outlined.Search, stringResource(R.string.no_matches)) }
                items(results, key = { it.id }) { ItemRow(it) { nav.navigate(ItemRoute(it.id)) } }
                item { Box(Modifier.bottomClearance()) }
            }
            return@Column
        }
        val copy by c.vault.copy.collectAsStateWithLifecycle()
        if (copy == null && live.isEmpty() && v.items.none { it.deleted != null }) {
            MessageView(Icons.Outlined.Inventory2, stringResource(R.string.vault_empty), stringResource(R.string.vault_empty_body), Modifier.bottomClearance(), stringResource(R.string.new_), onAction = { newSheet = true })
        } else {
            LazyColumn(state = rememberTabListState(VaultRoute), modifier = Modifier.fillMaxSize()) {
                item { SavedCopyRow() }
                item {
                    if (account != null && account.lastSync > 0 && !syncing) {
                        Text(stringResource(R.string.synced_when, whenText(account.lastSync)), style = MaterialTheme.typography.bodySmall, color = CtrlColors.Muted, modifier = Modifier.padding(horizontal = Gutter + 16.dp, vertical = 4.dp))
                    }
                }
                val favs = live.filter { it.favorite }
                if (favs.isNotEmpty()) item {
                    Group(stringResource(R.string.favourites)) { favs.forEach { ItemRow(it) { nav.navigate(ItemRoute(it.id)) } } }
                }
                item {
                    Group(stringResource(R.string.types)) {
                        val kinds = listOf(ItemType.LOGIN, ItemType.CARD, ItemType.IDENTITY, ItemType.NOTE, ItemType.SSH_KEY) +
                            listOf(ItemType.BANK_ACCOUNT, ItemType.DRIVERS_LICENSE, ItemType.PASSPORT).filter { k -> live.any { it.kind == k } }
                        kinds.forEach { k ->
                            GroupRow(typePlural(context, k), icon = typeIcon(k), value = live.count { it.kind == k }.toString(), onClick = { nav.navigate(ListRoute("type:$k", typePlural(context, k))) })
                        }
                        if (settings.showTotpInList) {
                            val n = live.count { it.kind == ItemType.LOGIN && it.login.totp.isNotEmpty() }
                            GroupRow(stringResource(R.string.verification_codes), icon = Icons.Outlined.Pin, value = n.toString(), onClick = { nav.navigate(ListRoute("codes", texts.getString(R.string.verification_codes))) })
                        }
                    }
                }
                item {
                    Group(stringResource(R.string.folders)) {
                        v.folders.forEach { f ->
                            GroupRow(f.name.ifEmpty { texts.getString(R.string.no_name) }, icon = Icons.Outlined.Folder, value = live.count { it.folderId == f.id }.toString(), onClick = { nav.navigate(ListRoute("folder:${f.id}", f.name)) })
                        }
                        GroupRow(stringResource(R.string.no_folder), icon = Icons.Outlined.FolderOff, value = live.count { it.folderId == null && it.orgId == null }.toString(), onClick = { nav.navigate(ListRoute("nofolder", texts.getString(R.string.no_folder))) })
                    }
                }
                if (v.collections.isNotEmpty()) item {
                    Group(stringResource(R.string.collections)) {
                        v.collections.forEach { col ->
                            GroupRow(col.name.ifEmpty { texts.getString(R.string.no_name) }, icon = Icons.Outlined.Inventory2, value = live.count { col.id in it.collectionIds }.toString(), onClick = { nav.navigate(ListRoute("collection:${col.id}", col.name)) })
                        }
                    }
                }
                item {
                    Group {
                        GroupRow(stringResource(R.string.trash), icon = Icons.Outlined.Delete, value = v.items.count { it.deleted != null }.toString(), onClick = { nav.navigate(ListRoute("trash", texts.getString(R.string.trash))) })
                    }
                }
                if (account != null && account.lastSync == 0L) item {
                    Group { GroupRow(stringResource(R.string.not_synced), icon = Icons.Outlined.WifiOff) }
                }
                item { Box(Modifier.bottomClearance()) }
            }
        }
    }
    if (newSheet) NewItemSheet(onDismiss = { newSheet = false }) { kind -> newSheet = false; nav.navigate(EditRoute(kind = kind)) }
}

@Composable
fun NewItemSheet(onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val context = LocalContext.current
    CtrlBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(stringResource(R.string.new_item), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            listOf(ItemType.LOGIN, ItemType.CARD, ItemType.IDENTITY, ItemType.NOTE, ItemType.SSH_KEY).forEach { k ->
                GroupRow(typeName(context, k), icon = typeIcon(k), onClick = { onPick(k) })
            }
        }
    }
}

/** Items for a [filter] (see [ListRoute]). */
fun filterItems(items: List<Item>, filter: String): List<Item> = when {
    filter == "trash" -> items.filter { it.deleted != null }
    // The saved copy: everything, what was in the trash last.
    filter == "copy" -> items.sortedBy { it.deleted != null }
    filter == "all" -> items.filter { it.deleted == null }
    filter == "favorites" -> items.filter { it.deleted == null && it.favorite }
    filter == "nofolder" -> items.filter { it.deleted == null && it.folderId == null && it.orgId == null }
    filter == "codes" -> items.filter { it.deleted == null && it.kind == ItemType.LOGIN && it.login.totp.isNotEmpty() }
    filter.startsWith("type:") -> filter.removePrefix("type:").toIntOrNull().let { k -> items.filter { it.deleted == null && it.kind == k } }
    filter.startsWith("folder:") -> filter.removePrefix("folder:").let { f -> items.filter { it.deleted == null && it.folderId == f } }
    filter.startsWith("collection:") -> filter.removePrefix("collection:").let { col -> items.filter { it.deleted == null && col in it.collectionIds } }
    else -> emptyList()
}
