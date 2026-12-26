package com.vknxworks.vaultctrl.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vknxworks.vaultctrl.R
import com.vknxworks.vaultctrl.container
import com.vknxworks.vaultctrl.data.bw.Folder
import com.vknxworks.vaultctrl.data.bw.Health
import com.vknxworks.vaultctrl.ui.common.changeError
import com.vknxworks.vaultctrl.ui.common.errorText
import com.vknxworks.vaultctrl.ui.common.plural
import com.vknxworks.vaultctrl.ui.common.toast
import com.vknxworks.vaultctrl.ui.components.ConfirmDialog
import com.vknxworks.vaultctrl.ui.components.CtrlSquareButton
import com.vknxworks.vaultctrl.ui.components.Group
import com.vknxworks.vaultctrl.ui.components.GroupRow
import com.vknxworks.vaultctrl.ui.components.MessageView
import com.vknxworks.vaultctrl.ui.components.NameDialog
import com.vknxworks.vaultctrl.ui.components.ScreenTopBar
import com.vknxworks.vaultctrl.ui.nav.ItemRoute
import com.vknxworks.vaultctrl.ui.nav.LocalNavigator
import com.vknxworks.vaultctrl.ui.theme.CtrlColors
import com.vknxworks.vaultctrl.ui.theme.Gutter
import com.vknxworks.vaultctrl.ui.vault.displayName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Folders: add, rename, delete (their items move to "No folder"). */
@Composable
fun FoldersScreen() {
    val context = LocalContext.current
    val c = context.container
    val scope = rememberCoroutineScope()
    val vault by c.vault.vault.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Folder?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Folder?>(null) }
    var busy by remember { mutableStateOf(false) }
    // A name that couldn't be saved comes back in the same box.
    var unsaved by remember { mutableStateOf<String?>(null) }
    // One "New folder" box, until it saved or was closed.
    var draft by remember { mutableStateOf(com.vknxworks.vaultctrl.data.bw.Draft()) }
    fun run(done: Int, failed: () -> Unit = {}, block: (com.vknxworks.vaultctrl.data.bw.Session) -> Unit) {
        busy = true
        scope.launch {
            try {
                c.vault.change(block)
                toast(context, done)
            } catch (e: Exception) {
                toast(context, changeError(context, R.string.couldnt_save, e))
                failed()
            } finally {
                busy = false
            }
        }
    }
    val folders = vault?.folders ?: emptyList()
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(stringResource(R.string.folders)) {
            if (busy) CircularProgressIndicator(Modifier.padding(10.dp), strokeWidth = 2.dp, color = CtrlColors.AccentText)
            CtrlSquareButton(Icons.Outlined.Add, stringResource(R.string.new_folder), onClick = { adding = true })
        }
        if (folders.isEmpty()) {
            MessageView(Icons.Outlined.Folder, stringResource(R.string.no_folders), stringResource(R.string.no_folders_body))
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
                Group {
                    folders.forEach { f ->
                        GroupRow(f.name, icon = Icons.Outlined.Folder, trailing = {
                            Row {
                                IconButton(onClick = { editing = f }) { Icon(Icons.Outlined.Edit, stringResource(R.string.rename), tint = CtrlColors.Muted) }
                                IconButton(onClick = { deleting = f }) { Icon(Icons.Outlined.Delete, stringResource(R.string.delete), tint = CtrlColors.Muted) }
                            }
                        })
                    }
                }
            }
        }
    }
    if (adding) NameDialog(stringResource(R.string.new_folder), unsaved ?: "", stringResource(R.string.add), onDismiss = { adding = false; unsaved = null; draft = com.vknxworks.vaultctrl.data.bw.Draft() }) { name ->
        adding = false
        unsaved = null
        run(R.string.folder_added, { unsaved = name; adding = true }) { it.saveFolder(null, name, draft) }
    }
    editing?.let { f ->
        NameDialog(stringResource(R.string.rename_folder), unsaved ?: f.name, stringResource(R.string.rename), onDismiss = { editing = null; unsaved = null }) { name ->
            editing = null
            unsaved = null
            run(R.string.folder_renamed, { unsaved = name; editing = f }) { it.saveFolder(f.id, name) }
        }
    }
    deleting?.let { f ->
        ConfirmDialog(stringResource(R.string.delete_name_q, f.name), stringResource(R.string.folder_delete_note), stringResource(R.string.delete), { deleting = null }) {
            deleting = null
            run(R.string.folder_deleted) { it.deleteFolder(f.id) }
        }
    }
}

/** Vault health: weak, reused and exposed passwords, and websites on plain http://. */
@Composable
fun HealthScreen() {
    val context = LocalContext.current
    val texts = LocalResources.current
    val c = context.container
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val vault by c.vault.vault.collectAsStateWithLifecycle()
    val items = vault?.items ?: emptyList()
    val email = c.vault.account()?.email ?: ""
    val weak = remember(items) { Health.weakItems(items, email).toMap() }
    val reused = remember(items) { Health.reusedItems(items).toMap() }
    val unsecured = remember(items) { Health.unsecuredItems(items).toSet() }
    var exposed by remember { mutableStateOf<Map<String, Long>?>(null) }
    var checking by remember { mutableStateOf<String?>(null) }
    val byId = items.associateBy { it.id }

    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(stringResource(R.string.vault_health))
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp)) {
            Text(stringResource(R.string.health_intro), style = MaterialTheme.typography.bodySmall, color = CtrlColors.Muted, modifier = Modifier.padding(horizontal = Gutter + 16.dp, vertical = 6.dp))
            Group(stringResource(R.string.exposed_passwords), footer = stringResource(R.string.hibp_note)) {
                val e = exposed
                when {
                    checking != null -> GroupRow(checking!!)
                    e == null -> GroupRow(stringResource(R.string.check_exposed_all), stringResource(R.string.not_checked_yet), icon = Icons.Outlined.HealthAndSafety, showChevron = true, onClick = {
                        val logins = items.filter { it.kind == 1 && it.deleted == null && it.login.password.isNotEmpty() && it.viewPassword }
                        checking = plural(context, logins.size, R.string.checking_n_one, R.string.checking_n_many)
                        scope.launch {
                            try {
                                // One request per distinct password (only the first 5 hex characters of its SHA-1 leave the phone).
                                val counts = withContext(Dispatchers.IO) {
                                    val byPw = logins.map { it.login.password }.distinct().associateWith { Health.pwnedCount(it) }
                                    logins.associate { it.id to (byPw[it.login.password] ?: 0L) }.filterValues { it > 0 }
                                }
                                exposed = counts
                            } catch (ex: Exception) {
                                toast(context, texts.getString(R.string.couldnt_check, errorText(context, ex)))
                            } finally {
                                checking = null
                            }
                        }
                    })
                    e.isEmpty() -> GroupRow(stringResource(R.string.no_exposed))
                    else -> {
                        GroupRow(plural(e.size, R.string.n_exposed_found_one, R.string.n_exposed_found_many))
                        e.forEach { (id, n) -> byId[id]?.let { it -> GroupRow(displayName(context, it), plural(n, R.string.exposed_times_one, R.string.exposed_times_many), showChevron = true, onClick = { nav.navigate(ItemRoute(id)) }) } }
                    }
                }
            }
            Group(stringResource(R.string.weak_passwords)) {
                if (weak.isEmpty()) GroupRow(stringResource(R.string.nothing_to_fix))
                weak.forEach { (id, score) ->
                    byId[id]?.let { GroupRow(displayName(context, it), stringResource(when (score) { 0 -> R.string.very_weak; 1 -> R.string.weak; else -> R.string.could_be_stronger }), showChevron = true, onClick = { nav.navigate(ItemRoute(id)) }) }
                }
            }
            Group(stringResource(R.string.reused_passwords), footer = stringResource(R.string.reused_footer)) {
                if (reused.isEmpty()) GroupRow(stringResource(R.string.nothing_to_fix))
                reused.forEach { (id, n) -> byId[id]?.let { GroupRow(displayName(context, it), plural(n, R.string.used_n_one, R.string.used_n_many), showChevron = true, onClick = { nav.navigate(ItemRoute(id)) }) } }
            }
            Group(stringResource(R.string.unsecured_websites), footer = stringResource(R.string.unsecured_footer)) {
                if (unsecured.isEmpty()) GroupRow(stringResource(R.string.nothing_to_fix))
                unsecured.forEach { id -> byId[id]?.let { GroupRow(displayName(context, it), stringResource(R.string.uses_http), showChevron = true, onClick = { nav.navigate(ItemRoute(id)) }) } }
            }
        }
    }
}
