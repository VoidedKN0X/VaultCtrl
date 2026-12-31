package com.vknxworks.vaultctrl.ui.send

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.WarningAmber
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vknxworks.vaultctrl.R
import com.vknxworks.vaultctrl.container
import com.vknxworks.vaultctrl.data.bw.Dates
import com.vknxworks.vaultctrl.data.bw.Draft
import com.vknxworks.vaultctrl.data.bw.Send
import com.vknxworks.vaultctrl.ui.common.ValueRow
import com.vknxworks.vaultctrl.ui.common.dateText
import com.vknxworks.vaultctrl.ui.common.changeError
import com.vknxworks.vaultctrl.ui.common.toast
import com.vknxworks.vaultctrl.ui.components.ChoiceInput
import com.vknxworks.vaultctrl.ui.components.ConfirmDialog
import com.vknxworks.vaultctrl.ui.components.CtrlBottomSheet
import com.vknxworks.vaultctrl.ui.components.CtrlSquareButton
import com.vknxworks.vaultctrl.ui.components.CtrlTextField
import com.vknxworks.vaultctrl.ui.components.FieldHeading
import com.vknxworks.vaultctrl.ui.components.FieldNote
import com.vknxworks.vaultctrl.ui.components.Group
import com.vknxworks.vaultctrl.ui.components.GroupRow
import com.vknxworks.vaultctrl.ui.components.MessageView
import com.vknxworks.vaultctrl.ui.components.PickerField
import com.vknxworks.vaultctrl.ui.components.ScreenTopBar
import com.vknxworks.vaultctrl.ui.components.SwitchInput
import com.vknxworks.vaultctrl.ui.components.TabTitle
import com.vknxworks.vaultctrl.ui.components.WarningCard
import com.vknxworks.vaultctrl.ui.components.bottomClearance
import com.vknxworks.vaultctrl.ui.login.PasswordField
import com.vknxworks.vaultctrl.ui.nav.LocalNavigator
import com.vknxworks.vaultctrl.ui.nav.rememberEditorPage
import com.vknxworks.vaultctrl.ui.nav.typed
import com.vknxworks.vaultctrl.ui.nav.SendEditRoute
import com.vknxworks.vaultctrl.ui.nav.SendRoute
import com.vknxworks.vaultctrl.ui.nav.rememberTabListState
import com.vknxworks.vaultctrl.ui.theme.CtrlColors
import com.vknxworks.vaultctrl.ui.theme.Gutter
import com.vknxworks.vaultctrl.ui.vault.MAX_FILE
import com.vknxworks.vaultctrl.ui.vault.readUpTo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Sends: end-to-end encrypted texts and files behind a link that deletes itself. */
@Composable
fun SendScreen() {
    val context = LocalContext.current
    val c = context.container
    val nav = LocalNavigator.current
    val vault by c.vault.vault.collectAsStateWithLifecycle()
    var newSheet by remember { mutableStateOf(false) }
    val sends = vault?.sends ?: emptyList()
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.statusBarsPadding()) {
            TabTitle(stringResource(R.string.tab_send), trailing = { CtrlSquareButton(Icons.Outlined.Add, stringResource(R.string.new_), onClick = { newSheet = true }) })
        }
        if (sends.isEmpty()) {
            MessageView(Icons.AutoMirrored.Outlined.Send, stringResource(R.string.no_sends), stringResource(R.string.no_sends_body), Modifier.bottomClearance(), stringResource(R.string.new_), onAction = { newSheet = true })
        } else {
            LazyColumn(state = rememberTabListState(SendRoute), modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 8.dp)) {
                item { Text(stringResource(R.string.send_intro), style = MaterialTheme.typography.bodySmall, color = CtrlColors.Muted, modifier = Modifier.padding(horizontal = Gutter + 16.dp, vertical = 4.dp)) }
                for ((title, kind) in listOf(R.string.text to 0, R.string.file to 1)) {
                    val list = sends.filter { it.kind == kind }
                    if (list.isNotEmpty()) item {
                        Group(stringResource(title)) { list.forEach { s -> SendRow(s) { nav.navigate(SendEditRoute(id = s.id, kind = s.kind)) } } }
                    }
                }
                item { Box(Modifier.bottomClearance()) }
            }
        }
    }
    if (newSheet) {
        CtrlBottomSheet(onDismissRequest = { newSheet = false }) {
            Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
                GroupRow(stringResource(R.string.new_text_send), icon = Icons.Outlined.Description, onClick = { newSheet = false; nav.navigate(SendEditRoute(kind = 0)) })
                GroupRow(stringResource(R.string.new_file_send), icon = Icons.Outlined.AttachFile, onClick = { newSheet = false; nav.navigate(SendEditRoute(kind = 1)) })
            }
        }
    }
}

private fun state(context: android.content.Context, s: Send): String? {
    val now = Dates.now()
    return when {
        s.disabled -> context.getString(R.string.disabled)
        s.expiration != null && (Dates.parse(s.expiration) ?: Long.MAX_VALUE) < now -> context.getString(R.string.expired)
        s.maxAccess != null && s.accessCount >= s.maxAccess -> context.getString(R.string.max_views_reached)
        else -> null
    }
}

@Composable
private fun SendRow(s: Send, onOpen: () -> Unit) {
    val context = LocalContext.current
    val texts = LocalResources.current
    val c = context.container
    val sub = listOfNotNull(state(context, s), if (s.hasPassword) texts.getString(R.string.password) else null, texts.getString(R.string.deletes_on, dateText(context, s.deletion))).joinToString(" · ")
    GroupRow(
        s.name.ifEmpty { texts.getString(if (s.broken) R.string.unreadable_name else R.string.no_name) },
        sub,
        icon = if (s.kind == 1) Icons.Outlined.AttachFile else Icons.Outlined.Description,
        onClick = onOpen,
        trailing = {
            if (!s.broken) IconButton(onClick = { c.copy(c.vault.session?.sendLink(s) ?: return@IconButton, false); toast(context, R.string.link_copied) }) {
                Icon(Icons.Outlined.Link, stringResource(R.string.copy_link), tint = CtrlColors.Muted)
            }
        },
    )
}

private val DELETION = listOf(3600L to R.string.one_hour, 86400L to R.string.one_day, 2 * 86400L to R.string.two_days, 3 * 86400L to R.string.three_days, 7 * 86400L to R.string.seven_days, 14 * 86400L to R.string.fourteen_days, 30 * 86400L to R.string.thirty_days)

/** A Send: its link and details (when it exists), and every option to change. */
@Composable
fun SendEditScreen(route: SendEditRoute) {
    val context = LocalContext.current
    val texts = LocalResources.current
    val c = context.container
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val vault by c.vault.vault.collectAsStateWithLifecycle()
    val page = rememberEditorPage()
    val original = page.typed("original") { vault?.sends?.firstOrNull { it.id == route.id } }.value
    val isNew = original == null
    var s by page.typed("send") { original ?: Send(kind = route.kind) }
    var deletion by page.typed("deletion") { if (isNew) 7 * 86400L else -1L }
    var expiration by page.typed("expiration") { if (original?.expiration != null) -1L else 0L }
    var maxViews by page.typed("views") { original?.maxAccess?.toString() ?: "" }
    var password by page.typed("password") { "" }
    val draft = remember(page) { page.keep("draft") { Draft() } }
    var file by page.typed<Pair<String, ByteArray>?>("file") { null }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val (name, data) = withContext(Dispatchers.IO) { runCatching { readUpTo(context, uri, MAX_FILE) }.getOrDefault("file" to null) }
            if (data == null) toast(context, R.string.files_max) else file = name to data
        }
    }

    fun save() {
        if (s.name.isBlank()) { error = texts.getString(R.string.give_it_a_name); return }
        if (isNew && s.kind == 1 && file == null) { error = texts.getString(R.string.choose_a_file); return }
        val now = Dates.now()
        val toSave = s.copy(
            name = s.name.trim(),
            deletion = if (deletion > 0) Dates.iso(now + deletion) else s.deletion,
            expiration = when {
                expiration == 0L -> null
                expiration > 0 -> Dates.iso(now + expiration)
                else -> s.expiration
            },
            maxAccess = maxViews.trim().toLongOrNull()?.takeIf { it > 0 },
        )
        busy = true
        error = null
        scope.launch {
            try {
                val saved = c.vault.change { it.saveSend(toSave, file, password, draft) }
                c.copy(c.vault.session?.sendLink(saved) ?: "", false)
                toast(context, R.string.send_saved_link_copied)
                nav.back()
            } catch (e: Exception) {
                error = changeError(context, R.string.couldnt_save, e)
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(stringResource(if (!isNew) R.string.edit_send else if (route.kind == 0) R.string.new_text_send else R.string.new_file_send)) {
            if (busy) CircularProgressIndicator(Modifier.padding(10.dp), strokeWidth = 2.dp, color = CtrlColors.AccentText)
            else {
                if (!isNew) CtrlSquareButton(Icons.Outlined.MoreVert, stringResource(R.string.more), onClick = { menu = true })
                if (original?.broken != true) CtrlSquareButton(Icons.Outlined.Check, stringResource(R.string.save), onClick = ::save)
            }
        }
        Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            if (original != null && !original.broken) {
                Group(stringResource(R.string.send)) {
                    ValueRow(stringResource(R.string.link), c.vault.session?.sendLink(original) ?: "", copied = stringResource(R.string.link_copied))
                    GroupRow(stringResource(R.string.views), original.maxAccess?.let { m -> texts.getString(R.string.count_of_max, original.accessCount, m) } ?: original.accessCount.toString())
                    if (original.kind == 1) GroupRow(stringResource(R.string.file), "${original.fileName} · ${original.fileSize}")
                    state(context, original)?.let { GroupRow(it) }
                }
            }
            if (original?.broken == true) WarningCard(stringResource(R.string.item_broken), Icons.Outlined.WarningAmber, Modifier.padding(horizontal = Gutter, vertical = 6.dp))
            else Column(Modifier.padding(horizontal = Gutter), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                error?.let { Text(it, color = CtrlColors.Error) }
                FieldHeading(stringResource(R.string.send))
                CtrlTextField(value = s.name, onValueChange = { s = s.copy(name = it) }, label = { Text(stringResource(R.string.name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (s.kind == 0) {
                    CtrlTextField(value = s.text, onValueChange = { s = s.copy(text = it) }, label = { Text(stringResource(R.string.text)) }, minLines = 4, modifier = Modifier.fillMaxWidth())
                    SwitchInput(stringResource(R.string.hide_text_default), s.hidden, stringResource(R.string.recipients_tap)) { s = s.copy(hidden = it) }
                } else if (isNew) {
                    PickerField(stringResource(R.string.choose_a_file), file?.first ?: stringResource(R.string.at_most_100mb), onClick = { c.vault.expectReturn(); pick.launch(arrayOf("*/*")) }, icon = Icons.Outlined.AttachFile)
                }
                FieldHeading(stringResource(R.string.options))
                val delOptions = (if (isNew) emptyList() else listOf(-1L to dateText(context, original.deletion))) + DELETION.map { (secs, id) -> secs to texts.getString(id) }
                ChoiceInput(stringResource(R.string.deletion_date), delOptions, deletion) { deletion = it }
                val expOptions = listOf(0L to texts.getString(R.string.never)) + (if (original?.expiration != null) listOf(-1L to dateText(context, original.expiration)) else emptyList()) + DELETION.map { (secs, id) -> secs to texts.getString(id) }
                ChoiceInput(stringResource(R.string.expiration_date), expOptions, expiration) { expiration = it }
                CtrlTextField(
                    value = maxViews,
                    onValueChange = { v -> if (v.all { it.isDigit() } && v.length <= 6) maxViews = v },
                    label = { Text(stringResource(R.string.maximum_views)) },
                    placeholder = { Text(stringResource(R.string.no_limit)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                FieldNote(stringResource(R.string.no_limit))
                PasswordField(password, { password = it }, stringResource(if (s.hasPassword) R.string.new_password_keep else R.string.password_optional))
                CtrlTextField(value = s.notes, onValueChange = { s = s.copy(notes = it) }, label = { Text(stringResource(R.string.private_notes)) }, minLines = 2, modifier = Modifier.fillMaxWidth())
                SwitchInput(stringResource(R.string.hide_my_email), s.hideEmail) { s = s.copy(hideEmail = it) }
                SwitchInput(stringResource(R.string.disable_send), s.disabled, stringResource(R.string.disable_send_sub)) { s = s.copy(disabled = it) }
            }
        }
    }
    if (menu && original != null) {
        CtrlBottomSheet(onDismissRequest = { menu = false }) {
            Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
                if (s.hasPassword && !original.broken) GroupRow(stringResource(R.string.remove_password), icon = Icons.Outlined.LockOpen, onClick = {
                    menu = false
                    busy = true
                    scope.launch {
                        try {
                            // Only the password: what is typed here and not saved yet stays.
                            val saved = c.vault.change { it.saveSend(original, null, null) }
                            s = s.copy(hasPassword = saved.hasPassword)
                            toast(context, R.string.password_removed)
                        } catch (e: Exception) {
                            toast(context, changeError(context, R.string.couldnt_save, e))
                        } finally {
                            busy = false
                        }
                    }
                })
                GroupRow(stringResource(R.string.delete), icon = Icons.Outlined.Delete, titleColor = CtrlColors.Error, onClick = { menu = false; confirmDelete = true })
            }
        }
    }
    if (confirmDelete && original != null) {
        ConfirmDialog(stringResource(R.string.delete_send_q), stringResource(R.string.link_stops_working), stringResource(R.string.delete), { confirmDelete = false }) {
            confirmDelete = false
            busy = true
            scope.launch {
                try {
                    c.vault.change { it.deleteSend(original.id) }
                    toast(context, R.string.send_deleted)
                    nav.back()
                } catch (e: Exception) {
                    toast(context, changeError(context, R.string.couldnt_save, e))
                } finally {
                    busy = false
                }
            }
        }
    }
}

