package com.vknxworks.vaultctrl.ui.login

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vknxworks.vaultctrl.R
import com.vknxworks.vaultctrl.container
import com.vknxworks.vaultctrl.data.bw.KdfGuard
import com.vknxworks.vaultctrl.data.bw.KdfLoweredException
import com.vknxworks.vaultctrl.data.bw.Login
import com.vknxworks.vaultctrl.data.bw.Pending
import com.vknxworks.vaultctrl.data.bw.Session
import com.vknxworks.vaultctrl.data.bw.str
import com.vknxworks.vaultctrl.ui.common.errorText
import com.vknxworks.vaultctrl.ui.common.toast
import com.vknxworks.vaultctrl.ui.components.CtrlAlertDialog
import com.vknxworks.vaultctrl.ui.components.CtrlBottomSheet
import com.vknxworks.vaultctrl.ui.components.CtrlButton
import com.vknxworks.vaultctrl.ui.components.CtrlSquareButton
import com.vknxworks.vaultctrl.ui.components.CtrlSwitch
import com.vknxworks.vaultctrl.ui.components.CtrlTextField
import com.vknxworks.vaultctrl.ui.components.CtrlWordmark
import com.vknxworks.vaultctrl.ui.components.SectionLabel
import com.vknxworks.vaultctrl.ui.theme.CtrlColors
import com.vknxworks.vaultctrl.ui.theme.CtrlShapes
import com.vknxworks.vaultctrl.ui.theme.CtrlType
import com.vknxworks.vaultctrl.ui.theme.Gutter
import com.vknxworks.vaultctrl.ui.theme.pulseBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

private sealed class Step {
    data object Form : Step()
    class TwoFactor(val p: Pending, val providers: List<Int>, val details: JsonObject) : Step()
    class NewDevice(val p: Pending) : Step()
}

/**
 * Logging in (the Bitwarden apps' login flow): the server (bitwarden.com, bitwarden.eu or a self-hosted Bitwarden or
 * Vaultwarden), e-mail and master password; then, if the account asks, two-step login (authenticator app, e-mail
 * code, YubiKey OTP, Duo in the browser) or Bitwarden's new-device code. A personal API key works too.
 */
@Composable
fun LoginFlow() {
    var step by remember { mutableStateOf<Step>(Step.Form) }
    val back = { step.let { if (it is Step.TwoFactor) it.p.wipe(); if (it is Step.NewDevice) it.p.wipe() }; step = Step.Form }
    when (val s = step) {
        Step.Form -> LoginForm { next -> step = next }
        is Step.TwoFactor -> TwoFactorScreen(s, onBack = back) { next -> step = next }
        is Step.NewDevice -> NewDeviceScreen(s.p, onBack = back) { next -> step = next }
    }
}

/** What a login answer leads to: the vault, two-step login, the new-device code, or an error. */
private suspend fun handle(context: android.content.Context, p: Pending, r: Login, go: (Step) -> Unit): String? {
    val vm = context.container.vault
    return when (r) {
        is Login.Ok -> try {
            val s = withContext(Dispatchers.Default) { Session.fromLogin(p, r.ok, context.container.store) }
            vm.disarmDuo()
            rememberKdf(context, s)
            vm.loggedIn(s)
            null
        } catch (e: Exception) {
            errorText(context, e)
        }
        is Login.TwoFactor -> { go(Step.TwoFactor(p, r.providers, r.details)); null }
        Login.NewDevice -> { go(Step.NewDevice(p)); null }
    }
}

/** After a login that worked: this phone remembers the account's key-stretching settings, and says so when they're weak. */
private suspend fun rememberKdf(context: android.content.Context, s: Session) {
    val a = s.account()
    val kdf = a.kdf()
    withContext(Dispatchers.IO) { context.container.store.rememberKdf(KdfGuard.accountKey(a.region, a.base, a.email), kdf) }
    if (KdfGuard.belowRecommended(kdf)) context.container.vault.kdfAdvice.value = kdf
}

/** The server asks for weaker key stretching than before: explain, and only go on when you changed it yourself. */
@Composable
private fun KdfLoweredDialog(e: KdfLoweredException, onCancel: () -> Unit, onContinue: () -> Unit) {
    CtrlAlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.kdf_lowered_title), style = MaterialTheme.typography.titleLarge) },
        text = { Text(stringResource(R.string.kdf_lowered_body, KdfGuard.describe(e.before), KdfGuard.describe(e.now))) },
        confirmButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
        dismissButton = { TextButton(onClick = onContinue) { Text(stringResource(R.string.kdf_lowered_continue), color = CtrlColors.Text) } },
        guard = true,
    )
}

@Composable
private fun FormPage(title: String?, onBack: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    if (onBack != null) BackHandler(onBack = onBack)
    Surface(Modifier.fillMaxSize().pulseBackground(), color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = Gutter, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) {
                    CtrlSquareButton(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back), onClick = onBack)
                    Spacer(Modifier.size(14.dp))
                    if (title != null) Text(title, style = MaterialTheme.typography.titleLarge, color = CtrlColors.Text)
                } else {
                    CtrlWordmark("Vault")
                }
            }
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Gutter).padding(bottom = 32.dp).widthIn(max = 480.dp).align(Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                content = content,
            )
        }
    }
}

@Composable
fun PasswordField(value: String, onChange: (String) -> Unit, label: String, onDone: () -> Unit = {}, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(false) }
    CtrlTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        trailingIcon = { IconButton(onClick = { shown = !shown }) { Icon(if (shown) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, stringResource(R.string.show)) } },
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
fun PlainField(value: String, onChange: (String) -> Unit, label: String, placeholder: String? = null, keyboard: KeyboardType = KeyboardType.Text, modifier: Modifier = Modifier) {
    CtrlTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
        modifier = modifier.fillMaxWidth(),
    )
}

/** Three or so choices side by side (the region on the login screen, the generator's kind). */
@Composable
fun Segmented(options: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    // Large text: longer names stand under each other instead of being cut.
    val stacked = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.3f && options.any { it.second.length > 8 }
    val frame = modifier.fillMaxWidth().clip(CtrlShapes.Field).background(CtrlColors.Surface).border(1.dp, CtrlColors.ControlOutline, CtrlShapes.Field).padding(4.dp)
    val choices: @Composable (Modifier) -> Unit = { each ->
        options.forEach { (k, label) ->
            val sel = k == selected
            Box(
                each.heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).background(if (sel) CtrlColors.Accent else Color.Transparent).clickable { onPick(k) }.padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = MaterialTheme.typography.labelLarge, color = if (sel) CtrlColors.OnAccent else CtrlColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = MaterialTheme.typography.labelLarge.fontSize * 0.6f, maxFontSize = MaterialTheme.typography.labelLarge.fontSize, stepSize = androidx.compose.ui.unit.TextUnit(1f, androidx.compose.ui.unit.TextUnitType.Sp)), textAlign = TextAlign.Center)
            }
        }
    }
    if (stacked) Column(frame, verticalArrangement = Arrangement.spacedBy(4.dp)) { choices(Modifier.fillMaxWidth()) }
    else Row(frame, horizontalArrangement = Arrangement.spacedBy(4.dp)) { choices(Modifier.weight(1f)) }
}

@Composable
private fun ErrorLine(text: String?) {
    if (!text.isNullOrEmpty()) Text(text, style = MaterialTheme.typography.bodyMedium, color = CtrlColors.Error)
}

@Composable
private fun LoginForm(go: (Step) -> Unit) {
    val context = LocalContext.current
    val texts = LocalResources.current
    val c = context.container
    val scope = rememberCoroutineScope()
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    var region by remember { mutableStateOf(settings.lastRegion.ifEmpty { "us" }) }
    var server by remember { mutableStateOf(settings.lastServer) }
    var email by remember { mutableStateOf(settings.lastEmail) }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var apiKey by remember { mutableStateOf(false) }
    var lowered by remember { mutableStateOf<KdfLoweredException?>(null) }

    fun submit(acceptLower: Boolean = false) {
        val mail = email.trim()
        when {
            mail.isEmpty() || !mail.contains('@') -> { error = texts.getString(R.string.enter_email); return }
            password.isEmpty() -> { error = texts.getString(R.string.enter_master_password); return }
            region == "self" && server.isBlank() -> { error = texts.getString(R.string.enter_server); return }
        }
        if (busy) return
        busy = true
        error = null
        val pw = password
        scope.launch {
            try {
                val p = withContext(Dispatchers.IO) {
                    val remembered = if (acceptLower) null else c.store.rememberedKdf(KdfGuard.accountKey(region, server.trim(), mail))
                    Pending.start(region, server.trim(), c.vault.deviceId, c.vault.deviceName, mail, pw, remembered)
                }
                val r = withContext(Dispatchers.IO) { p.login() }
                password = ""
                error = handle(context, p, r, go)
            } catch (e: KdfLoweredException) {
                // Nothing was sent. The password stays in the field for "I changed it myself".
                lowered = e
            } catch (e: Exception) {
                error = errorText(context, e)
            } finally {
                busy = false
            }
        }
    }

    FormPage(null, null) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(22.dp)).background(CtrlColors.Accent), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Key, null, Modifier.size(30.dp), tint = CtrlColors.OnAccent)
            }
            Text(stringResource(R.string.log_in), style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold), color = CtrlColors.Text)
            Text(stringResource(R.string.login_intro), style = MaterialTheme.typography.bodyMedium, color = CtrlColors.Muted)
        }
        SectionLabel(stringResource(R.string.server), Modifier.padding(start = 4.dp, top = 6.dp))
        Segmented(listOf("us" to "US", "eu" to "EU", "self" to stringResource(R.string.self_hosted)), region, { region = it })
        if (region == "self") {
            PlainField(server, { server = it }, stringResource(R.string.server_address), "https://vault.example.org", KeyboardType.Uri)
            Text(stringResource(R.string.server_address_note), style = MaterialTheme.typography.bodySmall, color = CtrlColors.Muted, modifier = Modifier.padding(horizontal = 4.dp))
        } else {
            Text(if (region == "eu") "bitwarden.eu (EU)" else "bitwarden.com (US)", style = CtrlType.Data, color = CtrlColors.Muted, modifier = Modifier.padding(start = 4.dp))
        }
        PlainField(email, { email = it }, stringResource(R.string.email_address), "alex@example.org", KeyboardType.Email)
        PasswordField(password, { password = it }, stringResource(R.string.master_password), { submit() })
        lowered?.let { e -> KdfLoweredDialog(e, onCancel = { lowered = null }, onContinue = { lowered = null; submit(acceptLower = true) }) }
        ErrorLine(error)
        if (busy) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).size(28.dp), strokeWidth = 2.dp, color = CtrlColors.AccentText)
        else CtrlButton(stringResource(R.string.log_in), onClick = { submit() }, modifier = Modifier.fillMaxWidth())
        TextButton(onClick = { apiKey = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text(stringResource(R.string.log_in_api_key), color = CtrlColors.AccentText) }
        Text(stringResource(R.string.login_not_available), style = MaterialTheme.typography.bodySmall, color = CtrlColors.Muted, modifier = Modifier.padding(horizontal = 4.dp))
    }
    if (apiKey) ApiKeySheet(region, server.trim()) { apiKey = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ApiKeySheet(region: String, base: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val texts = LocalResources.current
    val c = context.container
    val scope = rememberCoroutineScope()
    var id by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val where = when (region) {
        "self" -> base
        "eu" -> "bitwarden.eu"
        else -> "bitwarden.com"
    }
    CtrlBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.log_in_api_key), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.api_key_intro, where), style = MaterialTheme.typography.bodyMedium, color = CtrlColors.Muted)
            PlainField(id, { id = it }, "client_id", "user.…")
            PasswordField(secret, { secret = it }, "client_secret")
            PasswordField(pw, { pw = it }, stringResource(R.string.master_password))
            ErrorLine(error)
            CtrlButton(stringResource(R.string.log_in), enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                if (id.isBlank() || secret.isBlank() || pw.isEmpty()) {
                    error = texts.getString(R.string.fill_in_all_three)
                    return@CtrlButton
                }
                busy = true
                error = null
                val (i, s, p) = Triple(id.trim(), secret.trim(), pw)
                scope.launch {
                    try {
                        val session = withContext(Dispatchers.IO) { Session.fromApiKey(region, base, c.vault.deviceId, c.vault.deviceName, i, s, p, c.store) { mail -> c.store.rememberedKdf(KdfGuard.accountKey(region, base, mail)) } }
                        rememberKdf(context, session)
                        c.vault.loggedIn(session)
                        onDismiss()
                    } catch (e: Exception) {
                        error = errorText(context, e)
                    } finally {
                        busy = false
                    }
                }
            })
        }
    }
}

private fun providerName(context: android.content.Context, p: Int): String = when (p) {
    0 -> context.getString(R.string.authenticator_app)
    1 -> context.getString(R.string.email)
    2, 6 -> "Duo"
    3 -> "YubiKey OTP"
    7 -> context.getString(R.string.fido2)
    8 -> context.getString(R.string.recovery_code)
    else -> context.getString(R.string.other_method)
}

private fun supported(p: Int) = p in setOf(0, 1, 2, 3, 6)

@Composable
private fun TwoFactorScreen(s: Step.TwoFactor, onBack: () -> Unit, go: (Step) -> Unit) {
    val context = LocalContext.current
    val texts = LocalResources.current
    val vm = context.container.vault
    val scope = rememberCoroutineScope()
    // The order the Bitwarden apps prefer: Duo, YubiKey, authenticator, e-mail.
    val usable = remember(s) { s.providers.filter(::supported).sortedBy { listOf(6, 2, 3, 0, 1).indexOf(it) } }
    var current by remember(s) { mutableIntStateOf(usable.firstOrNull() ?: -1) }
    var code by remember { mutableStateOf("") }
    var remember by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var choose by remember { mutableStateOf(false) }

    fun submit(token: String) {
        if (token.isBlank() || busy) return
        busy = true
        error = null
        val tf = Triple(current, token.trim().replace(" ", ""), remember)
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { s.p.login(tf) }
                if (r is Login.TwoFactor) error = texts.getString(R.string.code_didnt_work)
                else error = handle(context, s.p, r, go)
            } catch (e: Exception) {
                error = errorText(context, e)
            } finally {
                busy = false
            }
        }
    }

    // Duo: bitwarden:// links are accepted only while this screen waits for one.
    DisposableEffect(current) {
        if (current == 2 || current == 6) vm.armDuo { c, st -> scope.launch { submit("$c|$st") } }
        onDispose { vm.disarmDuo() }
    }
    // Bitwarden sends the e-mail as soon as e-mail is chosen, unless it's the only method (the server did).
    LaunchedEffect(current) {
        code = ""
        if (current == 1 && usable.size > 1) runCatching { withContext(Dispatchers.IO) { s.p.sendEmailCode() } }.onFailure { if (it is kotlin.coroutines.cancellation.CancellationException) throw it; error = errorText(context, it) }
    }

    FormPage(stringResource(R.string.two_step_login), onBack) {
        if (usable.isEmpty()) {
            Text(stringResource(R.string.two_step_none, s.providers.joinToString(", ") { providerName(context, it) }), style = MaterialTheme.typography.bodyMedium, color = CtrlColors.Muted)
            return@FormPage
        }
        Text(providerName(context, current), style = MaterialTheme.typography.titleLarge, color = CtrlColors.Text)
        val d = s.details[current.toString()]
        when (current) {
            0 -> Text(stringResource(R.string.two_step_authenticator), color = CtrlColors.Muted)
            1 -> {
                Text(stringResource(R.string.two_step_email, d.str("Email") ?: ""), color = CtrlColors.Muted)
                TextButton(onClick = {
                    scope.launch {
                        runCatching { withContext(Dispatchers.IO) { s.p.sendEmailCode() } }
                            .onSuccess { toast(context, R.string.code_sent) }
                            .onFailure { error = errorText(context, it) }
                    }
                }) { Text(stringResource(R.string.send_code_again), color = CtrlColors.AccentText) }
            }
            2, 6 -> {
                Text(stringResource(R.string.two_step_duo), color = CtrlColors.Muted)
                // Duo's page comes from the server: only an https:// address is opened, never another scheme.
                val url = d.str("AuthUrl")?.takeIf { runCatching { Uri.parse(it).scheme == "https" }.getOrDefault(false) }
                CtrlButton(stringResource(R.string.open_duo), icon = Icons.Outlined.OpenInBrowser, enabled = url != null, modifier = Modifier.fillMaxWidth(), onClick = {
                    vm.expectReturn()
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                })
            }
            3 -> Text(stringResource(R.string.two_step_yubikey), color = CtrlColors.Muted)
        }
        PlainField(
            code, { code = it },
            if (current == 2 || current == 6) "bitwarden://duo-callback?…" else stringResource(R.string.code),
            keyboard = if (current == 0 || current == 1) KeyboardType.Number else KeyboardType.Text,
        )
        Row(Modifier.fillMaxWidth().clickable { remember = !remember }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.remember_me), Modifier.weight(1f), color = CtrlColors.Text)
            CtrlSwitch(remember, onCheckedChange = { remember = it })
        }
        ErrorLine(error)
        if (busy) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).size(28.dp), strokeWidth = 2.dp, color = CtrlColors.AccentText)
        else CtrlButton(stringResource(R.string.continue_), modifier = Modifier.fillMaxWidth(), onClick = {
            val t = code.trim()
            // A pasted Duo callback address: the same as the browser handing it back.
            if (t.startsWith("bitwarden://")) {
                if (!vm.duoCallback(Uri.parse(t))) error = texts.getString(R.string.code_didnt_work)
            } else {
                submit(t)
            }
        })
        if (usable.size > 1) TextButton(onClick = { choose = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text(stringResource(R.string.use_another_method), color = CtrlColors.AccentText) }
        val unsupported = s.providers.filterNot(::supported).map { providerName(context, it) }
        if (unsupported.isNotEmpty()) Text(stringResource(R.string.not_available_here, unsupported.joinToString(", ")), style = MaterialTheme.typography.bodySmall, color = CtrlColors.Muted)
    }
    if (choose) {
        CtrlBottomSheet(onDismissRequest = { choose = false }) {
            Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
                usable.forEach { p ->
                    Text(
                        providerName(context, p),
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (p == current) CtrlColors.AccentText else CtrlColors.Text,
                        modifier = Modifier.fillMaxWidth().clickable { current = p; choose = false }.padding(horizontal = 24.dp, vertical = 16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun NewDeviceScreen(p: Pending, onBack: () -> Unit, go: (Step) -> Unit) {
    val context = LocalContext.current
    val texts = LocalResources.current
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    FormPage(stringResource(R.string.verify_its_you), onBack) {
        Text(stringResource(R.string.new_device_body, p.email), color = CtrlColors.Muted)
        PlainField(code, { code = it }, stringResource(R.string.code), keyboard = KeyboardType.Number)
        ErrorLine(error)
        if (busy) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).size(28.dp), strokeWidth = 2.dp, color = CtrlColors.AccentText)
        else CtrlButton(stringResource(R.string.continue_), modifier = Modifier.fillMaxWidth(), onClick = {
            val otp = code.trim()
            if (otp.isEmpty()) return@CtrlButton
            busy = true
            error = null
            scope.launch {
                try {
                    val r = withContext(Dispatchers.IO) { p.login(newDeviceOtp = otp) }
                    if (r == Login.NewDevice) error = texts.getString(R.string.code_didnt_work) else error = handle(context, p, r, go)
                } catch (e: Exception) {
                    error = errorText(context, e)
                } finally {
                    busy = false
                }
            }
        })
        TextButton(onClick = {
            scope.launch {
                runCatching { withContext(Dispatchers.IO) { p.resendNewDeviceCode() } }
                    .onSuccess { toast(context, R.string.code_sent) }
                    .onFailure { error = errorText(context, it) }
            }
        }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text(stringResource(R.string.send_code_again), color = CtrlColors.AccentText) }
    }
}

