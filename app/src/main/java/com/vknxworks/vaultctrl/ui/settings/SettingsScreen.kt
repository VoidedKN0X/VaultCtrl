package com.vknxworks.vaultctrl.ui.settings

import android.content.Intent
import android.net.Uri
import android.view.autofill.AutofillManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.material.icons.outlined.ScreenLockPortrait
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vknxworks.vaultctrl.R
import com.vknxworks.vaultctrl.container
import com.vknxworks.vaultctrl.data.crypto.UnlockKeys
import com.vknxworks.vaultctrl.data.settings.AppSettings
import com.vknxworks.vaultctrl.data.settings.CLIPBOARD_CLEARS
import com.vknxworks.vaultctrl.data.settings.SettingsBackups
import com.vknxworks.vaultctrl.data.settings.VAULT_TIMEOUTS
import com.vknxworks.vaultctrl.ui.common.toast
import com.vknxworks.vaultctrl.ui.components.CtrlAlertDialog
import com.vknxworks.vaultctrl.ui.components.CtrlTextField
import com.vknxworks.vaultctrl.ui.components.Group
import com.vknxworks.vaultctrl.ui.components.GroupChoice
import com.vknxworks.vaultctrl.ui.components.GroupRow
import com.vknxworks.vaultctrl.ui.components.GroupSwitch
import com.vknxworks.vaultctrl.ui.components.ScreenTopBar
import com.vknxworks.vaultctrl.ui.lock.Biometric
import com.vknxworks.vaultctrl.ui.lock.GuardWindow
import com.vknxworks.vaultctrl.ui.lock.PIN_MAX
import com.vknxworks.vaultctrl.ui.lock.PIN_MIN
import com.vknxworks.vaultctrl.ui.lock.RepromptDialog
import com.vknxworks.vaultctrl.ui.lock.findActivity
import com.vknxworks.vaultctrl.ui.theme.CtrlColors
import com.vknxworks.vaultctrl.ui.theme.PulseAccent
import com.vknxworks.vaultctrl.ui.vault.matchLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** The text for a vault timeout. */
fun timeoutLabel(context: android.content.Context, secs: Long): String = when {
    secs == 0L -> context.getString(R.string.immediately)
    secs == -1L -> context.getString(R.string.when_restarts)
    secs == -2L -> context.getString(R.string.never)
    secs < 3600 -> context.getString(if (secs / 60 == 1L) R.string.n_minute else R.string.n_minutes, secs / 60)
    else -> context.getString(if (secs / 3600 == 1L) R.string.n_hour else R.string.n_hours, secs / 3600)
}

/** Settings, opened from the You page: security, vault, autofill, appearance, privacy and the settings backup. */
@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val texts = LocalResources.current
    val c = context.container
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    /** [then] only when it is saved; what couldn't be saved says so itself. Both are done also when you leave the page at once. */
    fun set(then: () -> Unit = {}, t: (AppSettings) -> AppSettings) {
        c.appScope.launch(Dispatchers.Main) { if (c.settings.update(transform = t)) then() }
    }
    // Re-read the unlock state whenever the screen comes back (e.g. after the fingerprint prompt).
    var refresh by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) { lifecycle.currentStateFlow.collect { if (it == Lifecycle.State.RESUMED) refresh++ } }
    val u = remember(refresh) { c.store.unlockState() }
    var pinDialog by remember { mutableStateOf(false) }
    // What makes the vault easier to open waits here for the master password. Making it stricter asks nothing.
    var easier by remember { mutableStateOf<(() -> Unit)?>(null) }

    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(stringResource(R.string.settings))
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(top = 4.dp, bottom = 24.dp)) {
            Group(stringResource(R.string.security), footer = stringResource(R.string.security_footer)) {
                GroupSwitch(
                    stringResource(R.string.unlock_with_pin),
                    stringResource(if (u.pinSet && !c.store.pinPersistent()) R.string.pin_needs_password_restart else R.string.instead_of_master_password),
                    checked = u.pinSet,
                    icon = Icons.Outlined.Pin,
                ) { on ->
                    if (on) easier = { pinDialog = true } else { c.vault.disablePin(); refresh++ }
                }
                val bioAvailable = remember { Biometric.available(context) }
                GroupSwitch(
                    stringResource(R.string.unlock_with_fingerprint),
                    stringResource(if (bioAvailable || u.bioWrapped.isNotEmpty()) R.string.fingerprint_sub else R.string.set_up_fingerprint_first),
                    checked = u.bioWrapped.isNotEmpty(),
                    icon = Icons.Outlined.Fingerprint,
                ) { on ->
                    if (!on) { c.vault.disableFingerprint(); refresh++; return@GroupSwitch }
                    if (!bioAvailable) {
                        toast(context, R.string.set_up_fingerprint_first)
                        return@GroupSwitch
                    }
                    // Asked first: a finger added with the phone's own PIN would otherwise get in from then on.
                    easier = turnOn@{
                        val activity = context.findActivity()
                        val cipher = UnlockKeys.biometricEnrolCipher()
                        if (activity == null || cipher == null) {
                            toast(context, R.string.fingerprint_setup_failed)
                            return@turnOn
                        }
                        Biometric.prompt(activity, texts.getString(R.string.unlock_with_fingerprint), texts.getString(R.string.fingerprint_sub), texts.getString(R.string.cancel), cipher, onError = { e -> if (e != null) toast(context, e) }) { unlocked ->
                            if (c.vault.enableFingerprint(unlocked)) toast(context, R.string.fingerprint_on) else toast(context, R.string.fingerprint_setup_failed)
                            refresh++
                        }
                    }
                }
                GroupChoice(stringResource(R.string.vault_timeout), VAULT_TIMEOUTS.map { it to timeoutLabel(context, it) }, settings.vaultTimeout, icon = Icons.Outlined.Timer) { t ->
                    val change = {
                        set(then = {
                            c.vault.timeoutChanged(t)
                            if (t == -2L) toast(context, R.string.never_lock_warning)
                        }) { it.copy(vaultTimeout = t) }
                    }
                    if (SettingsBackups.looseness(t) > SettingsBackups.looseness(settings.vaultTimeout)) easier = change else change()
                }
                GroupChoice(stringResource(R.string.vault_timeout_action), listOf("lock" to stringResource(R.string.lock), "logout" to stringResource(R.string.log_out)), settings.timeoutAction, icon = Icons.AutoMirrored.Outlined.Logout) { a ->
                    val change = { set { it.copy(timeoutAction = a) } }
                    if (a == "lock" && settings.timeoutAction != "lock") easier = change else change()
                }
                GroupSwitch(stringResource(R.string.lock_with_phone), stringResource(R.string.lock_with_phone_sub), checked = settings.lockWithPhone, icon = Icons.Outlined.ScreenLockPortrait) { on ->
                    val change = { set { it.copy(lockWithPhone = on) } }
                    if (on) change() else easier = change
                }
                GroupChoice(stringResource(R.string.clear_clipboard), CLIPBOARD_CLEARS.map { s -> s to clipLabel(context, s) }, settings.clipboardClear, icon = Icons.Outlined.ContentPaste) { s -> set { it.copy(clipboardClear = s) } }
            }

            Group(stringResource(R.string.vault)) {
                GroupSwitch(stringResource(R.string.show_icons), stringResource(R.string.show_icons_sub), checked = settings.showIcons, icon = Icons.Outlined.Language) { on -> set { it.copy(showIcons = on) } }
                GroupSwitch(stringResource(R.string.codes_in_vault), stringResource(R.string.codes_in_vault_sub), checked = settings.showTotpInList, icon = Icons.Outlined.Password) { on -> set { it.copy(showTotpInList = on) } }
                GroupSwitch(stringResource(R.string.copy_code_after_password), stringResource(R.string.copy_code_after_password_sub), checked = settings.copyTotpAfterPassword, icon = Icons.Outlined.ContentPaste) { on -> set { it.copy(copyTotpAfterPassword = on) } }
                GroupChoice(stringResource(R.string.default_match), listOf<Int?>(null, 1, 2, 3, 4, 5).map { m -> m to (if (m == null) texts.getString(R.string.match_base_domain) else matchLabel(context, m).substringAfter(" · ")) }, settings.defaultMatch, icon = Icons.Outlined.Link) { m -> set { it.copy(defaultMatch = m) } }
                GroupSwitch(stringResource(R.string.sync_on_unlock), checked = settings.syncOnUnlock, icon = Icons.Outlined.Sync) { on -> set { it.copy(syncOnUnlock = on) } }
            }

            AutofillGroup(refresh)

            Group(stringResource(R.string.pulse_appearance)) {
                GroupSwitch(stringResource(R.string.pulse_wallpaper), stringResource(R.string.pulse_wallpaper_subtitle), checked = PulseAccent.enabled, onChange = { PulseAccent.set(it) })
                GroupSwitch(stringResource(R.string.island_reduce_transparency), stringResource(R.string.island_reduce_transparency_subtitle), checked = PulseAccent.reduceTransparency, onChange = { PulseAccent.changeReduceTransparency(it) })
            }

            Group(stringResource(R.string.group_privacy), footer = stringResource(R.string.privacy_footer)) {
                GroupSwitch(stringResource(R.string.hide_screenshots), stringResource(R.string.hide_screenshots_subtitle), checked = settings.hideScreenshots, icon = Icons.Outlined.VisibilityOff) { on -> set { it.copy(hideScreenshots = on) } }
                GroupSwitch(stringResource(R.string.hide_recents), stringResource(R.string.hide_recents_subtitle), checked = settings.hideRecents, icon = Icons.Outlined.Layers) { on -> set { it.copy(hideRecents = on) } }
            }

            BackupGroup()
        }
    }
    easier?.let { change ->
        RepromptDialog(R.string.easier_unlock_body, onDismiss = { easier = null }) {
            easier = null
            change()
        }
    }
    if (pinDialog) PinDialog(settings.pinNeedsPasswordOnRestart, onDismiss = { pinDialog = false }) { pin, askAfterRestart ->
        pinDialog = false
        c.appScope.launch(Dispatchers.Main) {
            if (!c.settings.update { it.copy(pinNeedsPasswordOnRestart = askAfterRestart) }) return@launch
            if (c.vault.enablePin(pin, persistent = !askAfterRestart)) toast(context, R.string.pin_on)
            refresh++
        }
    }
}

private fun clipLabel(context: android.content.Context, s: Int): String = when {
    s == 0 -> context.getString(R.string.never)
    s < 60 -> "$s s"
    else -> "${s / 60} min"
}

/** Android's autofill service (instead of VaultCtrl for Linux's quick search window). */
@Composable
private fun AutofillGroup(refresh: Int) {
    val context = LocalContext.current
    val c = context.container
    val am = remember { context.getSystemService(AutofillManager::class.java) }
    val on = remember(refresh) { runCatching { am?.hasEnabledAutofillServices() == true }.getOrDefault(false) }
    Group(stringResource(R.string.autofill), footer = stringResource(R.string.autofill_footer)) {
        GroupRow(
            stringResource(R.string.autofill_service),
            stringResource(if (on) R.string.autofill_on else R.string.autofill_off),
            icon = Icons.Outlined.AutoAwesome,
            showChevron = !on,
            onClick = {
                c.vault.expectReturn()
                runCatching {
                    context.startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, Uri.parse("package:${context.packageName}")))
                }.onFailure { runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) } }
            },
        )
    }
}

/** Setting a PIN: 4 to 16 digits, twice, and whether it should work after VaultCtrl restarts. */
@Composable
private fun PinDialog(askDefault: Boolean, onDismiss: () -> Unit, onSet: (String, Boolean) -> Unit) {
    val texts = LocalResources.current
    var pin by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var ask by remember { mutableStateOf(askDefault) }
    var error by remember { mutableStateOf<String?>(null) }
    CtrlAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.set_a_pin)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                GuardWindow(sensitive = true)
                Text(stringResource(R.string.set_pin_body))
                Spacer(Modifier.height(10.dp))
                CtrlTextField(value = pin, onValueChange = { if (it.length <= PIN_MAX && it.all(Char::isDigit)) pin = it }, label = { Text(stringResource(R.string.pin)) }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                CtrlTextField(value = again, onValueChange = { if (it.length <= PIN_MAX && it.all(Char::isDigit)) again = it }, label = { Text(stringResource(R.string.repeat_pin)) }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
                androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(ask, { ask = it }, colors = CheckboxDefaults.colors(checkedColor = CtrlColors.Accent, checkmarkColor = CtrlColors.OnAccent))
                    Text(stringResource(R.string.ask_password_after_restart), style = MaterialTheme.typography.bodyMedium)
                }
                error?.let { Text(it, color = CtrlColors.Error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    pin.length !in PIN_MIN..PIN_MAX -> error = texts.getString(R.string.use_4_to_16_digits)
                    pin != again -> error = texts.getString(R.string.pins_dont_match)
                    else -> onSet(pin, ask)
                }
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = CtrlColors.Text) } },
        guard = true,
    )
}

