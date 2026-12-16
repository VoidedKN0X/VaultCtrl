package com.vknxworks.vaultctrl.autofill

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.Field
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.Presentations
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import com.vknxworks.vaultctrl.R
import com.vknxworks.vaultctrl.container
import com.vknxworks.vaultctrl.data.VaultManager
import com.vknxworks.vaultctrl.data.bw.Item
import com.vknxworks.vaultctrl.data.bw.UriMatch
import java.util.concurrent.atomic.AtomicInteger

/**
 * VaultCtrl as Android's autofill service (instead of VaultCtrl for Linux's quick search window, which Phosh needed
 * because it has no autofill). When an app or a website shows login fields:
 *
 * - while the vault is unlocked, the logins whose website matches (an app only by `androidapp://<package>`; a
 *   website only when a browser reports it, see [UriMatch.target]) are offered directly, at most five; items with master password re-prompt never are;
 * - always (and as the only choice while locked) "Open VaultCtrl" opens VaultCtrl's own unlock and search screen,
 *   which fills the login you pick.
 *
 * Nothing is filled without a tap, nothing is saved from other apps, and VaultCtrl never fills itself.
 */
class VaultAutofillService : AutofillService() {
    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        val structure = request.fillContexts.lastOrNull()?.structure ?: return callback.onSuccess(null)
        val parsed = try {
            AutofillParser(structure)
        } catch (e: Exception) {
            return callback.onSuccess(null)
        }
        if (parsed.isEmpty || parsed.packageName == packageName || parsed.packageName.isEmpty()) return callback.onSuccess(null)
        // The website counts only when a browser reports it (security review): any app can claim any domain.
        // And only a browser that is what its name says: its signing certificate is checked (BrowserTrust).
        val browser = BrowserTrust.verdict(this, parsed.packageName, applicationContext.container.store.confirmedBrowsers())
        val target = UriMatch.target(parsed.packageName, parsed.webDomain, parsed.webScheme, trusted = browser == UriMatch.Browser.TRUSTED)
        val unverified = browser == UriMatch.Browser.UNVERIFIED && !parsed.webDomain.isNullOrBlank()
        val vm = applicationContext.container.vault
        val response = FillResponse.Builder()
        var any = false
        if (vm.state.value == VaultManager.State.UNLOCKED) {
            val items = vm.vault.value?.items ?: emptyList()
            val defaultMatch = applicationContext.container.settings.settings.value.defaultMatch
            for (item in UriMatch.logins(items, target, defaultMatch).filter { !it.reprompt }.take(5)) {
                dataset(this, item, parsed.usernameIds, parsed.passwordIds, null)?.let { response.addDataset(it); any = true }
            }
        }
        // "Open VaultCtrl": unlock if needed, then search and pick.
        val intent = Intent(this, AutofillActivity::class.java)
            .putParcelableArrayListExtra(AutofillActivity.EXTRA_USERNAME_IDS, ArrayList(parsed.usernameIds))
            .putParcelableArrayListExtra(AutofillActivity.EXTRA_PASSWORD_IDS, ArrayList(parsed.passwordIds))
            .putExtra(AutofillActivity.EXTRA_PACKAGE, target.packageName)
            .putExtra(AutofillActivity.EXTRA_WEB_DOMAIN, target.webHost)
            .putExtra(AutofillActivity.EXTRA_WEB_SCHEME, target.webScheme)
        // A browser by name only: its website isn't believed, but the picker can ask you about the browser once.
        if (unverified) intent.putExtra(AutofillActivity.EXTRA_CLAIMED_DOMAIN, parsed.webDomain).putExtra(AutofillActivity.EXTRA_CLAIMED_SCHEME, parsed.webScheme)
        // Mutable: Android adds the screen's structure to it. Explicit, to VaultCtrl's own (not exported) activity.
        val sender = PendingIntent.getActivity(this, REQUEST.incrementAndGet(), intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_CANCEL_CURRENT).intentSender
        val locked = vm.state.value != VaultManager.State.UNLOCKED
        val open = presentation(this, getString(if (locked) R.string.autofill_unlock else R.string.autofill_open), target.webHost ?: target.packageName ?: "")
        val auth = Dataset.Builder(Presentations.Builder().setMenuPresentation(open).build())
        for (id in parsed.allIds) auth.setField(id, null)
        auth.setAuthentication(sender)
        response.addDataset(auth.build())
        if (!any && parsed.allIds.isEmpty()) return callback.onSuccess(null)
        callback.onSuccess(response.build())
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        // VaultCtrl doesn't save logins from other apps (it never asks to: no SaveInfo is given).
        callback.onSuccess()
    }

    companion object {
        private val REQUEST = AtomicInteger(1000)

        fun presentation(context: Context, title: String, subtitle: String): RemoteViews =
            RemoteViews(context.packageName, R.layout.autofill_item).apply {
                setTextViewText(R.id.autofill_title, title)
                setTextViewText(R.id.autofill_subtitle, subtitle)
            }

        /** A dataset filling [item]'s username and password into the fields found. */
        fun dataset(context: Context, item: Item, usernameIds: List<AutofillId>, passwordIds: List<AutofillId>, auth: android.content.IntentSender?): Dataset? {
            val l = item.login
            if (l.username.isEmpty() && (l.password.isEmpty() || !item.viewPassword)) return null
            val p = presentation(context, item.name.ifEmpty { context.getString(R.string.no_name) }, l.username)
            val b = Dataset.Builder(Presentations.Builder().setMenuPresentation(p).build())
            var fields = 0
            if (l.username.isNotEmpty()) for (id in usernameIds) { b.setField(id, Field.Builder().setValue(AutofillValue.forText(l.username)).build()); fields++ }
            if (l.password.isNotEmpty() && item.viewPassword) for (id in passwordIds) { b.setField(id, Field.Builder().setValue(AutofillValue.forText(l.password)).build()); fields++ }
            if (fields == 0) return null
            if (auth != null) b.setAuthentication(auth)
            return b.build()
        }
    }
}
