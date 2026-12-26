package com.vknxworks.vaultctrl.data.settings

import com.vknxworks.vaultctrl.data.bw.GeneratorOptions
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * A VaultCtrl settings file in exactly VaultCtrl for Linux's format (`{"app": "VaultCtrl", "version": 1, "settings":
 * {…}}` with its snake_case names), so a file from either restores on the other. Never the vault, the account, keys or
 * the PIN; the remembered e-mail and server stay out too. Android's own switches (hiding in screenshots and Recents)
 * ride along under their own names, which VaultCtrl for Linux ignores. Every field is optional.
 */
@Serializable
data class BackupSettings(
    val theme: String? = null,
    @SerialName("system_accent") val systemAccent: Boolean? = null,
    @SerialName("reduce_transparency") val reduceTransparency: Boolean? = null,
    @SerialName("vault_timeout") val vaultTimeout: Long? = null,
    @SerialName("timeout_action") val timeoutAction: String? = null,
    @SerialName("lock_with_phone") val lockWithPhone: Boolean? = null,
    @SerialName("pin_needs_password_on_restart") val pinNeedsPasswordOnRestart: Boolean? = null,
    @SerialName("clipboard_clear") val clipboardClear: Int? = null,
    @SerialName("show_icons") val showIcons: Boolean? = null,
    @SerialName("show_totp_in_list") val showTotpInList: Boolean? = null,
    @SerialName("copy_totp_after_password") val copyTotpAfterPassword: Boolean? = null,
    @SerialName("default_match") val defaultMatch: Int? = null,
    @SerialName("sync_on_unlock") val syncOnUnlock: Boolean? = null,
    val generator: GeneratorOptions? = null,
    @SerialName("last_region") val lastRegion: String? = null,
    @SerialName("last_server") val lastServer: String? = null,
    @SerialName("last_email") val lastEmail: String? = null,
    @SerialName("hide_screenshots") val hideScreenshots: Boolean? = null,
    @SerialName("hide_recents") val hideRecents: Boolean? = null,
)

@Serializable
data class SettingsBackup(
    val app: String = APP,
    val version: Int = VERSION,
    val settings: BackupSettings = BackupSettings(),
) {
    companion object {
        const val APP = "VaultCtrl"
        const val VERSION = 1
    }
}

class BackupFormatException(val newer: Boolean) : Exception()

object SettingsBackups {
    const val MAX_BYTES = 256 * 1024

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
        explicitNulls = true
    }

    /** The settings as a backup (without the remembered e-mail and server, as on Linux). */
    fun from(s: AppSettings, systemAccent: Boolean, reduceTransparency: Boolean) = SettingsBackup(
        settings = BackupSettings(
            theme = s.theme,
            systemAccent = systemAccent,
            reduceTransparency = reduceTransparency,
            vaultTimeout = s.vaultTimeout,
            timeoutAction = s.timeoutAction,
            lockWithPhone = s.lockWithPhone,
            pinNeedsPasswordOnRestart = s.pinNeedsPasswordOnRestart,
            clipboardClear = s.clipboardClear,
            showIcons = s.showIcons,
            showTotpInList = s.showTotpInList,
            copyTotpAfterPassword = s.copyTotpAfterPassword,
            defaultMatch = s.defaultMatch,
            syncOnUnlock = s.syncOnUnlock,
            generator = s.generator,
            lastRegion = s.lastRegion,
            lastServer = "",
            lastEmail = "",
            hideScreenshots = s.hideScreenshots,
            hideRecents = s.hideRecents,
        ),
    )

    fun export(b: SettingsBackup): String = json.encodeToString(SettingsBackup.serializer(), b)

    fun parse(text: String): SettingsBackup {
        // The app name has to be in the file itself, not just the default of a missing field.
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: throw BackupFormatException(newer = false)
        if (runCatching { root["app"]?.jsonPrimitive?.contentOrNull }.getOrNull() != SettingsBackup.APP) throw BackupFormatException(newer = false)
        val version = runCatching { root["version"]?.jsonPrimitive?.intOrNull }.getOrNull() ?: 1
        if (version > SettingsBackup.VERSION) throw BackupFormatException(newer = true)
        return runCatching { json.decodeFromString(SettingsBackup.serializer(), text) }.getOrNull() ?: throw BackupFormatException(newer = false)
    }

    /** How long each timeout keeps the vault open, for "only stricter": shorter is stricter, "Never" the loosest. */
    internal fun looseness(t: Long): Long = when (t) {
        -1L -> Long.MAX_VALUE - 1
        -2L -> Long.MAX_VALUE
        else -> t
    }

    private fun clipLooseness(c: Int): Int = if (c == 0) Int.MAX_VALUE else c

    /**
     * [b] applied to [cur]. Vault, generator and look settings are replaced; security and privacy only get stricter:
     * the file can make the vault timeout and clipboard clearing sooner, switch to logging out, turn locking with the
     * phone, the master password after a restart and the hide switches on, and turn website icons off, never the
     * other way round. The remembered server and e-mail stay as they are.
     */
    fun apply(b: SettingsBackup, cur: AppSettings): AppSettings {
        val s = b.settings
        val timeout = s.vaultTimeout?.takeIf { it in VAULT_TIMEOUTS && looseness(it) < looseness(cur.vaultTimeout) } ?: cur.vaultTimeout
        val clip = s.clipboardClear?.takeIf { it in CLIPBOARD_CLEARS && clipLooseness(it) < clipLooseness(cur.clipboardClear) } ?: cur.clipboardClear
        return cur.copy(
            theme = s.theme?.takeIf { it in listOf("system", "light", "dark", "black") } ?: cur.theme,
            vaultTimeout = timeout,
            timeoutAction = if (s.timeoutAction == "logout") "logout" else cur.timeoutAction,
            lockWithPhone = cur.lockWithPhone || s.lockWithPhone == true,
            pinNeedsPasswordOnRestart = cur.pinNeedsPasswordOnRestart || s.pinNeedsPasswordOnRestart == true,
            clipboardClear = clip,
            showIcons = cur.showIcons && s.showIcons != false,
            showTotpInList = s.showTotpInList ?: cur.showTotpInList,
            copyTotpAfterPassword = s.copyTotpAfterPassword ?: cur.copyTotpAfterPassword,
            defaultMatch = if (s.defaultMatch in 0..5 || (s.defaultMatch == null && b.settings.generator != null)) s.defaultMatch else cur.defaultMatch,
            syncOnUnlock = s.syncOnUnlock ?: cur.syncOnUnlock,
            generator = s.generator ?: cur.generator,
            hideScreenshots = cur.hideScreenshots || s.hideScreenshots == true,
            hideRecents = cur.hideRecents || s.hideRecents == true,
        )
    }
}
