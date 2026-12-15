package com.vknxworks.vaultctrl.data

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import com.vknxworks.vaultctrl.data.bw.B64
import com.vknxworks.vaultctrl.data.bw.Rand

/**
 * Copying secrets (VaultCtrl for Linux's clip.rs, the Android way): a copied secret is marked sensitive
 * ([ClipDescription.EXTRA_IS_SENSITIVE]), so the keyboard's clipboard suggestions and the system's copy preview don't
 * show it; it's cleared again after the time set in Settings, and when the vault locks, as long as the clipboard
 * still holds what VaultCtrl put there (when Android lets VaultCtrl see that; in the background it clears anyway).
 */
class Clipboard(context: Context) {
    private val app = context.applicationContext
    private val cm = app.getSystemService(ClipboardManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var ourLabel: String? = null
    private val clear = Runnable { clearIfOurs() }

    /** Copies [text]; [secret] ones are marked sensitive and cleared after [clearAfterSeconds] (0: never). */
    fun copy(text: String, secret: Boolean, clearAfterSeconds: Int) {
        handler.removeCallbacks(clear)
        val label = if (secret) "VaultCtrl " + B64.url(Rand.bytes(6)) else "VaultCtrl"
        val clip = ClipData.newPlainText(label, text)
        if (secret) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        runCatching { cm?.setPrimaryClip(clip) }
        if (secret) {
            ourLabel = label
            if (clearAfterSeconds > 0) handler.postDelayed(clear, clearAfterSeconds * 1000L)
        } else {
            ourLabel = null
        }
    }

    /** Clears the clipboard if it still holds the secret VaultCtrl copied. */
    fun clearIfOurs() {
        handler.removeCallbacks(clear)
        val ours = ourLabel ?: return
        ourLabel = null
        val current = runCatching { cm?.primaryClipDescription }.getOrNull()
        // Readable (VaultCtrl is on screen): only our own clip. Not readable (in the background): clear, as the
        // official apps do, rather than leave the secret there.
        if (current == null || current.label?.toString() == ours) runCatching { cm?.clearPrimaryClip() }
    }
}
