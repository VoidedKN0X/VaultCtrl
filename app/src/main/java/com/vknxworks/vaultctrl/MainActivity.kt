package com.vknxworks.vaultctrl

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vknxworks.vaultctrl.data.VaultManager
import com.vknxworks.vaultctrl.ui.lock.GuardWindow
import com.vknxworks.vaultctrl.ui.lock.LockScreen
import com.vknxworks.vaultctrl.ui.lock.UnreadableScreen
import com.vknxworks.vaultctrl.ui.login.LoginFlow
import com.vknxworks.vaultctrl.ui.nav.AppRoot
import com.vknxworks.vaultctrl.ui.nav.OpenRequests
import com.vknxworks.vaultctrl.ui.theme.VaultCtrlTheme
import com.vknxworks.vaultctrl.ui.theme.pulseBackground

private const val KEY_HANDLED_INTENTS = "handled_intents"

class MainActivity : ComponentActivity() {

    // Intents already taken, kept across process death: a task whose process Android ended in the background comes
    // back with the intent that reopened it (a notification, a shortcut, a shared or opened file) as its own, and
    // that one must be taken; one taken before the process ended must not be taken twice.
    private var handledIntents: List<String> = emptyList()

    private fun intentKey(i: Intent): String =
        listOf(i.action, i.dataString, i.type, i.extras?.keySet()?.sorted()?.joinToString(",") { k -> "$k=${i.extras?.get(k)}" })
            .joinToString("|")

    private fun isNewIntent(i: Intent?): Boolean = i?.action != null && i.action != Intent.ACTION_MAIN && intentKey(i) !in handledIntents

    private fun markHandled(i: Intent?) {
        if (i != null) handledIntents = (handledIntents - intentKey(i) + intentKey(i)).takeLast(10)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(KEY_HANDLED_INTENTS, ArrayList(handledIntents))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        markHandled(intent)
        take(intent)
    }

    /** Duo's answer from the browser, or a launcher shortcut. */
    private fun take(intent: Intent?) {
        intent ?: return
        val c = container
        val data = intent.data
        if (intent.action == Intent.ACTION_VIEW && data != null && data.scheme == "bitwarden") {
            // Only while a Duo login waits for it; any other bitwarden:// link is ignored.
            c.vault.duoCallback(data)
            intent.data = null
            return
        }
        when (intent.action) {
            ACTION_NEW_LOGIN -> OpenRequests.pending.value = "new:1"
            ACTION_GENERATOR -> OpenRequests.pending.value = "tab:generator"
            ACTION_SEARCH -> OpenRequests.pending.value = "search"
            ACTION_LOCK -> c.vault.lock()
            else -> return
        }
        // Once only, also after the activity is recreated.
        intent.action = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A password manager's own screens are never offered to another autofill service (no "save to …" prompt for
        // the master password, an item's password or a TOTP secret).
        window.decorView.importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        handledIntents = savedInstanceState?.getStringArrayList(KEY_HANDLED_INTENTS).orEmpty()
        if (savedInstanceState == null || isNewIntent(intent)) {
            markHandled(intent)
            take(intent)
        }
        enableEdgeToEdge()
        val c = container
        // Hidden from screenshots until the saved settings say otherwise, and no frame drawn before they're in.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val firstFrame = FirstFrameGate(this)
        setContent {
            val dark = isSystemInDarkTheme()
            DisposableEffect(dark) {
                val bars = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT) else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                onDispose { }
            }
            val loaded by c.settings.loaded.collectAsStateWithLifecycle()
            val settings by c.settings.settings.collectAsStateWithLifecycle()
            val state by c.vault.state.collectAsStateWithLifecycle()
            SideEffect { if (loaded && state != VaultManager.State.LOADING) firstFrame.ready = true }
            val unlocked = state == VaultManager.State.UNLOCKED
            // "Hide in screenshots": FLAG_SECURE. Always on while the login, lock or PIN screens show.
            val secure = !loaded || settings.hideScreenshots || !unlocked
            // "Hide in recent apps": a blank Recents card.
            val blankRecents = settings.hideRecents || !unlocked
            // No overlays over the lock and login screens, and their content hidden from accessibility misuse.
            GuardWindow(!unlocked, sensitive = state == VaultManager.State.LOCKED)
            LaunchedEffect(secure, blankRecents) {
                if (secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                setRecentsScreenshotEnabled(!blankRecents)
            }
            VaultCtrlTheme(dark) {
                when (state) {
                    VaultManager.State.LOADING -> Box(Modifier.fillMaxSize().pulseBackground())
                    VaultManager.State.LOGGED_OUT -> LoginFlow()
                    VaultManager.State.UNREADABLE -> UnreadableScreen()
                    VaultManager.State.LOCKED -> LockScreen()
                    VaultManager.State.UNLOCKED -> AppRoot()
                }
            }
        }
    }

    companion object {
        const val ACTION_NEW_LOGIN = "com.vknxworks.vaultctrl.NEW_LOGIN"
        const val ACTION_GENERATOR = "com.vknxworks.vaultctrl.GENERATOR"
        const val ACTION_SEARCH = "com.vknxworks.vaultctrl.SEARCH"
        const val ACTION_LOCK = "com.vknxworks.vaultctrl.LOCK"
    }
}

/**
 * Holds back the window's first frame until the saved settings and the vault's state are in, so the app doesn't
 * flash its defaults first. After [MAX_WAIT_MS] the frame is drawn regardless.
 */
internal class FirstFrameGate(activity: ComponentActivity) {
    @Volatile
    var ready = false

    init {
        val content: View = activity.findViewById(android.R.id.content)
        val started = SystemClock.uptimeMillis()
        content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!ready && SystemClock.uptimeMillis() - started < MAX_WAIT_MS) return false
                content.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
    }

    private companion object {
        const val MAX_WAIT_MS = 700L
    }
}
