package com.vknxworks.vaultctrl

import android.content.Context
import com.vknxworks.vaultctrl.data.Clipboard
import com.vknxworks.vaultctrl.data.VaultManager
import com.vknxworks.vaultctrl.data.VaultStore
import com.vknxworks.vaultctrl.data.crypto.DataKeyStore
import com.vknxworks.vaultctrl.data.crypto.KeystoreWrapper
import com.vknxworks.vaultctrl.data.settings.SettingsRepository
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual dependency container; one per process (shared by the screens and the autofill service). */
class AppContainer(val context: Context) {
    /**
     * Background work that outlives a screen (saving settings, syncing). A failure there (for example a full disk)
     * must never close the app, so it's dropped here instead of crashing.
     */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> })

    val settings = SettingsRepository(context, appScope)

    /** The key VaultCtrl's files are sealed with at rest, wrapped by a Keystore key. Asked for off the main thread. */
    private val dataKeys = DataKeyStore(context.filesDir, KeystoreWrapper("vaultctrl_data_at_rest"))

    val store = VaultStore(context.filesDir, dataKeys)

    val clipboard = Clipboard(context)

    /** The account and its lock. */
    val vault = VaultManager(context, appScope, settings, store, clipboard)

    /** Copies [text]; secrets are marked sensitive and cleared after the chosen time. */
    fun copy(text: String, secret: Boolean) = clipboard.copy(text, secret, settings.settings.value.clipboardClear)
}

val Context.container: AppContainer
    get() = (applicationContext as VaultCtrlApp).container
