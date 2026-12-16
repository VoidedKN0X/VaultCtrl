package com.vknxworks.vaultctrl.autofill

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vknxworks.vaultctrl.R
import com.vknxworks.vaultctrl.container
import com.vknxworks.vaultctrl.data.VaultManager
import com.vknxworks.vaultctrl.data.bw.Item
import com.vknxworks.vaultctrl.data.bw.ItemType
import com.vknxworks.vaultctrl.data.bw.UriMatch
import com.vknxworks.vaultctrl.ui.common.toast
import com.vknxworks.vaultctrl.ui.components.CtrlSquareButton
import com.vknxworks.vaultctrl.ui.components.CtrlTextField
import com.vknxworks.vaultctrl.ui.components.Group
import com.vknxworks.vaultctrl.ui.components.GroupRow
import com.vknxworks.vaultctrl.ui.components.MessageView
import com.vknxworks.vaultctrl.ui.components.SectionLabel
import com.vknxworks.vaultctrl.ui.lock.GuardWindow
import com.vknxworks.vaultctrl.ui.lock.LockScreen
import com.vknxworks.vaultctrl.ui.lock.RepromptDialog
import com.vknxworks.vaultctrl.ui.theme.CtrlColors
import com.vknxworks.vaultctrl.ui.theme.Gutter
import com.vknxworks.vaultctrl.ui.theme.VaultCtrlTheme
import com.vknxworks.vaultctrl.ui.theme.pulseBackground
import com.vknxworks.vaultctrl.ui.vault.displayName

/**
 * What "Open VaultCtrl" in an autofill suggestion opens: VaultCtrl's own lock screen when the vault is locked, then a
 * search over the logins (the ones for this app or website first). The login you pick is filled; a protected item asks
 * for the master password first. Not exported: only Android's autofill can open it, with VaultCtrl's own request.
 */
class AutofillActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A password manager's own screens are never offered to another autofill service (no "save to …" prompt for
        // the master password, an item's password or a TOTP secret).
        window.decorView.importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setRecentsScreenshotEnabled(false)
        val usernameIds = intent.getParcelableArrayListExtra(EXTRA_USERNAME_IDS, AutofillId::class.java) ?: arrayListOf()
        val passwordIds = intent.getParcelableArrayListExtra(EXTRA_PASSWORD_IDS, AutofillId::class.java) ?: arrayListOf()
        val target = UriMatch.Target(intent.getStringExtra(EXTRA_PACKAGE), intent.getStringExtra(EXTRA_WEB_DOMAIN), intent.getStringExtra(EXTRA_WEB_SCHEME))
        setResult(Activity.RESULT_CANCELED)
        setContent {
            val c = LocalContext.current.container
            val state by c.vault.state.collectAsStateWithLifecycle()
            GuardWindow(true, sensitive = state != VaultManager.State.UNLOCKED)
            VaultCtrlTheme(isSystemInDarkTheme()) {
                when (state) {
                    VaultManager.State.UNLOCKED -> Picker(target, onCancel = ::finish) { item -> fill(item, usernameIds, passwordIds) }
                    VaultManager.State.LOCKED -> LockScreen(onBack = ::finish)
                    VaultManager.State.LOADING -> Box(Modifier.fillMaxSize().pulseBackground())
                    else -> Surface(Modifier.fillMaxSize().pulseBackground(), color = Color.Transparent) {
                        BackHandler(onBack = ::finish)
                        MessageView(Icons.AutoMirrored.Outlined.Login, stringResource(R.string.not_logged_in), stringResource(R.string.open_and_log_in_first), Modifier.statusBarsPadding())
                    }
                }
            }
        }
    }

    private fun fill(item: Item, usernameIds: List<AutofillId>, passwordIds: List<AutofillId>) {
        val ds = VaultAutofillService.dataset(this, item, usernameIds, passwordIds, null)
        if (ds == null) {
            toast(this, R.string.nothing_to_fill)
            return
        }
        setResult(Activity.RESULT_OK, Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, ds))
        finish()
    }

    companion object {
        const val EXTRA_USERNAME_IDS = "username_ids"
        const val EXTRA_PASSWORD_IDS = "password_ids"
        const val EXTRA_PACKAGE = "package"
        const val EXTRA_WEB_DOMAIN = "web_domain"
        const val EXTRA_WEB_SCHEME = "web_scheme"
    }
}

@Composable
private fun Picker(target: UriMatch.Target, onCancel: () -> Unit, onPick: (Item) -> Unit) {
    val context = LocalContext.current
    val c = context.container
    val vault by c.vault.vault.collectAsStateWithLifecycle()
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var reprompt by remember { mutableStateOf<Item?>(null) }
    val logins = vault?.items?.filter { it.kind == ItemType.LOGIN && it.deleted == null && !it.broken } ?: emptyList()
    val matching = remember(vault) { UriMatch.logins(logins, target, settings.defaultMatch) }
    val shown = remember(vault, query) { if (query.isBlank()) logins.filter { it !in matching } else logins.filter { it.matches(query) } }
    fun pick(it: Item) = if (it.reprompt) reprompt = it else onPick(it)
    BackHandler(onBack = onCancel)
    Surface(Modifier.fillMaxSize().pulseBackground(), color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 12.dp)) {
                CtrlSquareButton(Icons.Outlined.Close, stringResource(R.string.cancel), onClick = onCancel)
                Column(Modifier.padding(start = 14.dp).weight(1f)) {
                    Text(stringResource(R.string.autofill_pick_title), style = MaterialTheme.typography.titleLarge)
                    Text(target.webHost ?: target.packageName ?: "", style = MaterialTheme.typography.bodySmall, color = CtrlColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            CtrlTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.search_hint)) },
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 4.dp),
            )
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (query.isBlank() && matching.isNotEmpty()) item {
                    Group(stringResource(R.string.autofill_for_this)) {
                        matching.forEach { GroupRow(displayName(context, it), it.login.username, onClick = { pick(it) }) }
                    }
                }
                if (shown.isNotEmpty()) item { SectionLabel(stringResource(R.string.all_items), Modifier.padding(start = Gutter + 16.dp, top = 12.dp, bottom = 4.dp)) }
                items(shown, key = { it.id }) { item ->
                    Box(Modifier.padding(horizontal = Gutter)) { GroupRow(displayName(context, item), item.login.username, onClick = { pick(item) }) }
                }
                if (shown.isEmpty() && matching.isEmpty()) item { MessageView(Icons.Outlined.Search, stringResource(R.string.no_matches)) }
            }
        }
    }
    reprompt?.let { item -> RepromptDialog(onDismiss = { reprompt = null }) { reprompt = null; onPick(item) } }
}
