package com.vknxworks.vaultctrl.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vknxworks.vaultctrl.R
import com.vknxworks.vaultctrl.container
import com.vknxworks.vaultctrl.data.bw.Dates
import com.vknxworks.vaultctrl.data.bw.Field
import com.vknxworks.vaultctrl.data.bw.Health
import com.vknxworks.vaultctrl.data.bw.IDENTITY_FIELDS
import com.vknxworks.vaultctrl.data.bw.Draft
import com.vknxworks.vaultctrl.data.bw.Item
import com.vknxworks.vaultctrl.data.bw.ItemType
import com.vknxworks.vaultctrl.data.bw.Ssh
import com.vknxworks.vaultctrl.data.bw.Uri
import com.vknxworks.vaultctrl.data.bw.recordHistory
import com.vknxworks.vaultctrl.ui.common.changeError
import com.vknxworks.vaultctrl.ui.common.toast
import com.vknxworks.vaultctrl.ui.components.ChoiceInput
import com.vknxworks.vaultctrl.ui.components.ConfirmDialog
import com.vknxworks.vaultctrl.ui.components.CtrlSquareButton
import com.vknxworks.vaultctrl.ui.components.CtrlTextField
import com.vknxworks.vaultctrl.ui.components.FieldHeading
import com.vknxworks.vaultctrl.ui.components.FieldNote
import com.vknxworks.vaultctrl.ui.components.ScreenTopBar
import com.vknxworks.vaultctrl.ui.components.SwitchInput
import com.vknxworks.vaultctrl.ui.generator.GeneratorSheet
import com.vknxworks.vaultctrl.ui.nav.EditRoute
import com.vknxworks.vaultctrl.ui.nav.LocalNavigator
import com.vknxworks.vaultctrl.ui.nav.rememberEditorPage
import com.vknxworks.vaultctrl.ui.nav.typed
import com.vknxworks.vaultctrl.ui.theme.CtrlColors
import com.vknxworks.vaultctrl.ui.theme.Gutter
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

@Composable
private fun Input(label: String, value: String, onChange: (String) -> Unit, secret: Boolean = false, mono: Boolean = false, multi: Boolean = false, keyboard: KeyboardType = KeyboardType.Text, words: Boolean = false, trailing: (@Composable () -> Unit)? = null) {
    var shown by remember { mutableStateOf(!secret) }
    CtrlTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = !multi,
        minLines = if (multi) 3 else 1,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            keyboardType = if (secret) KeyboardType.Password else keyboard,
            capitalization = if (words) KeyboardCapitalization.Words else if (multi) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
            autoCorrectEnabled = multi && !secret,
        ),
        trailingIcon = if (secret || trailing != null) ({
            Row {
                trailing?.invoke()
                if (secret) IconButton(onClick = { shown = !shown }) { Icon(if (shown) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, stringResource(R.string.show)) }
            }
        }) else null,
        modifier = Modifier.fillMaxWidth().then(if (mono) Modifier else Modifier),
    )
}

/** Creating, editing and cloning items of every type. */
@Composable
fun EditScreen(route: EditRoute) {
    val context = LocalContext.current
    val texts = LocalResources.current
    val c = context.container
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val vault by c.vault.vault.collectAsStateWithLifecycle()
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val page = rememberEditorPage()
    val original = page.typed("original") { vault?.items?.firstOrNull { it.id == route.id } }.value
    val start = page.typed("start") {
        when {
            original != null -> original
            route.cloneOf.isNotEmpty() -> vault?.items?.firstOrNull { it.id == route.cloneOf }?.let {
                it.copy(id = "", name = texts.getString(R.string.clone_name, it.name), raw = JsonObject(emptyMap()), attachments = emptyList(), history = emptyList(), revision = "", created = "", deleted = null)
            } ?: Item.new(route.kind)
            else -> Item.new(route.kind).copy(
                folderId = route.folderId.ifEmpty { null },
                login = if (route.kind == ItemType.LOGIN) Item.new(1).login.copy(uris = listOf(Uri("", null))) else Item.new(1).login,
            )
        }
    }.value
    var it by page.typed("item") { start }
    var collections by page.typed("collections") { start.collectionIds.toSet() }
    // This editor's own: saving again after a lost answer changes the item it made itself, never another one.
    val draft = remember(page) { page.keep("draft") { Draft() } }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var generator by remember { mutableStateOf<String?>(null) }
    var replaceWith by remember { mutableStateOf<String?>(null) }
    var weakNote by remember { mutableStateOf<String?>(null) }
    val isNew = it.id.isEmpty()
    val v = vault

    fun save() {
        if (it.name.isBlank()) { error = texts.getString(R.string.give_it_a_name); return }
        if (isNew && !it.orgId.isNullOrEmpty() && collections.isEmpty()) { error = texts.getString(R.string.err_pick_collection); return }
        busy = true
        error = null
        val toSave = recordHistory(original ?: Item(), it.copy(name = it.name.trim()), Dates.isoNow())
        scope.launch {
            try {
                c.vault.change { s -> s.saveItem(toSave, collections.toList(), draft) }
                toast(context, if (isNew) R.string.item_added else R.string.item_saved)
                nav.back()
            } catch (e: Exception) {
                error = changeError(context, R.string.couldnt_save, e)
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(stringResource(if (isNew) R.string.new_item else R.string.edit_item)) {
            if (busy) CircularProgressIndicator(Modifier.padding(10.dp), strokeWidth = 2.dp, color = CtrlColors.AccentText)
            else CtrlSquareButton(Icons.Outlined.Check, stringResource(R.string.save), onClick = ::save)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding().padding(horizontal = Gutter).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            error?.let { e -> Text(e, color = CtrlColors.Error) }
            FieldHeading(stringResource(R.string.item_details))
            if (isNew && route.cloneOf.isEmpty()) {
                ChoiceInput(stringResource(R.string.item_type), listOf(ItemType.LOGIN, ItemType.CARD, ItemType.IDENTITY, ItemType.NOTE, ItemType.SSH_KEY).map { k -> k to typeName(context, k) }, it.kind) { k ->
                    it = it.copy(kind = k, login = if (k == ItemType.LOGIN && it.login.uris.isEmpty()) it.login.copy(uris = listOf(Uri())) else it.login)
                }
            }
            Input(stringResource(R.string.name), it.name, { s -> it = it.copy(name = s) }, words = true)
            if (v != null) {
                ChoiceInput(stringResource(R.string.folder), listOf<String?>(null).map { f -> f to texts.getString(R.string.no_folder) } + v.folders.map { f -> f.id to f.name }, it.folderId) { f -> it = it.copy(folderId = f) }
                if (isNew && v.orgs.isNotEmpty()) {
                    ChoiceInput(stringResource(R.string.owner), listOf<String?>(null).map { o -> o to texts.getString(R.string.you_personal_vault) } + v.orgs.filter { o -> o.enabled }.map { o -> o.id to o.name }, it.orgId) { o ->
                        it = it.copy(orgId = o)
                        collections = emptySet()
                    }
                    if (!it.orgId.isNullOrEmpty()) {
                        FieldNote(stringResource(R.string.err_pick_collection))
                        v.collections.filter { col -> col.orgId == it.orgId && !col.readOnly }.forEach { col ->
                            SwitchInput(col.name, col.id in collections) { on -> collections = if (on) collections + col.id else collections - col.id }
                        }
                    }
                }
            }
            when (it.kind) {
                ItemType.LOGIN -> {
                    FieldHeading(stringResource(R.string.login_credentials))
                    Input(stringResource(R.string.username), it.login.username, { s -> it = it.copy(login = it.login.copy(username = s)) }, keyboard = KeyboardType.Email, trailing = {
                        IconButton(onClick = { generator = "username" }) { Icon(Icons.Outlined.Autorenew, stringResource(R.string.generate_username)) }
                    })
                    if (it.viewPassword) {
                        Input(stringResource(R.string.password), it.login.password, { s -> it = it.copy(login = it.login.copy(password = s)); weakNote = null }, secret = true, mono = true, trailing = {
                            IconButton(onClick = { generator = "password" }) { Icon(Icons.Outlined.Autorenew, stringResource(R.string.generate_password)) }
                        })
                        if (it.login.password.isNotEmpty()) {
                            val score = remember(it.login.password) { Health.score(it.login.password, listOf(it.login.username, it.name)) }
                            FieldNote(stringResource(when (score) { 0 -> R.string.very_weak; 1 -> R.string.weak; 2 -> R.string.could_be_stronger; else -> R.string.strong }))
                        }
                        if (original != null && original.login.password.isNotEmpty() && original.login.password != it.login.password) FieldNote(stringResource(R.string.history_on_save))
                    }
                    Input(stringResource(R.string.authenticator_key_totp), it.login.totp, { s -> it = it.copy(login = it.login.copy(totp = s)) }, secret = true, mono = true)
                    if (it.login.passkeys > 0) FieldNote(stringResource(R.string.passkey_kept))
                    FieldHeading(stringResource(R.string.websites))
                    it.login.uris.forEachIndexed { i, u ->
                        Input(stringResource(R.string.website_uri), u.uri, { s -> it = it.copy(login = it.login.copy(uris = it.login.uris.toMutableList().also { l -> l[i] = u.copy(uri = s) })) }, keyboard = KeyboardType.Uri, trailing = {
                            IconButton(onClick = { it = it.copy(login = it.login.copy(uris = it.login.uris.toMutableList().also { l -> l.removeAt(i) })) }) { Icon(Icons.Outlined.Close, stringResource(R.string.remove)) }
                        })
                        ChoiceInput(stringResource(R.string.match_detection), listOf<Int?>(null, 0, 1, 2, 3, 4, 5).map { m -> m to (if (m == null) texts.getString(R.string.default_) else matchLabel(context, m).substringAfter(" · ")) }, u.match) { m ->
                            it = it.copy(login = it.login.copy(uris = it.login.uris.toMutableList().also { l -> l[i] = u.copy(match = m) }))
                        }
                    }
                    TextButton(onClick = { it = it.copy(login = it.login.copy(uris = it.login.uris + Uri("", settings.defaultMatch))) }) {
                        Icon(Icons.Outlined.Add, null); Text(stringResource(R.string.add_website))
                    }
                }
                ItemType.CARD -> {
                    FieldHeading(stringResource(R.string.card_details))
                    val k = it.card
                    Input(stringResource(R.string.cardholder_name), k.cardholderName, { s -> it = it.copy(card = k.copy(cardholderName = s)) }, words = true)
                    Input(stringResource(R.string.brand), k.brand, { s -> it = it.copy(card = k.copy(brand = s)) }, words = true)
                    Input(stringResource(R.string.number), k.number, { s -> it = it.copy(card = k.copy(number = s)) }, secret = true, keyboard = KeyboardType.Number)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f)) { Input(stringResource(R.string.expiry_month), k.expMonth, { s -> it = it.copy(card = k.copy(expMonth = s.take(2))) }, keyboard = KeyboardType.Number) }
                        Column(Modifier.weight(1f)) { Input(stringResource(R.string.expiry_year), k.expYear, { s -> it = it.copy(card = k.copy(expYear = s.take(4))) }, keyboard = KeyboardType.Number) }
                    }
                    Input(stringResource(R.string.security_code), k.code, { s -> it = it.copy(card = k.copy(code = s)) }, secret = true, keyboard = KeyboardType.Number)
                }
                ItemType.IDENTITY -> {
                    FieldHeading(stringResource(R.string.personal_details))
                    IDENTITY_FIELDS.forEach { f ->
                        Input(identityLabel(context, f), it.identity[f], { s -> it = it.copy(identity = it.identity.with(f, s)) }, secret = f in setOf("ssn", "passportNumber", "licenseNumber"), words = f in setOf("title", "firstName", "middleName", "lastName", "city", "state", "country", "company"),
                            keyboard = when (f) { "email" -> KeyboardType.Email; "phone" -> KeyboardType.Phone; else -> KeyboardType.Text })
                    }
                }
                ItemType.SSH_KEY -> {
                    FieldHeading(stringResource(R.string.type_ssh))
                    Input(stringResource(R.string.private_key_openssh), it.ssh.privateKey, { s ->
                        val pub = Ssh.publicOf(s)
                        it = it.copy(ssh = it.ssh.copy(privateKey = s, publicKey = pub?.first ?: it.ssh.publicKey, fingerprint = pub?.second ?: it.ssh.fingerprint))
                    }, secret = true, mono = true, multi = true)
                    if (it.ssh.privateKey.isNotEmpty() && Ssh.publicOf(it.ssh.privateKey) == null) FieldNote(stringResource(R.string.not_a_key))
                    Input(stringResource(R.string.public_key), it.ssh.publicKey, { s -> it = it.copy(ssh = it.ssh.copy(publicKey = s, fingerprint = Ssh.fingerprintOfPublic(s) ?: it.ssh.fingerprint)) }, mono = true, multi = true)
                    if (it.ssh.fingerprint.isNotEmpty()) FieldNote(it.ssh.fingerprint)
                    TextButton(onClick = {
                        val (pem, pub, fp) = Ssh.generateEd25519()
                        it = it.copy(ssh = it.ssh.copy(privateKey = pem, publicKey = pub, fingerprint = fp))
                    }) { Icon(Icons.Outlined.Autorenew, null); Text(stringResource(R.string.generate_ed25519)) }
                }
                ItemType.NOTE -> {}
                else -> {
                    FieldHeading(typeName(context, it.kind))
                    it.extra.forEachIndexed { i, x ->
                        Input(x.key, x.value, { s -> it = it.copy(extra = it.extra.toMutableList().also { l -> l[i] = x.copy(value = s) }) })
                    }
                }
            }
            FieldHeading(stringResource(R.string.notes))
            Input(stringResource(R.string.notes), it.notes, { s -> it = it.copy(notes = s) }, multi = true)
            FieldHeading(stringResource(R.string.custom_fields))
            it.fields.forEachIndexed { i, f -> FieldEditor(it.kind, f, onChange = { nf -> it = it.copy(fields = it.fields.toMutableList().also { l -> l[i] = nf }) }, onRemove = { it = it.copy(fields = it.fields.toMutableList().also { l -> l.removeAt(i) }) }) }
            AddFieldRow(it.kind) { nf -> it = it.copy(fields = it.fields + nf) }
            FieldHeading(stringResource(R.string.options))
            SwitchInput(stringResource(R.string.favourite), it.favorite) { on -> it = it.copy(favorite = on) }
            SwitchInput(stringResource(R.string.master_password_reprompt), it.reprompt, stringResource(R.string.reprompt_sub)) { on -> it = it.copy(reprompt = on) }
        }
    }
    generator?.let { kind ->
        GeneratorSheet(kind, onDismiss = { generator = null }) { value ->
            generator = null
            if (kind == "username") it = it.copy(login = it.login.copy(username = value))
            else if (it.login.password.isNotEmpty() && it.login.password != value) replaceWith = value
            else it = it.copy(login = it.login.copy(password = value))
        }
    }
    replaceWith?.let { value ->
        ConfirmDialog(stringResource(R.string.replace_password_q), stringResource(R.string.history_on_save), stringResource(R.string.replace), { replaceWith = null }) {
            it = it.copy(login = it.login.copy(password = value))
            replaceWith = null
        }
    }
    weakNote?.let { }
}

@Composable
private fun FieldEditor(itemKind: Int, f: Field, onChange: (Field) -> Unit, onRemove: () -> Unit) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Input(stringResource(R.string.field_name), f.name, { s -> onChange(f.copy(name = s)) }, trailing = {
            IconButton(onClick = onRemove) { Icon(Icons.Outlined.Close, stringResource(R.string.remove)) }
        })
        when (f.kind) {
            2 -> SwitchInput(stringResource(R.string.checked), f.value == "true") { on -> onChange(f.copy(value = if (on) "true" else "false")) }
            3 -> ChoiceInput(stringResource(R.string.linked_to_label), linkOptions(itemKind).map { id -> id to linkedName(context, id) }, f.linkedId) { id -> onChange(f.copy(linkedId = id)) }
            else -> Input(stringResource(R.string.value), f.value, { s -> onChange(f.copy(value = s)) }, secret = f.kind == 1)
        }
    }
}

private fun linkOptions(kind: Int): List<Long> = when (kind) {
    ItemType.LOGIN -> listOf(100L, 101L)
    ItemType.CARD -> (300L..305L).toList()
    ItemType.IDENTITY -> (400L..418L).toList()
    else -> emptyList()
}

@Composable
private fun AddFieldRow(itemKind: Int, onAdd: (Field) -> Unit) {
    val texts = LocalResources.current
    var kind by remember { mutableStateOf(0) }
    val options = listOf(0 to texts.getString(R.string.text), 1 to texts.getString(R.string.hidden), 2 to texts.getString(R.string.checkbox)) +
        (if (linkOptions(itemKind).isNotEmpty()) listOf(3 to texts.getString(R.string.linked)) else emptyList())
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) { ChoiceInput(stringResource(R.string.type), options, kind) { k -> kind = k } }
        TextButton(onClick = { onAdd(Field("", if (kind == 2) "false" else "", kind, if (kind == 3) linkOptions(itemKind).first() else null)) }) {
            Icon(Icons.Outlined.Add, null); Text(stringResource(R.string.add_field))
        }
    }
}

