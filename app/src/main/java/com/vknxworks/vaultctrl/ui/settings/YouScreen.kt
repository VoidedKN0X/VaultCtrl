package com.vknxworks.vaultctrl.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vknxworks.vaultctrl.BuildConfig
import com.vknxworks.vaultctrl.R
import com.vknxworks.vaultctrl.container
import com.vknxworks.vaultctrl.ui.common.whenText
import com.vknxworks.vaultctrl.ui.components.ConfirmDialog
import com.vknxworks.vaultctrl.ui.components.CtrlButton
import com.vknxworks.vaultctrl.ui.components.CtrlSquareButton
import com.vknxworks.vaultctrl.ui.components.Group
import com.vknxworks.vaultctrl.ui.components.GroupRow
import com.vknxworks.vaultctrl.ui.components.SectionLabel
import com.vknxworks.vaultctrl.ui.lock.logOutBody
import com.vknxworks.vaultctrl.ui.lock.logOutLabel
import com.vknxworks.vaultctrl.ui.nav.FoldersRoute
import com.vknxworks.vaultctrl.ui.nav.HealthRoute
import com.vknxworks.vaultctrl.ui.nav.LocalNavigator
import com.vknxworks.vaultctrl.ui.nav.SettingsRoute
import com.vknxworks.vaultctrl.ui.theme.CtrlColors
import com.vknxworks.vaultctrl.ui.theme.CtrlType
import com.vknxworks.vaultctrl.ui.theme.Gutter

private const val SPONSOR_URL = "https://github.com/sponsors/VoidedKN0X"
private const val REPO_URL = "https://github.com/VoidedKN0X/VaultCtrl"
private const val ISSUES_URL = "https://github.com/VoidedKN0X/VaultCtrl/issues"
private const val LICENCE_URL = "https://www.gnu.org/licenses/gpl-3.0.html"

/**
 * The You page, opened from the profile picture on every tab: the account (sync, folders, vault health, lock, log
 * out), the way into Settings, and the About section every Ctrl app ends with.
 */
@Composable
fun YouScreen() {
    val context = LocalContext.current
    val c = context.container
    val nav = LocalNavigator.current
    val syncing by c.vault.syncing.collectAsStateWithLifecycle()
    c.vault.vault.collectAsStateWithLifecycle().value
    val account = c.vault.account()
    var confirmLogout by remember { mutableStateOf(false) }

    fun open(url: String) {
        try {
            c.vault.expectReturn()
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = Gutter, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            CtrlSquareButton(Icons.Outlined.Close, stringResource(R.string.back), onClick = nav::back)
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { SectionLabel(stringResource(R.string.label_profile)) }
            Spacer(Modifier.size(44.dp))
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 10.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(68.dp).clip(RoundedCornerShape(22.dp)).background(CtrlColors.Accent), contentAlignment = Alignment.Center) {
                    Text((account?.email?.firstOrNull() ?: '?').uppercaseChar().toString(), style = MaterialTheme.typography.headlineMedium, color = CtrlColors.OnAccent)
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(account?.name?.ifEmpty { null } ?: account?.email ?: "", style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(account?.email?.takeIf { account.name.isNotEmpty() }, account?.host()).joinToString(" · "), style = CtrlType.Data, color = CtrlColors.Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }

            Group(stringResource(R.string.account)) {
                GroupRow(
                    stringResource(R.string.sync_now),
                    if (syncing) stringResource(R.string.syncing) else if ((account?.lastSync ?: 0) > 0) stringResource(R.string.last_sync, whenText(account!!.lastSync)) else stringResource(R.string.never_lower),
                    icon = Icons.Outlined.Sync,
                    onClick = { c.vault.sync() },
                )
                GroupRow(stringResource(R.string.folders), stringResource(R.string.folders_sub), icon = Icons.Outlined.Folder, showChevron = true, onClick = { nav.navigate(FoldersRoute) })
                GroupRow(stringResource(R.string.vault_health), stringResource(R.string.vault_health_sub), icon = Icons.Outlined.HealthAndSafety, showChevron = true, onClick = { nav.navigate(HealthRoute) })
                GroupRow(stringResource(R.string.lock_now), icon = Icons.Outlined.Lock, onClick = { c.vault.lock() })
                GroupRow(stringResource(R.string.log_out), stringResource(R.string.log_out_sub), icon = Icons.AutoMirrored.Outlined.Logout, titleColor = CtrlColors.Error, onClick = { confirmLogout = true })
            }

            Group(stringResource(R.string.label_app)) {
                GroupRow(stringResource(R.string.settings), stringResource(R.string.settings_subtitle), icon = Icons.Outlined.Tune, showChevron = true, onClick = { nav.navigate(SettingsRoute) })
            }

            Group(stringResource(R.string.group_about), footer = stringResource(R.string.not_affiliated)) {
                GroupRow(stringResource(R.string.bugs_title), stringResource(R.string.bugs_subtitle), icon = Icons.Outlined.BugReport, showChevron = true, onClick = { open(ISSUES_URL) })
                GroupRow(stringResource(R.string.source_title), stringResource(R.string.source_subtitle), icon = Icons.Outlined.Code, showChevron = true, onClick = { open(REPO_URL) })
                GroupRow(stringResource(R.string.licence_title), stringResource(R.string.licence_subtitle), icon = Icons.Outlined.Gavel, value = "GPL-3.0", onClick = { open(LICENCE_URL) })
            }

            Column(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CtrlButton(stringResource(R.string.support_title), onClick = { open(SPONSOR_URL) }, icon = Icons.Outlined.FavoriteBorder, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.label_footer_badges).uppercase(), style = CtrlType.Label.copy(letterSpacing = 0.12.em), color = CtrlColors.Muted, textAlign = TextAlign.Center)
                Text(stringResource(R.string.about_footer, BuildConfig.VERSION_NAME), style = CtrlType.Data, color = CtrlColors.Muted, textAlign = TextAlign.Center)
            }
        }
    }
    if (confirmLogout) ConfirmDialog(stringResource(R.string.log_out_q), logOutBody(c.vault), logOutLabel(c.vault), { confirmLogout = false }) {
        confirmLogout = false
        c.vault.logout()
    }
}
