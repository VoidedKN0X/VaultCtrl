package com.vknxworks.vaultctrl.ui.vault

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vknxworks.vaultctrl.R
import com.vknxworks.vaultctrl.container
import com.vknxworks.vaultctrl.data.bw.Item
import com.vknxworks.vaultctrl.data.bw.ItemType
import com.vknxworks.vaultctrl.data.bw.Totp
import com.vknxworks.vaultctrl.ui.common.toast
import com.vknxworks.vaultctrl.ui.components.CtrlBottomSheet
import com.vknxworks.vaultctrl.ui.components.GroupRow
import com.vknxworks.vaultctrl.ui.components.topDivider
import com.vknxworks.vaultctrl.ui.components.textLines
import com.vknxworks.vaultctrl.ui.lock.RepromptDialog
import com.vknxworks.vaultctrl.ui.theme.CtrlColors
import com.vknxworks.vaultctrl.ui.theme.PulseColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

fun typeIcon(kind: Int): ImageVector = when (kind) {
    ItemType.LOGIN -> Icons.Outlined.Language
    ItemType.NOTE -> Icons.AutoMirrored.Outlined.StickyNote2
    ItemType.CARD -> Icons.Outlined.CreditCard
    ItemType.IDENTITY -> Icons.Outlined.Badge
    ItemType.SSH_KEY -> Icons.Outlined.Terminal
    ItemType.BANK_ACCOUNT -> Icons.Outlined.AccountBalance
    ItemType.DRIVERS_LICENSE -> Icons.Outlined.DirectionsCar
    ItemType.PASSPORT -> Icons.AutoMirrored.Outlined.MenuBook
    else -> Icons.AutoMirrored.Outlined.StickyNote2
}

fun typeName(context: Context, kind: Int): String = context.getString(
    when (kind) {
        ItemType.LOGIN -> R.string.type_login
        ItemType.NOTE -> R.string.type_note
        ItemType.CARD -> R.string.type_card
        ItemType.IDENTITY -> R.string.type_identity
        ItemType.SSH_KEY -> R.string.type_ssh
        ItemType.BANK_ACCOUNT -> R.string.type_bank
        ItemType.DRIVERS_LICENSE -> R.string.type_licence
        ItemType.PASSPORT -> R.string.type_passport
        else -> R.string.type_other
    },
)

fun typePlural(context: Context, kind: Int): String = context.getString(
    when (kind) {
        ItemType.LOGIN -> R.string.types_login
        ItemType.NOTE -> R.string.types_note
        ItemType.CARD -> R.string.types_card
        ItemType.IDENTITY -> R.string.types_identity
        ItemType.SSH_KEY -> R.string.types_ssh
        ItemType.BANK_ACCOUNT -> R.string.types_bank
        ItemType.DRIVERS_LICENSE -> R.string.types_licence
        ItemType.PASSPORT -> R.string.types_passport
        else -> R.string.other_items
    },
)

/** The item's display name ("(no name)" or "(unreadable name)" when there is none). */
fun displayName(context: Context, it: Item): String = it.name.ifEmpty { context.getString(if (it.broken) R.string.unreadable_name else R.string.no_name) }

/** Website icons from the server's icon service, only when "Show website icons" is on; kept until the app closes. */
object Icons2 {
    private val cache = ConcurrentHashMap<String, ImageBitmap>()
    private val missing = ConcurrentHashMap.newKeySet<String>()

    suspend fun load(context: Context, host: String): ImageBitmap? {
        cache[host]?.let { return it }
        if (host in missing) return null
        val api = context.container.vault.session?.api ?: return null
        val b = withContext(Dispatchers.IO) { api.icon(host) }?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() }
        if (b == null) missing += host else cache[host] = b
        return b
    }
}

@Composable
fun ItemIcon(item: Item, showIcons: Boolean) {
    val context = LocalContext.current
    val host = remember(item) { if (showIcons) item.host() else null }
    val bmp by produceState<ImageBitmap?>(null, host) { value = host?.let { Icons2.load(context, it) } }
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(PulseColors.Tile), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b, null, Modifier.size(24.dp))
        else Icon(if (item.broken) Icons.Outlined.WarningAmber else typeIcon(item.kind), null, Modifier.size(20.dp), tint = if (item.broken) CtrlColors.Error else CtrlColors.Text)
    }
}

/** One item in a list: icon, name (favourite star), second line; tap opens it, the menu copies from it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ItemRow(item: Item, onOpen: () -> Unit) {
    val context = LocalContext.current
    val settings by context.container.settings.settings.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().topDivider(CtrlColors.Outline).heightIn(min = 62.dp)
            .combinedClickable(onClick = onOpen, onLongClick = { menu = true })
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ItemIcon(item, settings.showIcons)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(displayName(context, item), style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), color = CtrlColors.Text, maxLines = textLines(1), overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (item.favorite) {
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Outlined.Star, stringResource(R.string.favourite), Modifier.size(14.dp), tint = CtrlColors.AccentText)
                }
            }
            val sub = item.subtitle()
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = CtrlColors.Muted, maxLines = textLines(1), overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, stringResource(R.string.more), tint = CtrlColors.Muted) }
    }
    if (menu) CopySheet(item, onOpen = { menu = false; onOpen() }) { menu = false }
}

/** What can be copied from an item, as a sheet (the series has no dropdown menus). Protected items ask first. */
@Composable
fun CopySheet(item: Item, onOpen: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val c = context.container
    var reprompt by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun copy(text: String, secret: Boolean, done: Int) {
        val act = {
            c.copy(text, secret)
            toast(context, done)
            onDismiss()
        }
        if (secret && item.reprompt) reprompt = act else act()
    }
    CtrlBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(displayName(context, item), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            val pw = item.viewPassword
            when (item.kind) {
                ItemType.LOGIN -> {
                    if (item.login.username.isNotEmpty()) GroupRow(stringResource(R.string.copy_username), onClick = { copy(item.login.username, false, R.string.username_copied) })
                    if (item.login.password.isNotEmpty() && pw) GroupRow(stringResource(R.string.copy_password), onClick = {
                        copy(item.login.password, true, R.string.password_copied)
                        if (c.settings.settings.value.copyTotpAfterPassword && item.login.totp.isNotEmpty() && !item.reprompt) {
                            Totp.parse(item.login.totp)?.let { t -> android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ c.copy(t.code().first, true) }, 3000) }
                        }
                    })
                    if (item.login.totp.isNotEmpty()) Totp.parse(item.login.totp)?.let { t ->
                        GroupRow(stringResource(R.string.copy_totp), onClick = { copy(t.code().first, true, R.string.totp_copied) })
                    }
                }
                ItemType.CARD -> {
                    if (item.card.number.isNotEmpty()) GroupRow(stringResource(R.string.copy_number), onClick = { copy(item.card.number, true, R.string.number_copied) })
                    if (item.card.code.isNotEmpty()) GroupRow(stringResource(R.string.copy_security_code), onClick = { copy(item.card.code, true, R.string.security_code_copied) })
                }
                ItemType.IDENTITY -> {
                    if (item.identity.fullName().isNotEmpty()) GroupRow(stringResource(R.string.copy_name), onClick = { copy(item.identity.fullName(), false, R.string.name_copied) })
                    if (item.identity["email"].isNotEmpty()) GroupRow(stringResource(R.string.copy_email), onClick = { copy(item.identity["email"], false, R.string.email_copied) })
                    if (item.identity["phone"].isNotEmpty()) GroupRow(stringResource(R.string.copy_phone), onClick = { copy(item.identity["phone"], false, R.string.phone_copied) })
                }
                ItemType.NOTE -> if (item.notes.isNotEmpty()) GroupRow(stringResource(R.string.copy_note), onClick = { copy(item.notes, true, R.string.note_copied) })
                ItemType.SSH_KEY -> {
                    if (item.ssh.publicKey.isNotEmpty()) GroupRow(stringResource(R.string.copy_public_key), onClick = { copy(item.ssh.publicKey, false, R.string.public_key_copied) })
                    if (item.ssh.privateKey.isNotEmpty()) GroupRow(stringResource(R.string.copy_private_key), onClick = { copy(item.ssh.privateKey, true, R.string.private_key_copied) })
                }
            }
            GroupRow(stringResource(R.string.open), onClick = onOpen)
        }
    }
    reprompt?.let { act -> RepromptDialog(onDismiss = { reprompt = null }) { reprompt = null; act() } }
}
