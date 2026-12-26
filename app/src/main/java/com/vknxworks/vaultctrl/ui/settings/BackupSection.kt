package com.vknxworks.vaultctrl.ui.settings

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vknxworks.vaultctrl.R
import com.vknxworks.vaultctrl.container
import com.vknxworks.vaultctrl.data.ChosenFile
import com.vknxworks.vaultctrl.data.settings.BackupFormatException
import com.vknxworks.vaultctrl.data.settings.SettingsBackup
import com.vknxworks.vaultctrl.data.settings.SettingsBackups
import com.vknxworks.vaultctrl.ui.components.CtrlAlertDialog
import com.vknxworks.vaultctrl.ui.components.Group
import com.vknxworks.vaultctrl.ui.components.GroupRow
import com.vknxworks.vaultctrl.ui.theme.CtrlColors
import com.vknxworks.vaultctrl.ui.theme.PulseAccent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Export and import of VaultCtrl's settings as a JSON file in a place you pick, in VaultCtrl for Linux's format.
 * Never the vault, the account, keys or the PIN; importing asks first, and security settings only get stricter.
 */
@Composable
fun BackupGroup() {
    val context = LocalContext.current
    val c = context.container
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<SettingsBackup?>(null) }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val app = context.applicationContext
        c.appScope.launch {
            val ok = runCatching {
                withContext(Dispatchers.IO) {
                    // From what is saved: Android may have started VaultCtrl anew while the place was being chosen.
                    val own = c.settings.known()
                    if (own == null) {
                        ChosenFile.deleteIfEmpty(app.contentResolver, uri)
                        error("can't be read")
                    }
                    val text = SettingsBackups.export(SettingsBackups.from(own, PulseAccent.enabled, PulseAccent.reduceTransparency))
                    ChosenFile.write(app.contentResolver, uri) { it.write(text.toByteArray(Charsets.UTF_8)) }
                }
            }.isSuccess
            withContext(Dispatchers.Main) { Toast.makeText(app, if (ok) R.string.backup_saved else R.string.backup_save_failed, Toast.LENGTH_LONG).show() }
        }
    }

    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = runCatching {
                val text = withContext(Dispatchers.IO) { readSmall(context, uri) } ?: throw BackupFormatException(newer = false)
                SettingsBackups.parse(text)
            }
            result.onSuccess { pending = it }.onFailure { e ->
                Toast.makeText(context, if (e is BackupFormatException && e.newer) R.string.backup_too_new else R.string.backup_not_valid, Toast.LENGTH_LONG).show()
            }
        }
    }

    Group(stringResource(R.string.backup_title), footer = stringResource(R.string.backup_footer)) {
        GroupRow(stringResource(R.string.backup_save), stringResource(R.string.backup_save_sub), icon = Icons.Outlined.FileDownload, onClick = { c.vault.expectReturn(); save.launch("vaultctrl-settings.json") })
        GroupRow(stringResource(R.string.backup_restore), stringResource(R.string.backup_restore_sub), icon = Icons.Outlined.FileUpload, onClick = { c.vault.expectReturn(); open.launch(arrayOf("application/json", "text/*", "application/octet-stream")) })
    }

    pending?.let { b ->
        CtrlAlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(stringResource(R.string.backup_restore_title), style = MaterialTheme.typography.titleLarge) },
            text = { Text(stringResource(R.string.backup_restore_body), style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton(onClick = {
                    pending = null
                    val app = context.applicationContext
                    c.appScope.launch {
                        val before = c.settings.settings.value.vaultTimeout
                        // What couldn't be saved says so itself.
                        if (!c.settings.update { SettingsBackups.apply(b, it) }) return@launch
                        val after = c.settings.settings.value.vaultTimeout
                        if (after != before) c.vault.timeoutChanged(after)
                        withContext(Dispatchers.Main) {
                            b.settings.systemAccent?.let { PulseAccent.set(it) }
                            b.settings.reduceTransparency?.let { PulseAccent.changeReduceTransparency(it) }
                            Toast.makeText(app, R.string.backup_restored, Toast.LENGTH_LONG).show()
                        }
                    }
                }) { Text(stringResource(R.string.backup_restore_confirm)) }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(R.string.cancel), color = CtrlColors.Text) } },
        )
    }
}

private fun readSmall(context: Context, uri: Uri): String? =
    context.contentResolver.openInputStream(uri)?.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > SettingsBackups.MAX_BYTES) return@use null
        }
        out.toString(Charsets.UTF_8.name())
    }
