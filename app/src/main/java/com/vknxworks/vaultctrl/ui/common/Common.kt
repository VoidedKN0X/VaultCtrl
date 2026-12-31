package com.vknxworks.vaultctrl.ui.common

import android.content.Context
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vknxworks.vaultctrl.R
import com.vknxworks.vaultctrl.container
import com.vknxworks.vaultctrl.data.bw.ApiException
import com.vknxworks.vaultctrl.data.bw.CryptoException
import com.vknxworks.vaultctrl.data.bw.Dates
import com.vknxworks.vaultctrl.data.bw.OfflineException
import com.vknxworks.vaultctrl.data.bw.UncertainException
import com.vknxworks.vaultctrl.data.bw.Totp
import com.vknxworks.vaultctrl.data.bw.WrongSecretException
import com.vknxworks.vaultctrl.ui.components.topDivider
import com.vknxworks.vaultctrl.ui.theme.CtrlColors
import kotlinx.coroutines.delay

fun toast(context: Context, text: String) = Toast.makeText(context.applicationContext, text, Toast.LENGTH_SHORT).show()
fun toast(context: Context, id: Int) = Toast.makeText(context.applicationContext, id, Toast.LENGTH_SHORT).show()

/** The protocol's English messages in the phone's language (the same messages VaultCtrl for Linux translates). */
private val ERRORS = mapOf(
    "the encryption key of this account was changed on another device" to R.string.key_changed,
    "couldn't reach the server" to R.string.err_unreachable,
    "Username or password is incorrect. Try again" to R.string.err_wrong_login,
    "not a valid server address" to R.string.err_bad_address,
    "server address missing" to R.string.err_address_missing,
    "use https:// (plain http only for this device itself, 127.0.0.1)" to R.string.err_https_only,
    "signed out: log in again" to R.string.err_signed_out,
    "the server wants you to log in again" to R.string.err_log_in_again,
    "this account must sign in with SSO, which VaultCtrl doesn't support" to R.string.err_sso,
    "the server sent no account key (is this an SSO or key-connector account?)" to R.string.err_no_key_sso,
    "the server sent no account key" to R.string.err_no_key,
    "the server asked for more than the API key" to R.string.err_api_more,
    "no e-mail address in the profile" to R.string.err_no_email,
    "pick at least one collection" to R.string.err_pick_collection,
    "the file didn't arrive, so nothing was kept" to R.string.err_file_not_kept,
    "pick a file" to R.string.err_pick_file,
    "the server's answer isn't a vault" to R.string.err_not_a_vault,
    "the server's answer is another account's vault" to R.string.err_other_vault,
    "the server says this vault is empty, and there is a saved copy already" to R.string.err_copy_already,
    "the server says this vault is empty, and a copy couldn't be saved" to R.string.err_copy_not_saved,
    "the server says this vault is empty, and the copy on this phone can't be read now" to R.string.err_empty_copy_shut,
    "item not found" to R.string.err_item_not_found,
    "Please update your app to continue using Bitwarden" to R.string.err_update_app,
)

/** "Couldn't save: …" ([failed]), or only what is known when a change had an unknown end. */
fun changeError(context: Context, failed: Int, e: Throwable): String =
    if (e is UncertainException) errorText(context, e) else context.getString(failed, errorText(context, e))

/** A readable error for the screen. */
fun errorText(context: Context, e: Throwable): String = when (e) {
    is OfflineException -> context.getString(R.string.err_unreachable)
    is UncertainException -> context.getString(
        when (e.why) {
            UncertainException.Why.PAGE -> R.string.err_web_page
            UncertainException.Why.NO_ANSWER -> R.string.err_no_answer
            UncertainException.Why.OTHER -> R.string.err_odd_answer
        },
    ) + " " +
        context.getString(if (e.synced) R.string.err_synced_look else R.string.err_sync_first)
    is com.vknxworks.vaultctrl.data.StorageBusyException -> context.getString(R.string.unreadable_busy_title)
    is com.vknxworks.vaultctrl.data.bw.KdfLoweredException -> context.getString(R.string.kdf_lowered_short)
    is WrongSecretException -> context.getString(if (e.message == "wrong PIN") R.string.wrong_pin_plain else if (e.message?.startsWith("this key") == true) R.string.err_stale_key else R.string.wrong_master_password)
    is CryptoException -> context.getString(
        when (e.kind) {
            CryptoException.Kind.UNSUPPORTED -> R.string.err_v2
            CryptoException.Kind.BAD_KDF -> R.string.err_bad_kdf
            CryptoException.Kind.MAC -> R.string.err_mac
            else -> R.string.err_decrypt
        },
    )
    else -> {
        val m = e.message ?: ""
        ERRORS[m]?.let(context::getString)
            ?: ERRORS.entries.firstOrNull { m.startsWith("your session ended") }?.let { context.getString(R.string.err_session_ended) }
            ?: (if (e is ApiException) m else m.ifEmpty { e.javaClass.simpleName })
    }
}

/** "3 minutes ago", "yesterday"… in the phone's language. */
@Composable
fun whenText(unixSeconds: Long): String {
    val now = System.currentTimeMillis()
    // Under a minute: "just now", not Android's "0 minutes ago".
    if (now - unixSeconds * 1000 in 0 until DateUtils.MINUTE_IN_MILLIS) return stringResource(R.string.just_now)
    return DateUtils.getRelativeTimeSpanString(unixSeconds * 1000, now, DateUtils.MINUTE_IN_MILLIS).toString()
}

/** A server date ("2026-12-14T10:00:00.000Z") as a short local date and time. */
fun dateText(context: Context, iso: String?): String {
    val t = Dates.parse(iso) ?: return iso ?: ""
    return DateUtils.formatDateTime(context, t * 1000, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_ABBREV_MONTH)
}

/** Picks the singular or the plural string (the series keeps them as two strings, like VaultCtrl for Linux). */
@Composable
fun plural(n: Number, one: Int, other: Int): String = stringResource(if (n.toLong() == 1L) one else other, n)

fun plural(context: Context, n: Number, one: Int, other: Int): String = context.getString(if (n.toLong() == 1L) one else other, n)

/** A labelled value in an item: copy button, and for secrets an eye to show it. */
@Composable
fun ValueRow(
    label: String,
    value: String,
    secret: Boolean = false,
    mono: Boolean = false,
    copied: String? = null,
    canReveal: Boolean = true,
    onCopy: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    maxLines: Int = 4,
) {
    val context = LocalContext.current
    var shown by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .topDivider(CtrlColors.Outline)
            .heightIn(min = 58.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = CtrlColors.Muted)
            Text(
                if (secret && !shown) "•".repeat(minOf(value.length.coerceAtLeast(8), 16)) else value,
                style = if (mono || (secret && shown)) MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace) else MaterialTheme.typography.bodyLarge,
                color = CtrlColors.Text,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
        trailing?.invoke()
        if (secret && canReveal) {
            IconButton(onClick = { shown = !shown }) {
                Icon(if (shown) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, stringResource(R.string.show), tint = CtrlColors.Muted)
            }
        }
        if (onCopy != null || copied != null) {
            IconButton(onClick = {
                if (onCopy != null) onCopy() else context.container.copy(value, secret)
                if (copied != null) toast(context, copied)
            }) { Icon(Icons.Outlined.ContentCopy, stringResource(R.string.copy), tint = CtrlColors.Muted) }
        }
    }
}

data class TotpNow(val code: String, val left: Long, val period: Long)

/** The current code of an authenticator key, updated every second, with its countdown. */
@Composable
fun rememberTotp(key: String): TotpNow? {
    val totp = remember(key) { Totp.parse(key) } ?: return null
    var tick by remember { mutableLongStateOf(Dates.now()) }
    val onScreen = rememberOnScreen()
    LaunchedEffect(totp) {
        while (true) {
            onScreen()
            tick = Dates.now()
            delay(1000 - System.currentTimeMillis() % 1000)
        }
    }
    val (code, left) = totp.codeAt(tick)
    return TotpNow(code, left, totp.period)
}

/** The countdown ring next to a verification code. */
@Composable
fun TotpRing(secondsLeft: Long, period: Long = 30, modifier: Modifier = Modifier) {
    val track = CtrlColors.Outline
    val fill = if (secondsLeft <= 5) CtrlColors.Error else CtrlColors.AccentText
    Box(modifier.size(28.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(24.dp)) {
            val stroke = 3.dp.toPx()
            val d = size.minDimension - stroke
            drawArc(track, 0f, 360f, false, Offset(stroke / 2, stroke / 2), Size(d, d), style = Stroke(stroke))
            drawArc(fill, -90f, 360f * secondsLeft / period.coerceAtLeast(1), false, Offset(stroke / 2, stroke / 2), Size(d, d), style = Stroke(stroke))
        }
        // Sized to the ring, not to the font scale, so large text doesn't spill the seconds over it.
        val ringText = with(androidx.compose.ui.platform.LocalDensity.current) { 10.dp.toSp() }
        Text(secondsLeft.toString(), style = MaterialTheme.typography.labelSmall.copy(fontSize = ringText, lineHeight = ringText), color = CtrlColors.Muted)
    }
}

@Composable
fun HSpace(w: Int) = Spacer(Modifier.width(w.dp))
