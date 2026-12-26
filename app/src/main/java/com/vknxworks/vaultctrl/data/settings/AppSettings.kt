package com.vknxworks.vaultctrl.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vknxworks.vaultctrl.data.bw.BwJson
import com.vknxworks.vaultctrl.data.bw.GeneratorOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

private val Context.appDataStore: DataStore<Preferences> by preferencesDataStore(name = "vaultctrl")

/** The vault timeout choices, in seconds as VaultCtrl for Linux keeps them: 0 as soon as you leave, -1 only when VaultCtrl restarts, -2 never. */
val VAULT_TIMEOUTS = listOf(0L, 60L, 300L, 900L, 1800L, 3600L, 4 * 3600L, -1L, -2L)

/** Seconds before copied secrets are cleared from the clipboard (0: never). */
val CLIPBOARD_CLEARS = listOf(0, 10, 20, 30, 60, 120, 300)

/**
 * VaultCtrl's settings: the same fields (and, in backups, the same JSON names) as VaultCtrl for Linux, plus the
 * Android series' privacy switches. No secrets here: those are sealed in [com.vknxworks.vaultctrl.data.VaultStore].
 */
data class AppSettings(
    /** "system", "light", "dark" or "black" (VaultCtrl for Linux); on Android the app follows the phone, but the value is kept for backups. */
    val theme: String = "system",
    /** Seconds away before the vault locks: 0 as soon as you leave, -1 only when VaultCtrl restarts, -2 never. */
    val vaultTimeout: Long = 15 * 60,
    /** "lock" or "logout" when the timeout runs out. */
    val timeoutAction: String = "lock",
    /** Lock when the phone's screen turns off. */
    val lockWithPhone: Boolean = true,
    /** With a PIN: ask for the master password after VaultCtrl restarts (the PIN key only in memory). */
    val pinNeedsPasswordOnRestart: Boolean = true,
    /** Seconds before copied secrets are cleared from the clipboard (0: never). */
    val clipboardClear: Int = 30,
    val showIcons: Boolean = false,
    /** Show verification codes in the vault. */
    val showTotpInList: Boolean = true,
    /** After copying a password, put the verification code on the clipboard next. */
    val copyTotpAfterPassword: Boolean = false,
    /** Default URI match: null is "base domain". */
    val defaultMatch: Int? = null,
    val syncOnUnlock: Boolean = true,
    val generator: GeneratorOptions = GeneratorOptions(),
    // Remembered for the login screen.
    val lastRegion: String = "us",
    val lastServer: String = "",
    val lastEmail: String = "",
    /** "Hide in screenshots": FLAG_SECURE (on by default in a password manager). */
    val hideScreenshots: Boolean = true,
    /** "Hide in recent apps": a blank Recents card. */
    val hideRecents: Boolean = true,
)

class SettingsRepository(private val context: Context, scope: CoroutineScope) {
    private object K {
        val theme = stringPreferencesKey("theme")
        val vaultTimeout = longPreferencesKey("vault_timeout")
        val timeoutAction = stringPreferencesKey("timeout_action")
        val lockWithPhone = booleanPreferencesKey("lock_with_phone")
        val pinRestart = booleanPreferencesKey("pin_needs_password_on_restart")
        val clipboardClear = intPreferencesKey("clipboard_clear")
        val showIcons = booleanPreferencesKey("show_icons")
        val showTotp = booleanPreferencesKey("show_totp_in_list")
        val copyTotp = booleanPreferencesKey("copy_totp_after_password")
        val defaultMatch = intPreferencesKey("default_match")
        val syncOnUnlock = booleanPreferencesKey("sync_on_unlock")
        val generator = stringPreferencesKey("generator")
        val lastRegion = stringPreferencesKey("last_region")
        val lastServer = stringPreferencesKey("last_server")
        val lastEmail = stringPreferencesKey("last_email")
        val hideScreenshots = booleanPreferencesKey("hide_screenshots")
        val hideRecents = booleanPreferencesKey("hide_recents")
    }

    /** The settings file. While it can't be read, the standard settings count, and the vault locks as soon as you leave. */
    val safe = SafePrefs(context.appDataStore, File(context.filesDir, "datastore/vaultctrl.preferences_pb")) {
        it[K.vaultTimeout] = 0L
        it[K.clipboardClear] = 10
    }

    private val prefs: Flow<Preferences> = safe.dataOrCautious

    /** [settings] are not what you chose, because the file can't be read: nothing may be deleted on them. */
    @Volatile var unreadable = false
        private set

    /** Your own settings as they are saved, or null while they can't be read. For whoever writes them down elsewhere. */
    suspend fun known(): AppSettings? = prefs.first().takeIf { it !== safe.cautious }?.toSettings()

    private val current = MutableStateFlow(AppSettings())
    private val read = MutableStateFlow(false)

    val settings: StateFlow<AppSettings> = current

    /** True once the saved settings have been read from storage. */
    val loaded: StateFlow<Boolean> = read

    init {
        scope.launch {
            prefs.collect { p ->
                val cautious = p === safe.cautious
                // Set before the settings they are about, and taken back after.
                if (cautious) unreadable = true
                current.value = p.toSettings()
                if (!cautious) unreadable = false
                read.value = true
            }
        }
    }

    private fun Preferences.toSettings() = AppSettings(
        theme = this[K.theme] ?: "system",
        vaultTimeout = this[K.vaultTimeout]?.takeIf { it in VAULT_TIMEOUTS } ?: 900L,
        timeoutAction = this[K.timeoutAction]?.takeIf { it == "lock" || it == "logout" } ?: "lock",
        lockWithPhone = this[K.lockWithPhone] ?: true,
        pinNeedsPasswordOnRestart = this[K.pinRestart] ?: true,
        clipboardClear = this[K.clipboardClear]?.takeIf { it in CLIPBOARD_CLEARS } ?: 30,
        showIcons = this[K.showIcons] ?: false,
        showTotpInList = this[K.showTotp] ?: true,
        copyTotpAfterPassword = this[K.copyTotp] ?: false,
        defaultMatch = this[K.defaultMatch]?.takeIf { it in 0..5 },
        syncOnUnlock = this[K.syncOnUnlock] ?: true,
        generator = this[K.generator]?.let { runCatching { BwJson.decodeFromString(GeneratorOptions.serializer(), it) }.getOrNull() } ?: GeneratorOptions(),
        lastRegion = this[K.lastRegion] ?: "us",
        lastServer = this[K.lastServer] ?: "",
        lastEmail = this[K.lastEmail] ?: "",
        hideScreenshots = this[K.hideScreenshots] ?: true,
        hideRecents = this[K.hideRecents] ?: true,
    )

    private val _notSaved = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** A change that couldn't be saved although the settings can be read: the app says so ([com.vknxworks.vaultctrl.ui.components.NotSavedNotice]). */
    val notSaved: SharedFlow<Unit> = _notSaved

    /**
     * Saves a change. False, with nothing changed, when that isn't possible (settings that can't be read, a full storage);
     * that is said, unless [quiet]: for what the app keeps for itself.
     */
    suspend fun update(quiet: Boolean = false, transform: (AppSettings) -> AppSettings): Boolean {
        return try {
            safe.edit { p ->
                val s = transform(p.toSettings())
                p[K.theme] = s.theme
                p[K.vaultTimeout] = s.vaultTimeout
                p[K.timeoutAction] = s.timeoutAction
                p[K.lockWithPhone] = s.lockWithPhone
                p[K.pinRestart] = s.pinNeedsPasswordOnRestart
                p[K.clipboardClear] = s.clipboardClear
                p[K.showIcons] = s.showIcons
                p[K.showTotp] = s.showTotpInList
                p[K.copyTotp] = s.copyTotpAfterPassword
                if (s.defaultMatch == null) p.remove(K.defaultMatch) else p[K.defaultMatch] = s.defaultMatch
                p[K.syncOnUnlock] = s.syncOnUnlock
                p[K.generator] = BwJson.encodeToString(GeneratorOptions.serializer(), s.generator)
                p[K.lastRegion] = s.lastRegion
                p[K.lastServer] = s.lastServer
                p[K.lastEmail] = s.lastEmail
                p[K.hideScreenshots] = s.hideScreenshots
                p[K.hideRecents] = s.hideRecents
            }
            true
        } catch (e: IOException) {
            if (!quiet && !safe.unreadable.value) _notSaved.tryEmit(Unit)
            false
        }
    }
}
