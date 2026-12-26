package com.vknxworks.vaultctrl.ui.components

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vknxworks.vaultctrl.R
import com.vknxworks.vaultctrl.data.settings.SafePrefs
import java.io.IOException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Says that the settings can't be read, once per start and when a change was refused. Put it where the app is unlocked,
 * never over the lock page: starting over also puts the vault timeout back to the standard.
 */
@Composable
fun SettingsNotice(prefs: SafePrefs, afterStartOver: suspend () -> Unit = {}) {
    val show by prefs.notice.collectAsStateWithLifecycle()
    if (show) SettingsNotice(prefs::dismissNotice, prefs::tryAgain) {
        // Leaving the app at this moment doesn't come between the two.
        withContext(NonCancellable) { prefs.startOver(); afterStartOver() }
    }
}

/**
 * The same for settings that are kept in another way. [tryAgain]: true when they are there. [startOver] throws an IOException
 * when it didn't work. [goOn]: the text of a button of its own for [onDismiss], when going on without the settings shows
 * something; a tap outside and the back key then don't close this.
 */
@Composable
fun SettingsNotice(onDismiss: () -> Unit, tryAgain: suspend () -> Boolean, goOn: String? = null, startOver: suspend () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var sure by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    fun run(action: suspend () -> Boolean) {
        busy = true
        failed = false
        scope.launch {
            try {
                failed = !action()
            } catch (_: IOException) {
                failed = true
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy && goOn == null) onDismiss() },
        title = { Text(stringResource(if (sure) R.string.settings_unreadable_sure else R.string.settings_unreadable)) },
        text = {
            val body = stringResource(if (sure) R.string.settings_unreadable_sure_body else R.string.settings_unreadable_body)
            val still = stringResource(if (sure) R.string.settings_unreadable_failed else R.string.settings_unreadable_still)
            Text(if (failed) "$body\n\n$still" else body, Modifier.verticalScroll(rememberScrollState()))
        },
        confirmButton = {
            if (sure) {
                TextButton({ run { startOver(); true } }, enabled = !busy) { Text(stringResource(R.string.settings_unreadable_start_over)) }
            } else {
                TextButton({ run { tryAgain() } }, enabled = !busy) { Text(stringResource(R.string.settings_unreadable_try_again)) }
            }
        },
        dismissButton = {
            if (sure) {
                TextButton({ sure = false; failed = false }, enabled = !busy) { Text(stringResource(R.string.settings_unreadable_back)) }
            } else {
                if (goOn != null) TextButton(onDismiss, enabled = !busy) { Text(goOn) }
                TextButton({ sure = true; failed = false }, enabled = !busy) { Text(stringResource(R.string.settings_unreadable_start_over)) }
            }
        },
    )
}
