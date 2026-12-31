package com.vknxworks.vaultctrl.ui.vault

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vknxworks.vaultctrl.R
import com.vknxworks.vaultctrl.container
import com.vknxworks.vaultctrl.data.ChosenFile
import com.vknxworks.vaultctrl.data.bw.Attachment
import com.vknxworks.vaultctrl.data.bw.Health
import com.vknxworks.vaultctrl.data.bw.IDENTITY_FIELDS
import com.vknxworks.vaultctrl.data.bw.Item
import com.vknxworks.vaultctrl.data.bw.ItemType
import com.vknxworks.vaultctrl.data.bw.Totp
import com.vknxworks.vaultctrl.ui.common.TotpRing
import com.vknxworks.vaultctrl.ui.common.ValueRow
import com.vknxworks.vaultctrl.ui.common.dateText
import com.vknxworks.vaultctrl.ui.common.changeError
import com.vknxworks.vaultctrl.ui.common.errorText
import com.vknxworks.vaultctrl.ui.common.plural
import com.vknxworks.vaultctrl.ui.common.rememberTotp
import com.vknxworks.vaultctrl.ui.common.toast
import com.vknxworks.vaultctrl.ui.components.ConfirmDialog
import com.vknxworks.vaultctrl.ui.components.CtrlBottomSheet
import com.vknxworks.vaultctrl.ui.components.CtrlSquareButton
import com.vknxworks.vaultctrl.ui.components.CtrlTextField
import com.vknxworks.vaultctrl.ui.components.Group
import com.vknxworks.vaultctrl.ui.components.GroupRow
import com.vknxworks.vaultctrl.ui.components.GroupSwitch
import com.vknxworks.vaultctrl.ui.components.MessageView
import com.vknxworks.vaultctrl.ui.components.ScreenTopBar
import com.vknxworks.vaultctrl.ui.components.WarningCard
import com.vknxworks.vaultctrl.ui.components.topDivider
import com.vknxworks.vaultctrl.ui.components.textLines
import com.vknxworks.vaultctrl.ui.lock.RepromptDialog
import com.vknxworks.vaultctrl.ui.nav.EditRoute
import com.vknxworks.vaultctrl.ui.nav.ItemRoute
import com.vknxworks.vaultctrl.ui.nav.ListRoute
import com.vknxworks.vaultctrl.ui.nav.LocalNavigator
import com.vknxworks.vaultctrl.ui.theme.CtrlColors
import com.vknxworks.vaultctrl.ui.theme.CtrlType
import com.vknxworks.vaultctrl.ui.theme.Gutter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ItemListScreen(route: ListRoute) {
    val context = LocalContext.current
    val c = context.container
    val nav = LocalNavigator.current
    val vault = shownVault(c.vault, route.copy)
    var query by rememberSaveable { mutableStateOf("") }
    val all = remember(vault, route.filter) { filterItems(vault?.items ?: emptyList(), route.filter) }
    val shown = remember(all, query) { all.filter { it.matches(query) } }
    val title = route.title.ifEmpty { stringResource(R.string.search) }
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(title)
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
        when {
            shown.isEmpty() && route.filter == "codes" && query.isEmpty() -> MessageView(Icons.Outlined.Pin, stringResource(R.string.no_codes), stringResource(R.string.no_codes_body))
            shown.isEmpty() && route.filter == "trash" && query.isEmpty() -> MessageView(Icons.Outlined.Delete, stringResource(R.string.nothing_here), stringResource(R.string.trash_note))
            shown.isEmpty() -> MessageView(Icons.Outlined.Search, stringResource(if (query.isEmpty()) R.string.nothing_here else R.string.no_matches))
            else -> LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (route.filter == "codes") item {
                    Text(stringResource(R.string.tap_code_to_copy), style = MaterialTheme.typography.bodySmall, color = CtrlColors.Muted, modifier = Modifier.padding(horizontal = Gutter + 16.dp, vertical = 6.dp))
                }
                if (route.filter == "trash") item {
                    Text(stringResource(R.string.trash_note), style = MaterialTheme.typography.bodySmall, color = CtrlColors.Muted, modifier = Modifier.padding(horizontal = Gutter + 16.dp, vertical = 6.dp))
                }
                items(shown, key = { it.id }) { item ->
                    Box(Modifier.padding(horizontal = Gutter)) {
                        if (route.filter == "codes") CodeRow(item) else ItemRow(item) { nav.navigate(ItemRoute(item.id, route.copy)) }
                    }
                }
            }
        }
    }
}

/** A login's current verification code; tap to copy. */
@Composable
private fun CodeRow(item: Item) {
    val context = LocalContext.current
    val now = rememberTotp(item.login.totp) ?: return
    var reprompt by remember { mutableStateOf(false) }
    val copy = { context.container.copy(now.code, true); toast(context, R.string.totp_copied) }
    Row(
        Modifier.fillMaxWidth().topDivider(CtrlColors.Outline).heightIn(min = 64.dp).clickable { if (item.reprompt) reprompt = true else copy() }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(displayName(context, item), style = MaterialTheme.typography.bodyLarge, color = CtrlColors.Text, maxLines = textLines(1), overflow = TextOverflow.Ellipsis)
            if (item.login.username.isNotEmpty()) Text(item.login.username, style = MaterialTheme.typography.bodySmall, color = CtrlColors.Muted, maxLines = textLines(1), overflow = TextOverflow.Ellipsis)
        }
        Text(if (item.reprompt) "••• •••" else Totp.spaced(now.code), style = CtrlType.Data.copy(fontSize = MaterialTheme.typography.titleLarge.fontSize), color = CtrlColors.AccentText)
        Spacer(Modifier.width(10.dp))
        TotpRing(now.left, now.period)
    }
    if (reprompt) RepromptDialog(onDismiss = { reprompt = false }) { reprompt = false; copy() }
}

/** One item, with everything it holds, as in the Bitwarden app's item view. */
@Composable
fun ItemScreen(id: String, copy: Boolean = false) {
    val context = LocalContext.current
    val c = context.container
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val vault = shownVault(c.vault, copy)
    val item = vault?.items?.firstOrNull { it.id == id }
    if (item == null) {
        Column(Modifier.fillMaxSize()) {
            ScreenTopBar(stringResource(R.string.item))
            MessageView(Icons.Outlined.Search, stringResource(R.string.err_item_not_found))
        }
        return
    }
    // Protected items: the secrets stay hidden until the master password was given once on this screen.
    var confirmed by rememberSaveable(id) { mutableStateOf(!item.reprompt) }
    var askReprompt by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun guarded(act: () -> Unit) { if (confirmed) act() else askReprompt = { confirmed = true; act() } }
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var collections by remember { mutableStateOf(false) }
    val canEdit = item.edit && !item.broken && !copy

    fun run(done: Int?, back: Boolean = false, block: (com.vknxworks.vaultctrl.data.bw.Session) -> Unit) {
        busy = true
        scope.launch {
            try {
                c.vault.change(block)
                done?.let { toast(context, it) }
                if (back) nav.back()
            } catch (e: Exception) {
                toast(context, changeError(context, R.string.couldnt_save, e))
            } finally {
                busy = false
            }
        }
    }

    val pickAttachment = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            try {
                val (name, data) = withContext(Dispatchers.IO) { readUpTo(context, uri, MAX_FILE) }
                if (data == null) toast(context, R.string.files_max) else {
                    c.vault.change { it.uploadAttachment(item.id, name, data) }
                    toast(context, R.string.attachment_added)
                }
            } catch (e: Exception) {
                toast(context, changeError(context, R.string.couldnt_upload, e))
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(displayName(context, item)) {
            if (busy) CircularProgressIndicator(Modifier.padding(10.dp), strokeWidth = 2.dp, color = CtrlColors.AccentText)
            if (item.deleted == null && canEdit) {
                CtrlSquareButton(if (item.favorite) Icons.Outlined.Star else Icons.Outlined.StarBorder, stringResource(R.string.favourite), onClick = {
                    run(if (item.favorite) R.string.removed_favourite else R.string.added_favourite) { it.saveItem(item.copy(favorite = !item.favorite), item.collectionIds) }
                })
                CtrlSquareButton(Icons.Outlined.Edit, stringResource(R.string.edit), onClick = { guarded { nav.navigate(EditRoute(id = item.id, kind = item.kind)) } })
            }
            // One that can't be read has nothing in its menu, except in the trash.
            if (!copy && (!item.broken || item.deleted != null)) CtrlSquareButton(Icons.Outlined.MoreVert, stringResource(R.string.more), onClick = { menu = true })
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp)) {
            if (item.broken) WarningCard(stringResource(R.string.item_broken), Icons.Outlined.WarningAmber, Modifier.padding(horizontal = Gutter, vertical = 6.dp))
            if (item.deleted != null) Text(stringResource(R.string.in_trash_since, dateText(context, item.deleted)), color = CtrlColors.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = Gutter + 16.dp, vertical = 6.dp))
            if (copy || !item.edit) Text(stringResource(if (copy) R.string.copy_read_only else R.string.read_only), color = CtrlColors.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = Gutter + 16.dp, vertical = 6.dp))
            ItemDetails(item, confirmed, ::guarded)
            if (item.attachments.isNotEmpty() || (canEdit && item.deleted == null)) {
                Group(stringResource(R.string.attachments)) {
                    // The files themselves were only on the server.
                    item.attachments.forEach { a -> if (copy) GroupRow(a.fileName.ifEmpty { stringResource(R.string.no_name) }, a.sizeName, icon = Icons.Outlined.AttachFile) else AttachmentRow(item, a, canEdit, ::guarded) { busy = it } }
                    if (canEdit && item.deleted == null) GroupRow(stringResource(R.string.add_attachment), icon = Icons.Outlined.AttachFile, onClick = { c.vault.expectReturn(); pickAttachment.launch(arrayOf("*/*")) })
                }
            }
            if (item.history.isNotEmpty() && item.viewPassword) {
                var showHistory by remember { mutableStateOf(false) }
                Group(stringResource(R.string.password_history)) {
                    GroupRow(plural(item.history.size, R.string.n_earlier_password, R.string.n_earlier_passwords), showChevron = true, onClick = { guarded { showHistory = !showHistory } })
                    if (showHistory && confirmed) item.history.forEach { h -> ValueRow(dateText(context, h.lastUsed), h.password, secret = true, mono = true, copied = stringResource(R.string.password_copied)) }
                }
            }
            Group(stringResource(R.string.item_information)) {
                val v = vault
                item.folderId?.let { f -> v?.folders?.firstOrNull { it.id == f } }?.let { GroupRow(stringResource(R.string.folder), it.name) }
                item.orgId?.let { o -> v?.orgs?.firstOrNull { it.id == o } }?.let { org ->
                    GroupRow(stringResource(R.string.owner), org.name)
                    val names = item.collectionIds.mapNotNull { cid -> v?.collections?.firstOrNull { it.id == cid }?.name }
                    if (names.isNotEmpty()) GroupRow(stringResource(R.string.collections), names.joinToString(", "))
                }
                if (item.revision.isNotEmpty()) GroupRow(stringResource(R.string.updated_on, dateText(context, item.revision)))
                if (item.created.isNotEmpty()) GroupRow(stringResource(R.string.created_on, dateText(context, item.created)))
                if (item.login.passwordRevision.isNotEmpty()) GroupRow(stringResource(R.string.password_updated_on, dateText(context, item.login.passwordRevision)))
            }
        }
    }

    if (menu) {
        CtrlBottomSheet(onDismissRequest = { menu = false }) {
            Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
                if (item.deleted == null) {
                    if (!item.broken) GroupRow(stringResource(R.string.clone), icon = Icons.Outlined.FileCopy, onClick = { menu = false; guarded { nav.navigate(EditRoute(kind = item.kind, cloneOf = item.id)) } })
                    if (item.orgId != null && canEdit) GroupRow(stringResource(R.string.collections), icon = Icons.Outlined.Inventory2, onClick = { menu = false; collections = true })
                    if (canEdit) GroupRow(stringResource(R.string.move_to_trash), icon = Icons.Outlined.Delete, titleColor = CtrlColors.Error, onClick = { menu = false; confirm = "trash" })
                } else {
                    GroupRow(stringResource(R.string.restore), icon = Icons.Outlined.Restore, onClick = { menu = false; run(R.string.restored) { it.restore(item.id) } })
                    GroupRow(stringResource(R.string.delete_for_good), icon = Icons.Outlined.DeleteForever, titleColor = CtrlColors.Error, onClick = { menu = false; confirm = "delete" })
                }
            }
        }
    }
    when (confirm) {
        "trash" -> ConfirmDialog(stringResource(R.string.move_to_trash_q), stringResource(R.string.restore_30_days), stringResource(R.string.move_to_trash), { confirm = null }) {
            confirm = null
            run(R.string.moved_to_trash, back = true) { it.trash(item.id) }
        }
        "delete" -> ConfirmDialog(stringResource(R.string.delete_for_good_q), stringResource(R.string.cant_be_undone), stringResource(R.string.delete), { confirm = null }) {
            confirm = null
            run(R.string.deleted, back = true) { it.deleteForever(item.id) }
        }
    }
    if (collections) CollectionsSheet(item, onDismiss = { collections = false }) { ids ->
        collections = false
        run(R.string.collections_saved) { it.setCollections(item.id, ids) }
    }
    askReprompt?.let { act -> RepromptDialog(onDismiss = { askReprompt = null }) { askReprompt = null; act() } }
}

@Composable
private fun CollectionsSheet(item: Item, onDismiss: () -> Unit, onSave: (List<String>) -> Unit) {
    val vault by LocalContext.current.container.vault.vault.collectAsStateWithLifecycle()
    val cols = vault?.collections?.filter { it.orgId == item.orgId && !it.readOnly } ?: emptyList()
    var picked by remember { mutableStateOf(item.collectionIds.toSet()) }
    CtrlBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(stringResource(R.string.collections), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            cols.forEach { col -> GroupSwitch(col.name, checked = col.id in picked) { on -> picked = if (on) picked + col.id else picked - col.id } }
            TextButton(onClick = { onSave(picked.toList()) }, enabled = picked.isNotEmpty(), modifier = Modifier.align(Alignment.End).padding(end = 16.dp)) { Text(stringResource(R.string.save)) }
        }
    }
}

/** The type's own fields, custom fields and notes. */
@Composable
private fun ItemDetails(item: Item, confirmed: Boolean, guarded: (() -> Unit) -> Unit) {
    val context = LocalContext.current
    val c = context.container
    fun copySecret(text: String, msg: Int) = guarded { c.copy(text, true); toast(context, msg) }
    when (item.kind) {
        ItemType.LOGIN -> {
            val l = item.login
            if (l.username.isNotEmpty() || l.password.isNotEmpty() || l.totp.isNotEmpty() || l.passkeys > 0) Group(stringResource(R.string.login_credentials)) {
                if (l.username.isNotEmpty()) ValueRow(stringResource(R.string.username), l.username, copied = stringResource(R.string.username_copied))
                if (l.password.isNotEmpty()) {
                    if (item.viewPassword) {
                        ValueRow(stringResource(R.string.password), l.password, secret = true, mono = true, canReveal = confirmed, onCopy = { copySecret(l.password, R.string.password_copied) })
                    } else {
                        GroupRow(stringResource(R.string.password), stringResource(R.string.collection_hides_passwords))
                    }
                }
                if (l.totp.isNotEmpty()) {
                    val now = rememberTotp(l.totp)
                    if (now != null) ValueRow(stringResource(R.string.verification_code), if (confirmed) Totp.spaced(now.code) else "••• •••", mono = true, onCopy = { copySecret(now.code, R.string.totp_copied) }, trailing = { TotpRing(now.left, now.period) })
                    else GroupRow(stringResource(R.string.authenticator_key), stringResource(R.string.invalid_totp))
                }
                if (l.passkeys > 0) GroupRow(stringResource(R.string.passkey), stringResource(R.string.passkey_kept), icon = Icons.Outlined.Key)
            }
            if (l.uris.isNotEmpty()) Group(stringResource(R.string.websites)) {
                l.uris.forEach { u ->
                    val openable = u.uri.startsWith("https://") || u.uri.startsWith("http://")
                    ValueRow(
                        matchLabel(context, u.match),
                        u.uri,
                        copied = stringResource(R.string.website_copied),
                        trailing = if (openable) ({
                            IconButton(onClick = {
                                c.vault.expectReturn()
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u.uri)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            }) { Icon(Icons.AutoMirrored.Outlined.OpenInNew, stringResource(R.string.open_website), tint = CtrlColors.Muted) }
                        }) else null,
                    )
                }
            }
        }
        ItemType.CARD -> Group(stringResource(R.string.card_details)) {
            val k = item.card
            if (k.cardholderName.isNotEmpty()) ValueRow(stringResource(R.string.cardholder_name), k.cardholderName, copied = stringResource(R.string.copied))
            if (k.brand.isNotEmpty()) ValueRow(stringResource(R.string.brand), k.brand)
            if (k.number.isNotEmpty()) ValueRow(stringResource(R.string.number), k.number, secret = true, mono = true, canReveal = confirmed, onCopy = { copySecret(k.number, R.string.number_copied) })
            if (k.expMonth.isNotEmpty() || k.expYear.isNotEmpty()) ValueRow(stringResource(R.string.expiry_date), listOf(k.expMonth, k.expYear).filter { it.isNotEmpty() }.joinToString(" / "))
            if (k.code.isNotEmpty()) ValueRow(stringResource(R.string.security_code), k.code, secret = true, mono = true, canReveal = confirmed, onCopy = { copySecret(k.code, R.string.security_code_copied) })
        }
        ItemType.IDENTITY -> Group(stringResource(R.string.identity)) {
            IDENTITY_FIELDS.forEach { f ->
                val v = item.identity[f]
                if (v.isNotEmpty()) {
                    val secret = f in setOf("ssn", "passportNumber", "licenseNumber")
                    ValueRow(identityLabel(context, f), v, secret = secret, canReveal = confirmed, onCopy = { if (secret) copySecret(v, R.string.copied) else { c.copy(v, false); toast(context, R.string.copied) } })
                }
            }
        }
        ItemType.SSH_KEY -> Group(stringResource(R.string.type_ssh)) {
            val s = item.ssh
            if (s.privateKey.isNotEmpty()) ValueRow(stringResource(R.string.private_key), s.privateKey, secret = true, mono = true, canReveal = confirmed, onCopy = { copySecret(s.privateKey, R.string.private_key_copied) }, maxLines = 6)
            if (s.publicKey.isNotEmpty()) ValueRow(stringResource(R.string.public_key), s.publicKey, mono = true, copied = stringResource(R.string.public_key_copied), maxLines = 6)
            if (s.fingerprint.isNotEmpty()) ValueRow(stringResource(R.string.fingerprint), s.fingerprint, mono = true, copied = stringResource(R.string.fingerprint_copied))
        }
        ItemType.NOTE -> {}
        else -> if (item.extra.isNotEmpty()) Group(typeName(context, item.kind)) {
            item.extra.forEach { x -> ValueRow(x.key, x.value, secret = true, canReveal = confirmed, onCopy = { copySecret(x.value, R.string.copied) }) }
        }
    }
    if (item.notes.isNotEmpty()) Group(stringResource(R.string.notes)) {
        if (item.kind == ItemType.NOTE) {
            ValueRow(stringResource(R.string.notes), if (confirmed) item.notes else "••••••••", onCopy = { copySecret(item.notes, R.string.note_copied) }, maxLines = 40)
        } else {
            ValueRow(stringResource(R.string.notes), item.notes, copied = stringResource(R.string.note_copied), maxLines = 40)
        }
    }
    if (item.fields.isNotEmpty()) Group(stringResource(R.string.custom_fields)) {
        item.fields.forEach { f ->
            when (f.kind) {
                1 -> ValueRow(f.name, f.value, secret = true, canReveal = confirmed, onCopy = { copySecret(f.value, R.string.copied) })
                2 -> GroupRow(f.name, stringResource(if (f.value == "true") R.string.checked else R.string.unchecked))
                3 -> GroupRow(f.name, stringResource(R.string.linked_to, linkedName(context, f.linkedId)))
                else -> ValueRow(f.name, f.value, copied = stringResource(R.string.copied))
            }
        }
    }
    // Check one password against Have I Been Pwned, from the item.
    if (item.kind == ItemType.LOGIN && item.login.password.isNotEmpty() && item.viewPassword && item.deleted == null) ExposedCheck(item.login.password, guarded)
}

@Composable
private fun ExposedCheck(password: String, guarded: (() -> Unit) -> Unit) {
    val context = LocalContext.current
    val texts = LocalResources.current
    val scope = rememberCoroutineScope()
    var result by remember(password) { mutableStateOf<String?>(null) }
    Group(footer = stringResource(R.string.hibp_note)) {
        GroupRow(stringResource(R.string.check_exposed), result, showChevron = result == null, onClick = {
            guarded {
                result = texts.getString(R.string.checking)
                scope.launch {
                    result = try {
                        val n = withContext(Dispatchers.IO) { Health.pwnedCount(password) }
                        if (n == 0L) texts.getString(R.string.not_exposed) else plural(context, n, R.string.exposed_n_one, R.string.exposed_n_many)
                    } catch (e: Exception) {
                        texts.getString(R.string.couldnt_check, errorText(context, e))
                    }
                }
            }
        })
    }
}

fun matchLabel(context: android.content.Context, m: Int?): String {
    val name = context.getString(
        when (m) {
            0 -> R.string.match_base_domain
            1 -> R.string.match_host
            2 -> R.string.match_starts_with
            3 -> R.string.match_exact
            4 -> R.string.match_regex
            5 -> R.string.never
            else -> R.string.default_
        },
    )
    return context.getString(R.string.website_match, name)
}

fun identityLabel(context: android.content.Context, f: String): String = context.getString(
    when (f) {
        "title" -> R.string.id_title
        "firstName" -> R.string.id_first_name
        "middleName" -> R.string.id_middle_name
        "lastName" -> R.string.id_last_name
        "address1" -> R.string.id_address1
        "address2" -> R.string.id_address2
        "address3" -> R.string.id_address3
        "city" -> R.string.id_city
        "state" -> R.string.id_state
        "postalCode" -> R.string.id_postcode
        "country" -> R.string.id_country
        "company" -> R.string.id_company
        "email" -> R.string.email
        "phone" -> R.string.id_phone
        "ssn" -> R.string.id_ssn
        "username" -> R.string.username
        "passportNumber" -> R.string.id_passport_number
        "licenseNumber" -> R.string.id_licence_number
        else -> R.string.value
    },
)

/** Bitwarden's linked-field ids (LoginLinkedId 100-101, CardLinkedId 300-305, IdentityLinkedId 400-418). */
fun linkedName(context: android.content.Context, id: Long?): String = when (id) {
    100L -> context.getString(R.string.username)
    101L -> context.getString(R.string.password)
    300L -> context.getString(R.string.cardholder_name)
    301L -> context.getString(R.string.expiry_month)
    302L -> context.getString(R.string.expiry_year)
    303L -> context.getString(R.string.security_code)
    304L -> context.getString(R.string.brand)
    305L -> context.getString(R.string.number)
    in 400L..418L -> listOf("title", "middleName", "address1", "address2", "address3", "city", "state", "postalCode", "country", "company", "email", "phone", "ssn", "username", "passportNumber", "licenseNumber", "firstName", "lastName", "fullName")
        .getOrNull((id!! - 400).toInt())?.let { if (it == "fullName") context.getString(R.string.name) else identityLabel(context, it) } ?: "?"
    else -> "?"
}

@Composable
private fun AttachmentRow(item: Item, a: Attachment, canEdit: Boolean, guarded: (() -> Unit) -> Unit, setBusy: (Boolean) -> Unit) {
    val context = LocalContext.current
    val texts = LocalResources.current
    val c = context.container
    val scope = rememberCoroutineScope()
    var confirmDelete by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        setBusy(true)
        scope.launch {
            var fetched = false
            try {
                val bytes = withContext(Dispatchers.IO) { c.vault.session!!.downloadAttachment(item.id, a.id) }
                fetched = true
                withContext(Dispatchers.IO) {
                    try { ChosenFile.write(context.contentResolver, uri) { it.write(bytes) } } finally { bytes.fill(0) }
                }
                toast(context, R.string.attachment_saved)
            } catch (e: Exception) {
                // Nothing to write: the empty file goes, an earlier one that was picked stays.
                if (!fetched) withContext(NonCancellable + Dispatchers.IO) { ChosenFile.deleteIfEmpty(context.contentResolver, uri) }
                if (e is CancellationException) throw e
                toast(context, texts.getString(R.string.couldnt_download, errorText(context, e)))
            } finally {
                setBusy(false)
            }
        }
    }
    GroupRow(
        a.fileName.ifEmpty { texts.getString(R.string.no_name) },
        a.sizeName,
        icon = Icons.Outlined.AttachFile,
        onClick = { guarded { c.vault.expectReturn(); save.launch(a.fileName.ifEmpty { "attachment" }) } },
        trailing = {
            Row {
                IconButton(onClick = { guarded { c.vault.expectReturn(); save.launch(a.fileName.ifEmpty { "attachment" }) } }) { Icon(Icons.Outlined.Download, stringResource(R.string.download), tint = CtrlColors.Muted) }
                if (canEdit) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, stringResource(R.string.delete), tint = CtrlColors.Muted) }
            }
        },
    )
    if (confirmDelete) ConfirmDialog(stringResource(R.string.delete_name_q, a.fileName), stringResource(R.string.cant_be_undone), stringResource(R.string.delete), { confirmDelete = false }) {
        confirmDelete = false
        setBusy(true)
        scope.launch {
            try {
                c.vault.change { it.deleteAttachment(item.id, a.id) }
                toast(context, R.string.attachment_deleted)
            } catch (e: Exception) {
                toast(context, changeError(context, R.string.couldnt_save, e))
            } finally {
                setBusy(false)
            }
        }
    }
}

const val MAX_FILE = 100L * 1024 * 1024

/** A picked file's name and contents, or null contents when it's bigger than [max]. */
fun readUpTo(context: android.content.Context, uri: Uri, max: Long): Pair<String, ByteArray?> {
    var name = "file"
    var size = -1L
    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { cur ->
        if (cur.moveToFirst()) {
            name = cur.getString(0) ?: name
            if (!cur.isNull(1)) size = cur.getLong(1)
        }
    }
    if (size > max) return name to null
    val out = java.io.ByteArrayOutputStream()
    context.contentResolver.openInputStream(uri)?.use { input ->
        val buf = ByteArray(65536)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > max) return name to null
        }
    }
    return name to out.toByteArray()
}

