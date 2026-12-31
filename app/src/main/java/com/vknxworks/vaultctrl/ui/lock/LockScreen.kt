package com.vknxworks.vaultctrl.ui.lock

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vknxworks.vaultctrl.R
import com.vknxworks.vaultctrl.container
import com.vknxworks.vaultctrl.data.Trouble
import com.vknxworks.vaultctrl.data.VaultManager
import com.vknxworks.vaultctrl.data.crypto.UnlockKeys
import com.vknxworks.vaultctrl.ui.common.plural
import com.vknxworks.vaultctrl.ui.components.ConfirmDialog
import com.vknxworks.vaultctrl.ui.components.CtrlAlertDialog
import com.vknxworks.vaultctrl.ui.components.CtrlButton
import com.vknxworks.vaultctrl.ui.components.CtrlTextField
import com.vknxworks.vaultctrl.ui.components.MessageView
import com.vknxworks.vaultctrl.ui.components.SectionLabel
import com.vknxworks.vaultctrl.ui.theme.CtrlColors
import com.vknxworks.vaultctrl.ui.theme.CtrlShapes
import com.vknxworks.vaultctrl.ui.theme.CtrlType
import com.vknxworks.vaultctrl.ui.theme.pulseBackground
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.crypto.Cipher
import kotlin.math.roundToInt

/** The PIN's length, as in VaultCtrl for Linux. */
const val PIN_MIN = 4
const val PIN_MAX = 16

tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** The fingerprint prompt (class 3, "strong", only: camera face unlock can be fooled by a photo). */
object Biometric {
    private var signal: CancellationSignal? = null

    fun available(context: Context): Boolean = runCatching {
        context.getSystemService(BiometricManager::class.java)?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    }.getOrDefault(false)

    /** Shows the prompt for [cipher] (a Keystore key that only works after a strong match). [onError] gets null when cancelled. */
    fun prompt(activity: Activity, title: String, subtitle: String, negative: String, cipher: Cipher, onError: (String?) -> Unit, onSuccess: (Cipher) -> Unit) {
        signal?.let { runCatching { it.cancel() } }
        val s = CancellationSignal()
        signal = s
        try {
            BiometricPrompt.Builder(activity)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .setNegativeButton(negative, activity.mainExecutor) { _, _ -> if (signal === s) { signal = null; onError(null) } }
                .build()
                .authenticate(BiometricPrompt.CryptoObject(cipher), s, activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        if (signal !== s) return
                        signal = null
                        val c = result.cryptoObject?.cipher
                        if (c != null) onSuccess(c) else onError(activity.getString(R.string.fingerprint_failed))
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        if (signal !== s) return
                        signal = null
                        val cancelled = errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED || errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                        onError(if (cancelled) null else errString.toString())
                    }
                })
        } catch (e: Exception) {
            if (signal === s) signal = null
            onError(activity.getString(R.string.fingerprint_failed))
        }
    }
}

/** Waits until the app is really on screen (resumed and focused), so a fingerprint prompt isn't dropped. */
suspend fun awaitOnScreen(lifecycle: Lifecycle, windowInfo: WindowInfo) {
    lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
    snapshotFlow { windowInfo.isWindowFocused }.first { it }
}

/** Swallows every touch, so nothing underneath can be used. */
@Composable
private fun Modifier.blockTouches(): Modifier = clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }

@Composable
fun LockBadge() {
    Box(Modifier.size(72.dp).clip(RoundedCornerShape(24.dp)).background(CtrlColors.Accent), contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.Lock, null, Modifier.size(30.dp), tint = CtrlColors.OnAccent)
    }
}

/**
 * The lock screen, as in the Bitwarden apps: the master password, or the PIN when it's set (and its key available),
 * and the fingerprint, offered straight away when allowed. Log out from here too.
 */
@Composable
fun LockScreen(onBack: (() -> Unit)? = null) {
    val context = LocalContext.current
    val texts = LocalResources.current
    val c = context.container
    val vm = c.vault
    val activity = context.findActivity()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val shake = remember { Animatable(0f) }
    val lockCount by vm.lockCount.collectAsStateWithLifecycle()
    val account = remember(lockCount) { vm.account() }
    val u = remember(lockCount) { vm.store.unlockState() }
    var usePin by remember(lockCount) { mutableStateOf(vm.store.pinAvailable()) }
    var password by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val unlockDamaged = stringResource(R.string.unlock_damaged)
    val copyDamaged = stringResource(R.string.copy_damaged)
    val tooManyTries = stringResource(R.string.too_many_tries)
    val onlyPassword = stringResource(R.string.only_password)
    val keyChanged = stringResource(R.string.key_changed)
    var message by remember(lockCount) {
        mutableStateOf<Pair<String, Boolean>?>(
            when {
                vm.unlockDamaged() -> unlockDamaged to true
                vm.store.tooManyTries() -> tooManyTries to true
                vm.keyChanged -> keyChanged to false
                vm.store.passwordOnly() -> onlyPassword to false
                vm.copyDamaged -> copyDamaged to false
                !vm.store.pinAvailable() && u.pinSet && u.pinFailures >= 5 -> texts.getString(R.string.too_many_pins) to false
                !vm.store.pinAvailable() && u.pinSet -> texts.getString(R.string.pin_after_restart) to false
                u.bioWrapped.isNotEmpty() && !vm.fingerprintAllowed() && !vm.store.pinAvailable() -> texts.getString(R.string.fingerprint_needs_password) to false
                else -> null
            },
        )
    }
    var confirmLogout by remember { mutableStateOf(false) }
    val bioOk = remember(lockCount) { vm.fingerprintAllowed() && Biometric.available(context) }

    suspend fun wrongShake() {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        for (x in listOf(18f, -14f, 10f, -6f, 0f)) shake.animateTo(x, tween(45))
    }

    fun askFingerprint() {
        val a = activity ?: return
        if (a.isFinishing || a.isDestroyed || busy) return
        when (val r = vm.biometricUnlockCipher()) {
            is UnlockKeys.Unwrap.Ready -> Biometric.prompt(
                a, texts.getString(R.string.unlock_vaultctrl), account?.email ?: "", texts.getString(R.string.use_master_password), r.cipher,
                onError = { e -> if (e != null) message = e to true },
            ) { unlocked ->
                busy = true
                scope.launch {
                    if (!vm.unlockBiometric(unlocked)) message = texts.getString(if (vm.keyChanged) R.string.key_changed else R.string.fingerprint_failed) to true
                    busy = false
                }
            }
            UnlockKeys.Unwrap.Invalidated -> message = texts.getString(R.string.fingerprint_changed) to true
            UnlockKeys.Unwrap.Unavailable -> message = texts.getString(R.string.fingerprint_gone) to true
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val windowInfo = LocalWindowInfo.current
    LaunchedEffect(lockCount) {
        if (!bioOk) return@LaunchedEffect
        awaitOnScreen(lifecycle, windowInfo)
        askFingerprint()
    }

    fun submitPassword() {
        if (password.isEmpty() || busy) return
        val p = password
        busy = true
        message = texts.getString(R.string.unlocking) to false
        scope.launch {
            val err = vm.unlockPassword(p)
            password = ""
            busy = false
            if (err != null) {
                message = texts.getString(
                    when {
                        err == VaultManager.UnlockError.UNSUPPORTED -> R.string.err_v2
                        vm.keyChanged -> R.string.wrong_after_key_change
                        else -> R.string.wrong_master_password
                    },
                ) to true
                wrongShake()
            }
        }
    }

    fun submitPin() {
        if (pin.length < PIN_MIN) return
        val p = pin
        // A PIN sent while another is being checked is dropped (VaultManager checks one at a time).
        if (busy) return
        busy = true
        message = texts.getString(R.string.unlocking) to false
        scope.launch {
            val r = vm.unlockPin(p)
            pin = ""
            busy = false
            when (r) {
                VaultManager.PinResult.Ok -> {}
                is VaultManager.PinResult.Wrong -> {
                    message = (if (r.left == 0) texts.getString(R.string.too_many_pins) else plural(context, r.left, R.string.wrong_pin_one, R.string.wrong_pin_many)) to true
                    if (!vm.store.pinAvailable()) usePin = false
                    wrongShake()
                }
                is VaultManager.PinResult.Refused -> if (r.why != VaultManager.UnlockError.BUSY) {
                    message = texts.getString(
                        when (r.why) {
                            VaultManager.UnlockError.PIN_LIMIT -> R.string.too_many_pins
                            VaultManager.UnlockError.PASSWORD_LIMIT -> if (vm.store.tooManyTries()) R.string.too_many_tries else R.string.only_password
                            VaultManager.UnlockError.KEY_CHANGED -> R.string.key_changed
                            VaultManager.UnlockError.PIN_NOT_COUNTED -> R.string.pin_not_counted
                            else -> R.string.use_your_master_password
                        },
                    ) to true
                    usePin = false
                }
            }
        }
    }

    BackHandler { if (onBack != null) onBack() else activity?.moveTaskToBack(true) }
    val meta = account?.let { "${it.email} · ${it.host()}" } ?: ""
    val bottom: @Composable () -> Unit = {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (usePin) TextButton(onClick = { usePin = false; message = null }) { Text(stringResource(R.string.use_master_password), color = CtrlColors.Muted) }
            else if (vm.store.pinAvailable()) TextButton(onClick = { usePin = true; message = null }) { Text(stringResource(R.string.use_pin), color = CtrlColors.Muted) }
            TextButton(onClick = { confirmLogout = true }) { Text(stringResource(R.string.log_out), color = CtrlColors.Muted) }
        }
    }
    if (usePin) {
        PinPadScreen(
            title = stringResource(R.string.vault_locked),
            meta = meta,
            message = message?.first ?: stringResource(R.string.pin),
            isError = message?.second == true,
            pin = pin,
            shake = shake.value,
            checking = busy,
            enabled = !busy,
            onDigit = { d ->
                if (pin.length < PIN_MAX) {
                    message = null
                    pin += d
                    if (u.pinLength > 0 && pin.length == u.pinLength) submitPin()
                }
            },
            onBackspace = { pin = pin.dropLast(1) },
            onConfirm = ::submitPin,
            showConfirm = pin.length >= PIN_MIN && pin.length != u.pinLength,
            confirmLabel = stringResource(R.string.unlock),
            onBiometric = if (bioOk) ::askFingerprint else null,
            bottom = bottom,
        )
    } else {
        PasswordLock(meta, password, { password = it }, message, busy, shake.value, ::submitPassword, if (bioOk) ::askFingerprint else null, bottom)
    }
    if (confirmLogout) {
        ConfirmDialog(
            title = stringResource(R.string.log_out_q),
            body = logOutBody(vm),
            confirm = logOutLabel(vm),
            onDismiss = { confirmLogout = false },
            onConfirm = { confirmLogout = false; vm.logout() },
        )
    }
}

/** The question before logging out; a saved copy goes with it, and that is said. */
@Composable
fun logOutBody(vm: VaultManager): String = stringResource(if (vm.mayBeLast()) R.string.log_out_refused else R.string.log_out_body) + if (vm.store.hasCopy()) " " + stringResource(R.string.log_out_copy) else ""

@Composable
fun logOutLabel(vm: VaultManager): String = stringResource(if (vm.store.hasCopy()) R.string.log_out_and_copy else R.string.log_out)

@Composable
private fun LockHeader(title: String, meta: String, message: String?, isError: Boolean, badge: Boolean = true) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (badge) {
            Spacer(Modifier.height(40.dp))
            LockBadge()
            Spacer(Modifier.height(28.dp))
        }
        SectionLabel(stringResource(R.string.label_lock_brand))
        Spacer(Modifier.height(8.dp))
        Text(title, style = MaterialTheme.typography.headlineMedium.copy(fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-0.035).em), textAlign = TextAlign.Center, color = CtrlColors.Text)
        Spacer(Modifier.height(6.dp))
        if (meta.isNotEmpty()) Text(meta, style = CtrlType.Data, color = CtrlColors.Muted, textAlign = TextAlign.Center)
        if (!message.isNullOrEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium, color = if (isError) CtrlColors.Error else CtrlColors.Muted, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 340.dp))
        }
    }
}

@Composable
private fun PasswordLock(
    meta: String,
    password: String,
    onPassword: (String) -> Unit,
    message: Pair<String, Boolean>?,
    busy: Boolean,
    shake: Float,
    onSubmit: () -> Unit,
    onBiometric: (() -> Unit)?,
    bottom: @Composable () -> Unit,
) {
    var shown by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Surface(Modifier.fillMaxSize().blockTouches().pulseBackground(), color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LockHeader(stringResource(R.string.vault_locked), meta, message?.first, message?.second == true)
            Spacer(Modifier.height(28.dp))
            CtrlTextField(
                value = password,
                onValueChange = onPassword,
                label = { Text(stringResource(R.string.master_password)) },
                singleLine = true,
                visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onDone = { onSubmit() }),
                trailingIcon = {
                    IconButton(onClick = { shown = !shown }) { Icon(if (shown) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, stringResource(R.string.show)) }
                },
                modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp).focusRequester(focus).offset { IntOffset(shake.roundToInt(), 0) },
            )
            Spacer(Modifier.height(16.dp))
            if (busy) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp, color = CtrlColors.AccentText)
            else CtrlButton(stringResource(R.string.unlock), onClick = onSubmit, enabled = password.isNotEmpty(), modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp))
            if (onBiometric != null) {
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = onBiometric) {
                    Icon(Icons.Outlined.Fingerprint, null, tint = CtrlColors.AccentText)
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.use_fingerprint), color = CtrlColors.AccentText)
                }
            }
            Spacer(Modifier.height(12.dp))
            bottom()
        }
    }
}

/**
 * The PIN pad: accent lock square, "VKNXWORKS · CTRL", the title, PIN cells, then the 3-column keypad. The
 * bottom-left key is the fingerprint or, once enough digits are in, the accent confirm key.
 */
@Composable
private fun PinPadScreen(
    title: String,
    meta: String,
    message: String,
    isError: Boolean,
    pin: String,
    shake: Float,
    checking: Boolean,
    enabled: Boolean,
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
    onConfirm: () -> Unit,
    showConfirm: Boolean,
    confirmLabel: String,
    onBiometric: (() -> Unit)? = null,
    bottom: @Composable () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Surface(Modifier.fillMaxSize().blockTouches().pulseBackground(), color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground) {
        BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding()) {
            // Low and wide (the phone on its side): the digits next to the dots, or they would be below the edge.
            val low = maxHeight < 480.dp && maxWidth > maxHeight
            val gap = if (low) 8.dp else 12.dp
            val head: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
                    LockHeader(title, meta, message, isError, badge = !low)
                    Spacer(Modifier.height(24.dp))
                    Box(Modifier.height(20.dp).offset { IntOffset(shake.roundToInt(), 0) }, contentAlignment = Alignment.Center) {
                        if (checking) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = CtrlColors.AccentText)
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                val cell = RoundedCornerShape(5.dp)
                                repeat(maxOf(pin.length, PIN_MIN)) { i ->
                                    Box(Modifier.size(14.dp).clip(cell).then(if (i < pin.length) Modifier.background(CtrlColors.Accent) else Modifier.border(2.dp, CtrlColors.EmptyCell, cell)))
                                }
                            }
                        }
                    }
                    if (!low) Spacer(Modifier.height(28.dp))
                }
            }
            val keys: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier.widthIn(max = 420.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap), horizontalAlignment = Alignment.CenterHorizontally) {
                    listOf("123", "456", "789").forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                            row.forEach { d ->
                                DigitKey(d.toString(), enabled, Modifier.weight(1f)) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onDigit(d)
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        Box(Modifier.weight(1f)) {
                            when {
                                showConfirm -> PadKey(enabled, onConfirm, CtrlColors.Accent, null, null) {
                                    Text(confirmLabel.uppercase(), style = CtrlType.LabelStrong, color = CtrlColors.OnAccent, maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = CtrlType.LabelStrong.fontSize * 0.6f, maxFontSize = CtrlType.LabelStrong.fontSize, stepSize = 1.sp))
                                }
                                onBiometric != null -> PadKey(true, onBiometric, Color.Transparent, CtrlColors.AccentText, stringResource(R.string.use_fingerprint)) {
                                    Icon(Icons.Outlined.Fingerprint, null, Modifier.size(26.dp), tint = CtrlColors.AccentText)
                                }
                                else -> Spacer(Modifier.fillMaxWidth().height(LocalKeyHeight.current))
                            }
                        }
                        DigitKey("0", enabled, Modifier.weight(1f)) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onDigit('0')
                        }
                        Box(Modifier.weight(1f)) {
                            PadKey(enabled && pin.isNotEmpty(), onBackspace, Color.Transparent, null, stringResource(R.string.delete)) {
                                Icon(Icons.AutoMirrored.Outlined.Backspace, null, Modifier.size(24.dp), tint = CtrlColors.Muted)
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    bottom()
                }
            }
            if (low) {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp), contentAlignment = Alignment.Center) { head(Modifier.fillMaxWidth()) }
                    Box(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        CompositionLocalProvider(LocalKeyHeight provides 56.dp) { keys(Modifier) }
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(horizontal = 32.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    head(Modifier)
                    keys(Modifier)
                }
            }
        }
    }
}

/** Smaller keys when the phone lies on its side. */
private val LocalKeyHeight = compositionLocalOf { 68.dp }

@Composable
private fun PadKey(enabled: Boolean, onClick: () -> Unit, container: Color, border: Color?, description: String?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val shape = CtrlShapes.Key
    Box(
        modifier.fillMaxWidth().height(LocalKeyHeight.current).background(container, shape).clip(shape)
            .then(if (border != null) Modifier.border(1.dp, border, shape) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { if (description != null) contentDescription = description }
            .alpha(if (enabled) 1f else 0.4f),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun DigitKey(label: String, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    PadKey(enabled, onClick, CtrlColors.Surface, CtrlColors.Outline, null, modifier) { Text(label, style = CtrlType.Key, color = CtrlColors.Text) }
}

/** The account's files are there and can't be opened: says why, tries again, and lets you log in again. */
@Composable
fun UnreadableScreen(inApp: Boolean = true) {
    val vm = LocalContext.current.container.vault
    val why by vm.trouble.collectAsStateWithLifecycle()
    val mayStartOver by vm.mayStartOver.collectAsStateWithLifecycle()
    Surface(Modifier.fillMaxSize().pulseBackground(), color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground) {
        Column(Modifier.fillMaxSize().systemBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            MessageView(
                Icons.Outlined.Warning,
                stringResource(if (why == Trouble.BUSY) R.string.unreadable_busy_title else R.string.unreadable_title),
                stringResource(
                    when (why) {
                        Trouble.BUSY -> R.string.unreadable_busy_body
                        Trouble.DAMAGED -> R.string.unreadable_damaged_body
                        else -> R.string.unreadable_body
                    },
                ),
                Modifier.weight(1f),
                actionLabel = stringResource(R.string.unreadable_try),
                onAction = { vm.tryAgain() },
            )
            if (inApp && mayStartOver) {
                TextButton(onClick = { vm.startOver() }, modifier = Modifier.padding(bottom = 16.dp)) { Text(stringResource(R.string.log_in_again), color = CtrlColors.Muted) }
            }
        }
    }
}

/**
 * Asks for the master password again: before showing or copying an item's secrets ("Master password re-prompt"), or
 * before something that makes unlocking easier. [onOk] runs after the right password.
 */
@Composable
fun RepromptDialog(body: Int = R.string.reprompt_body, check: (suspend (String) -> VaultManager.Confirmed)? = null, onDismiss: () -> Unit, onOk: () -> Unit) {
    val context = LocalContext.current
    val vm = context.container.vault
    val scope = rememberCoroutineScope()
    var pw by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val wrong = stringResource(R.string.wrong_master_password)
    val notChecked = stringResource(R.string.password_not_checked)
    fun ask() {
        if (busy || pw.isEmpty()) return
        val p = pw
        busy = true
        scope.launch {
            val r = check?.invoke(p) ?: vm.confirmPassword(p)
            busy = false
            pw = ""
            when (r) {
                VaultManager.Confirmed.Yes -> onOk()
                VaultManager.Confirmed.Wrong -> error = wrong
                VaultManager.Confirmed.Limit -> onDismiss()
                VaultManager.Confirmed.NotChecked -> error = notChecked
            }
        }
    }
    CtrlAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.confirm_its_you)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(body))
                Spacer(Modifier.height(12.dp))
                CtrlTextField(
                    value = pw,
                    onValueChange = { pw = it; error = null },
                    label = { Text(stringResource(R.string.master_password)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onDone = { ask() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, color = CtrlColors.Error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = ::ask, enabled = !busy) { Text(stringResource(R.string.continue_)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = CtrlColors.Text) } },
        guard = true,
    )
}
