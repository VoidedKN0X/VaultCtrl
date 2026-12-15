package com.vknxworks.vaultctrl.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Settings backups in VaultCtrl for Linux's format, both ways, with security settings that only get stricter. */
class SettingsBackupTest {
    /** What VaultCtrl for Linux 1.0.1 writes (prefs::export). */
    private val linux = """
        {
          "app": "VaultCtrl",
          "version": 1,
          "settings": {
            "theme": "black",
            "system_accent": false,
            "reduce_transparency": true,
            "vault_timeout": 300,
            "timeout_action": "logout",
            "lock_with_phone": true,
            "pin_needs_password_on_restart": true,
            "clipboard_clear": 10,
            "show_icons": true,
            "show_totp_in_list": false,
            "copy_totp_after_password": true,
            "default_match": 1,
            "sync_on_unlock": false,
            "generator": {"kind": "passphrase", "length": 20, "upper": true, "lower": true, "numbers": true, "special": true,
              "min_numbers": 2, "min_special": 1, "avoid_ambiguous": true, "words": 5, "separator": "_", "capitalize": true,
              "include_number": true, "username_kind": "plus", "username_capitalize": false, "username_number": false,
              "email": "", "domain": ""},
            "last_region": "eu",
            "last_server": "",
            "last_email": ""
          }
        }
    """.trimIndent()

    @Test
    fun readsLinuxBackups() {
        val b = SettingsBackups.parse(linux)
        val cur = AppSettings(lastEmail = "me@example.test", lastServer = "https://vault.example.test")
        val s = SettingsBackups.apply(b, cur)
        assertEquals("black", s.theme)
        assertEquals(300L, s.vaultTimeout)
        assertEquals("logout", s.timeoutAction)
        assertEquals(10, s.clipboardClear)
        assertFalse("icons can only be turned off by a file", s.showIcons)
        assertFalse(s.showTotpInList)
        assertTrue(s.copyTotpAfterPassword)
        assertEquals(1, s.defaultMatch)
        assertFalse(s.syncOnUnlock)
        assertEquals("passphrase", s.generator.kind)
        assertEquals("_", s.generator.separator)
        assertEquals(2, s.generator.minNumbers)
        // The remembered account stays.
        assertEquals("me@example.test", s.lastEmail)
        assertEquals("https://vault.example.test", s.lastServer)
        assertEquals(false, b.settings.systemAccent)
        assertEquals(true, b.settings.reduceTransparency)
    }

    @Test
    fun onlyStricter() {
        val strict = AppSettings(vaultTimeout = 60, clipboardClear = 10, lockWithPhone = true, hideScreenshots = true, hideRecents = true, timeoutAction = "logout")
        val loose = SettingsBackups.parse(linux.replace("\"vault_timeout\": 300", "\"vault_timeout\": -2").replace("\"clipboard_clear\": 10", "\"clipboard_clear\": 0")
            .replace("\"lock_with_phone\": true", "\"lock_with_phone\": false").replace("\"timeout_action\": \"logout\"", "\"timeout_action\": \"lock\""))
        val s = SettingsBackups.apply(loose, strict)
        assertEquals(60L, s.vaultTimeout)
        assertEquals(10, s.clipboardClear)
        assertTrue(s.lockWithPhone)
        assertEquals("logout", s.timeoutAction)
        assertTrue(s.hideScreenshots && s.hideRecents)
        // "Never" is looser than "when VaultCtrl restarts", which is looser than any time.
        assertEquals(-1L, SettingsBackups.apply(SettingsBackups.parse(linux.replace("\"vault_timeout\": 300", "\"vault_timeout\": -1")), AppSettings(vaultTimeout = -2)).vaultTimeout)
        assertEquals(-1L, SettingsBackups.apply(SettingsBackups.parse(linux.replace("\"vault_timeout\": 300", "\"vault_timeout\": -2")), AppSettings(vaultTimeout = -1)).vaultTimeout)
    }

    @Test
    fun exportIsLinuxFormat() {
        val text = SettingsBackups.export(SettingsBackups.from(AppSettings(lastEmail = "me@example.test", lastServer = "https://x.test", defaultMatch = null), systemAccent = true, reduceTransparency = false))
        for (k in listOf("\"app\": \"VaultCtrl\"", "\"version\": 1", "\"vault_timeout\"", "\"pin_needs_password_on_restart\"", "\"min_numbers\"", "\"default_match\": null", "\"system_accent\": true")) assertTrue(k, text.contains(k))
        assertFalse("never the remembered e-mail", text.contains("me@example.test"))
        assertFalse(text.contains("https://x.test"))
        // And it reads back.
        val back = SettingsBackups.apply(SettingsBackups.parse(text), AppSettings(defaultMatch = 3))
        assertNull(back.defaultMatch)
    }

    @Test
    fun refusesOthers() {
        for (bad in listOf("{}", "[]", "nope", """{"app":"DocCtrl","version":1,"settings":{}}""", """{"format":"vaultctrl-settings"}""")) {
            try {
                SettingsBackups.parse(bad)
                fail(bad)
            } catch (e: BackupFormatException) {
                assertFalse(e.newer)
            }
        }
        try {
            SettingsBackups.parse("""{"app":"VaultCtrl","version":2,"settings":{}}""")
            fail()
        } catch (e: BackupFormatException) {
            assertTrue(e.newer)
        }
    }
}
