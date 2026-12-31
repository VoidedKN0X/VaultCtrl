package com.vknxworks.vaultctrl.ui.generator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vknxworks.vaultctrl.ui.nav.GeneratorRoute
import com.vknxworks.vaultctrl.ui.nav.rememberTabScrollState
import kotlinx.coroutines.launch
import com.vknxworks.vaultctrl.R
import com.vknxworks.vaultctrl.container
import com.vknxworks.vaultctrl.data.bw.Generator
import com.vknxworks.vaultctrl.data.bw.GeneratorOptions
import com.vknxworks.vaultctrl.data.bw.oneSign
import com.vknxworks.vaultctrl.ui.common.toast
import com.vknxworks.vaultctrl.ui.components.CtrlBottomSheet
import com.vknxworks.vaultctrl.ui.components.CtrlButton
import com.vknxworks.vaultctrl.ui.components.CtrlCard
import com.vknxworks.vaultctrl.ui.components.CtrlSquareButton
import com.vknxworks.vaultctrl.ui.components.Group
import com.vknxworks.vaultctrl.ui.components.GroupRow
import com.vknxworks.vaultctrl.ui.components.GroupSwitch
import com.vknxworks.vaultctrl.ui.components.MessageView
import com.vknxworks.vaultctrl.ui.components.TabTitle
import com.vknxworks.vaultctrl.ui.components.bottomClearance
import com.vknxworks.vaultctrl.ui.login.PlainField
import com.vknxworks.vaultctrl.ui.login.Segmented
import com.vknxworks.vaultctrl.ui.theme.CtrlColors
import com.vknxworks.vaultctrl.ui.theme.Gutter

/**
 * The generator tab: passwords, passphrases and usernames with Bitwarden's options, kept in the settings; what it
 * makes stays in the history until the vault locks.
 */
@Composable
fun GeneratorScreen() {
    val context = LocalContext.current
    val c = context.container
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    var history by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.statusBarsPadding()) {
            TabTitle(stringResource(R.string.tab_generator), trailing = {
                CtrlSquareButton(Icons.Outlined.History, stringResource(R.string.generator_history), onClick = { history = true })
            })
        }
        Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberTabScrollState(GeneratorRoute))) {
            GeneratorBody(settings.generator, null) { o -> saveOptions(c, o) }
            Box(Modifier.bottomClearance())
        }
    }
    if (history) HistorySheet { history = false }
}

/** The generator's options are kept in the settings (and in settings backups). */
private fun saveOptions(c: com.vknxworks.vaultctrl.AppContainer, o: GeneratorOptions) {
    c.appScope.launch { c.settings.update { it.copy(generator = o) } }
}

@Composable
private fun HistorySheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val c = context.container
    val list by c.vault.generatorHistory.collectAsStateWithLifecycle()
    CtrlBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.generator_history), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (list.isNotEmpty()) TextButton(onClick = { c.vault.generatorHistory.value = emptyList() }) { Text(stringResource(R.string.clear_history)) }
            }
            if (list.isEmpty()) {
                MessageView(Icons.Outlined.History, stringResource(R.string.nothing_generated), stringResource(R.string.generator_history_note), Modifier.padding(0.dp))
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    list.forEach { v ->
                        GroupRow(v, trailing = {
                            IconButton(onClick = { c.copy(v, true); toast(context, R.string.copied) }) { Icon(Icons.Outlined.ContentCopy, stringResource(R.string.copy), tint = CtrlColors.Muted) }
                        })
                    }
                }
            }
        }
    }
}

/**
 * The generator's options and result. [only]: "password" (passwords and passphrases) or "username" when opened from
 * the item editor; null on the tab. [onUse]: a "Use this" button.
 */
@Composable
fun GeneratorBody(options: GeneratorOptions, only: String?, onUse: ((String) -> Unit)? = null, onOptions: (GeneratorOptions) -> Unit) {
    val context = LocalContext.current
    val c = context.container
    var o by remember { mutableStateOf(if (only == "username") options.copy(kind = "username") else if (only == "password" && options.kind == "username") options.copy(kind = "password") else options) }
    var value by remember { mutableStateOf("") }
    fun regen() {
        value = Generator.generate(o)
        c.vault.generated(value)
    }
    fun change(n: GeneratorOptions) {
        o = n
        onOptions(n)
        regen()
    }
    LaunchedEffect(Unit) { regen() }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val kinds = when (only) {
            "username" -> emptyList()
            "password" -> listOf("password" to stringResource(R.string.password), "passphrase" to stringResource(R.string.passphrase))
            else -> listOf("password" to stringResource(R.string.password), "passphrase" to stringResource(R.string.passphrase), "username" to stringResource(R.string.username))
        }
        if (kinds.isNotEmpty()) Segmented(kinds, o.kind, { k -> change(o.copy(kind = k)) }, Modifier.padding(horizontal = Gutter, vertical = 6.dp))
        CtrlCard(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 6.dp)) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                SelectionContainer(Modifier.weight(1f)) {
                    Text(value, style = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace), color = CtrlColors.Text)
                }
                IconButton(onClick = ::regen) { Icon(Icons.Outlined.Autorenew, stringResource(R.string.generate_again), tint = CtrlColors.Text) }
                IconButton(onClick = { c.copy(value, true); toast(context, R.string.copied) }) { Icon(Icons.Outlined.ContentCopy, stringResource(R.string.copy), tint = CtrlColors.Text) }
            }
        }
        if (onUse != null) CtrlButton(stringResource(R.string.use_this), onClick = { onUse(value) }, modifier = Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 6.dp))
        when (o.kind) {
            "passphrase" -> Group(stringResource(R.string.options)) {
                NumberSlider(stringResource(R.string.number_of_words), o.words, Generator.MIN_WORDS, Generator.MAX_WORDS) { n -> change(o.copy(words = n)) }
                Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { PlainField(o.separator, { s -> change(o.copy(separator = oneSign(s, o.separator))) }, stringResource(R.string.word_separator)) }
                GroupSwitch(stringResource(R.string.capitalise), checked = o.capitalize) { v -> change(o.copy(capitalize = v)) }
                GroupSwitch(stringResource(R.string.include_number), checked = o.includeNumber) { v -> change(o.copy(includeNumber = v)) }
            }
            "username" -> Group(stringResource(R.string.options)) {
                val types = listOf("word" to stringResource(R.string.random_word), "plus" to stringResource(R.string.plus_addressed), "catchall" to stringResource(R.string.catch_all))
                com.vknxworks.vaultctrl.ui.components.GroupChoice(stringResource(R.string.username_type), types, o.usernameKind) { k -> change(o.copy(usernameKind = k)) }
                when (o.usernameKind) {
                    "plus" -> Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { PlainField(o.email, { s -> change(o.copy(email = s)) }, stringResource(R.string.email_address), keyboard = KeyboardType.Email) }
                    "catchall" -> Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { PlainField(o.domain, { s -> change(o.copy(domain = s)) }, stringResource(R.string.domain_name), keyboard = KeyboardType.Uri) }
                    else -> {
                        GroupSwitch(stringResource(R.string.capitalise), checked = o.usernameCapitalize) { v -> change(o.copy(usernameCapitalize = v)) }
                        GroupSwitch(stringResource(R.string.include_number), checked = o.usernameNumber) { v -> change(o.copy(usernameNumber = v)) }
                    }
                }
            }
            else -> Group(stringResource(R.string.options)) {
                NumberSlider(stringResource(R.string.length), o.length, Generator.MIN_LENGTH, Generator.MAX_LENGTH) { n -> change(o.copy(length = n)) }
                GroupSwitch("A-Z", checked = o.upper) { v -> change(o.copy(upper = v)) }
                GroupSwitch("a-z", checked = o.lower) { v -> change(o.copy(lower = v)) }
                GroupSwitch("0-9", checked = o.numbers) { v -> change(o.copy(numbers = v)) }
                GroupSwitch("!@#$%^&*", checked = o.special) { v -> change(o.copy(special = v)) }
                NumberSlider(stringResource(R.string.minimum_numbers), o.minNumbers, 0, 9) { n -> change(o.copy(minNumbers = n)) }
                NumberSlider(stringResource(R.string.minimum_special), o.minSpecial, 0, 9) { n -> change(o.copy(minSpecial = n)) }
                GroupSwitch(stringResource(R.string.avoid_ambiguous), checked = o.avoidAmbiguous) { v -> change(o.copy(avoidAmbiguous = v)) }
            }
        }
    }
}

@Composable
private fun NumberSlider(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    var v by remember(value) { mutableStateOf(value.toFloat()) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = CtrlColors.Text, modifier = Modifier.weight(1f))
            Text(v.toInt().toString(), style = MaterialTheme.typography.titleMedium, color = CtrlColors.AccentText)
        }
        Slider(
            value = v,
            onValueChange = { v = it },
            onValueChangeFinished = { onChange(v.toInt()) },
            valueRange = min.toFloat()..max.toFloat(),
            steps = (max - min - 1).coerceAtLeast(0),
            colors = SliderDefaults.colors(thumbColor = CtrlColors.Accent, activeTrackColor = CtrlColors.Accent, inactiveTrackColor = CtrlColors.Outline, activeTickColor = androidx.compose.ui.graphics.Color.Transparent, inactiveTickColor = androidx.compose.ui.graphics.Color.Transparent),
        )
    }
}

/** The generator from the item editor: a password (or passphrase) or a username, then "Use this". */
@Composable
fun GeneratorSheet(kind: String, onDismiss: () -> Unit, onUse: (String) -> Unit) {
    val c = LocalContext.current.container
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    CtrlBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(stringResource(if (kind == "username") R.string.generate_username else R.string.generate_password), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            GeneratorBody(settings.generator, kind, onUse) { o -> saveOptions(c, o) }
        }
    }
}
