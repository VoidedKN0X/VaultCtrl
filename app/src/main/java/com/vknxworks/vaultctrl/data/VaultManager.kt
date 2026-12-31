package com.vknxworks.vaultctrl.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.vknxworks.vaultctrl.data.bw.Account
import com.vknxworks.vaultctrl.data.bw.ApiException
import com.vknxworks.vaultctrl.data.bw.CryptoException
import com.vknxworks.vaultctrl.data.bw.OfflineException
import com.vknxworks.vaultctrl.data.bw.SavedCopy
import com.vknxworks.vaultctrl.data.bw.Session
import com.vknxworks.vaultctrl.data.bw.SymKey
import com.vknxworks.vaultctrl.data.bw.Vault
import com.vknxworks.vaultctrl.data.bw.KeyChangedException
import com.vknxworks.vaultctrl.data.bw.WrongSecretException
import com.vknxworks.vaultctrl.data.bw.dec
import com.vknxworks.vaultctrl.data.bw.enc
import com.vknxworks.vaultctrl.data.bw.pinProtect
import com.vknxworks.vaultctrl.data.bw.pinUnlock
import com.vknxworks.vaultctrl.data.crypto.UnlockKeys
import com.vknxworks.vaultctrl.data.settings.AppSettings
import com.vknxworks.vaultctrl.data.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher

/**
 * The signed-in account and its lock, for the whole app (screens, the autofill service): logging in and out, locking
 * and unlocking (master password, Bitwarden's PIN unlock, fingerprint), the vault timeout, syncing, and the decrypted
 * vault while unlocked. VaultCtrl for Linux's ui/lock.rs and ui/window.rs without the GTK.
 *
 * Locking overwrites the keys, drops the decrypted vault, clears a copied secret and closes every screen.
 */
class VaultManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settingsRepo: SettingsRepository,
    val store: VaultStore,
    val clipboard: Clipboard,
) {
    enum class State { LOADING, LOGGED_OUT, LOCKED, UNLOCKED, UNREADABLE }

    private val _state = MutableStateFlow(State.LOADING)
    val state: StateFlow<State> = _state

    private val _vault = MutableStateFlow<Vault?>(null)
    /** Everything decrypted, while unlocked. */
    val vault: StateFlow<Vault?> = _vault

    /** What is kept from before the server said the vault is empty. */
    data class CopyInfo(val savedAt: Long, val items: Int)

    private val _copy = MutableStateFlow<CopyInfo?>(null)
    /** There is a saved copy (see [Session.copiedVault]); [CopyInfo.items] is -1 while it can't be opened. */
    val copy: StateFlow<CopyInfo?> = _copy

    private val _copyVault = MutableStateFlow<Vault?>(null)
    /** The saved copy, decrypted, while it is being looked at. */
    val copyVault: StateFlow<Vault?> = _copyVault

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing

    /** Short messages for the screen (sync failed, offline copy…). */
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages

    /** Goes up on every lock, so screens can close and the lock screen can offer the fingerprint again. */
    private val _lockCount = MutableStateFlow(0)
    val lockCount: StateFlow<Int> = _lockCount

    @Volatile var session: Session? = null
        private set

    /** What the generator made, newest first, until the vault locks. */
    val generatorHistory = MutableStateFlow<List<String>>(emptyList())

    /** Set after a login with key-stretching settings below Bitwarden's defaults: the advice to raise them, shown once. */
    val kdfAdvice = MutableStateFlow<com.vknxworks.vaultctrl.data.bw.Kdf?>(null)

    fun generated(value: String) {
        if (value.isNotEmpty()) generatorHistory.value = (listOf(value) + generatorHistory.value.filter { it != value }).take(50)
    }

    private val settings: AppSettings get() = settingsRepo.settings.value

    fun account(): Account? = session?.account()

    fun bootCount(): Int = runCatching { android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.BOOT_COUNT) }.getOrDefault(-1)

    /** One identifier per installation (Bitwarden's appId), not secret. */
    val deviceId: String by lazy {
        val p = context.getSharedPreferences("device", Context.MODE_PRIVATE)
        p.getString("id", null)?.takeIf { runCatching { UUID.fromString(it) }.isSuccess } ?: UUID.randomUUID().toString().also { p.edit().putString("id", it).commit() }
    }

    val deviceName: String by lazy {
        val n = runCatching { android.provider.Settings.Global.getString(context.contentResolver, android.provider.Settings.Global.DEVICE_NAME) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: listOf(Build.MANUFACTURER.replaceFirstChar { it.uppercase() }, Build.MODEL).distinct().joinToString(" ").trim()
        "VaultCtrl on $n".take(60)
    }

    private val _trouble = MutableStateFlow<Trouble?>(null)
    /** Why the files can't be opened, in [State.UNREADABLE]. */
    val trouble: StateFlow<Trouble?> = _trouble

    private val _mayStartOver = MutableStateFlow(false)
    /** Logging in again is offered: not while the phone only didn't answer, unless "Try again" didn't help. */
    val mayStartOver: StateFlow<Boolean> = _mayStartOver

    private val opening = Mutex()

    private val _notKept = MutableStateFlow<VaultStore.Kept?>(null)
    /** Logged in, and the account couldn't be saved: this login only lasts until the app closes. */
    val notKept: StateFlow<VaultStore.Kept?> = _notKept

    init {
        store.onNotSaved = { if (_notKept.value == null) _messages.tryEmit(MSG_NOT_SAVED) }
    }

    /** The first screen: the vault (unlocked by the never-lock key), the lock screen, or the login. */
    fun load() {
        scope.launch(Dispatchers.IO) {
            store.sweep()
            open()
            // It may answer in a moment, or after longer. Asked further and further apart while the page is there.
            for (pause in listOf(300L, 1_000L, 4_000L, 15_000L, 60_000L, 300_000L)) {
                if (_state.value != State.UNREADABLE) break
                delay(pause)
                open()
            }
        }
    }

    private suspend fun open() = opening.withLock {
        if (_state.value != State.LOADING && _state.value != State.UNREADABLE) return@withLock
        if (!store.hasAccount()) {
            _state.value = State.LOGGED_OUT
            return@withLock
        }
        val why = store.trouble()
        val account = if (why == null) store.loadAccount() else null
        if (account == null) {
            val shown = why ?: Trouble.BUSY
            _trouble.value = shown
            _mayStartOver.value = _mayStartOver.value || shown != Trouble.BUSY
            _state.value = State.UNREADABLE
            return@withLock
        }
        val copy = store.loadCache()
        copyDamaged = copy.isEmpty() && store.damaged(VaultStore.CACHE)
        val s = Session.resume(account, store.loadTokens(), copy, store, deviceName)
        session = s
        settingsRepo.loaded.let { while (!it.value) delay(20) }
        _trouble.value = null
        _mayStartOver.value = false
        if (tryNeverLock(s)) unlocked(withSecret = false) else _state.value = State.LOCKED
    }

    /** "Try again" on the page that says the files can't be opened. */
    fun tryAgain() {
        scope.launch(Dispatchers.IO) {
            open()
            if (_state.value == State.UNREADABLE) _mayStartOver.value = true
        }
    }

    /** Log in again because the files can't be opened: they are kept, under other names. */
    fun startOver() {
        scope.launch(Dispatchers.IO) {
            val r = opening.withLock {
                if (_state.value != State.UNREADABLE) return@launch
                store.startOver().also { if (it == VaultStore.StartOver.LOG_IN) _state.value = State.LOGGED_OUT }
            }
            if (r != VaultStore.StartOver.LOG_IN) open()
        }
    }

    /** The lock screen says so: these files are damaged, while the account itself opens. */
    fun unlockDamaged(): Boolean = store.damaged(VaultStore.UNLOCK)

    @Volatile var copyDamaged = false
        private set

    // ---------------------------------------------------------------------------------------- unlocking

    /** "Never" as timeout: the user key comes back from the Keystore at start. */
    private fun tryNeverLock(s: Session): Boolean {
        if (settings.vaultTimeout != -2L || store.passwordOnly()) return false
        val w = store.unlockState().autoWrapped.takeIf { it.isNotEmpty() } ?: return false
        val b = (UnlockKeys.neverLockOpen(w) as? UnlockKeys.NeverLock.Open)?.key ?: return false
        return try {
            s.unlockWithKey(SymKey.fromBytes(b))
            true
        } catch (e: Exception) {
            if (e is KeyChangedException) dropOldKey(s)
            false
        } finally {
            b.fill(0)
        }
    }

    /** The account got another key on another device: the lock screen says so until the master password was used. */
    @Volatile var keyChanged = false
        private set

    /** What holds the account's old key goes; after this only the master password opens the vault. */
    private fun dropOldKey(s: Session) {
        keyChanged = true
        if (s.ifLoggedIn { store.dropOldKey() } != true) return
        UnlockKeys.delete(UnlockKeys.BIOMETRIC)
        UnlockKeys.deleteNeverLock()
        fingerprintInvalid = false
    }

    /** A sync found another account key, and [s] locked itself: the pages lock too. */
    private fun lockForNewKey(s: Session): Boolean {
        if (!s.takeKeyChanged()) return false
        // Before the lock screen looks at it.
        dropOldKey(s)
        scope.launch(Dispatchers.Main) { if (session === s) lock() }
        return true
    }

    /** After any unlock: keep the helper copies of the key up to date, then show the vault. */
    private suspend fun unlocked(withSecret: Boolean) {
        val s = session ?: return
        s.userKey()?.let { user ->
            try {
                s.ifLoggedIn { helperCopies(user, withSecret) } ?: return
                pinInMemory(s, user)
            } finally {
                user.wipe()
            }
        } ?: return
        awayAt = 0L
        refreshVault()
        s.ifLoggedIn { _state.value = State.UNLOCKED } ?: return
        if (settings.syncOnUnlock || copyDamaged) sync(quiet = true)
    }

    /** Inside [Session.ifLoggedIn]. */
    private fun helperCopies(user: SymKey, withSecret: Boolean) {
        keyChanged = false
        if (withSecret) store.markSecretUsed(bootCount())
        val u = store.unlockState()
        if (settings.vaultTimeout == -2L) {
            keepNeverLock(u.autoWrapped, user)
        } else if (u.autoWrapped.isNotEmpty() && !settingsRepo.unreadable) {
            if (store.updateUnlock { it.copy(autoWrapped = "") } != null) UnlockKeys.deleteNeverLock()
        }
        // Its key is gone for good, and the vault was opened another way: turned off, as the lock screen said.
        if (withSecret && fingerprintInvalid) disableFingerprint()
    }

    /**
     * A PIN that only lives in memory comes back once the master password was used (Bitwarden keeps the PIN itself encrypted
     * with the user key for this). Slow, and it needs the account: not inside [Session.ifLoggedIn].
     */
    private fun pinInMemory(s: Session, user: SymKey) {
        val u = store.unlockState()
        if (!u.pinSet || store.pinProtected() != null || u.pinEncrypted.isEmpty()) return
        val pin = runCatching { dec(u.pinEncrypted, user) }.getOrNull() ?: return
        val wrapped = runCatching { pinProtect(pin, s.account(), user) }.getOrNull() ?: return
        s.ifLoggedIn { store.setPinMemory(wrapped) }
    }

    /** The copy of [user] for "Never" as timeout: made when there is none, moved to a new key, or made again when its key is gone. */
    private fun keepNeverLock(wrapped: String, user: SymKey) {
        val now = if (wrapped.isEmpty()) null else UnlockKeys.neverLockOpen(wrapped)
        if (now is UnlockKeys.NeverLock.Open) now.key.fill(0)
        if (now is UnlockKeys.NeverLock.Busy) return
        if (now is UnlockKeys.NeverLock.Open && !UnlockKeys.neverLockIsOld(wrapped)) return
        if (now is UnlockKeys.NeverLock.Dead && !UnlockKeys.neverLockIsOld(wrapped)) UnlockKeys.renewNeverLock()
        val b = user.toBytes()
        val w = UnlockKeys.neverLockWrap(b)
        b.fill(0)
        if (w != null && store.updateUnlock { it.copy(autoWrapped = w) } != null) UnlockKeys.deleteOldNeverLock()
    }

    /** Just logged in with the master password: open the vault and sync it. */
    suspend fun loggedIn(s: Session) {
        session = s
        withContext(Dispatchers.IO) {
            checkKept()
            store.passwordRight()
        }
        settingsRepo.update(quiet = true) { it.copy(lastEmail = s.account().email, lastRegion = s.account().region, lastServer = s.account().base) }
        unlocked(withSecret = true)
        if (!settings.syncOnUnlock) sync(quiet = true)
    }

    private fun checkKept(): Boolean {
        val k = store.accountKept()
        _notKept.value = k.takeIf { it != VaultStore.Kept.YES }
        return k == VaultStore.Kept.YES
    }

    /** "Try again" after a login that couldn't be saved. True when it is saved now. */
    suspend fun keepAgain(): Boolean = withContext(Dispatchers.IO) {
        val s = session ?: return@withContext false
        store.askAgain()
        s.keep()
        val user = s.userKey()
        s.ifLoggedIn {
            if (!checkKept()) return@ifLoggedIn false
            if (user == null) return@ifLoggedIn true
            store.markSecretUsed(bootCount())
            if (settings.vaultTimeout == -2L) keepNeverLock(store.unlockState().autoWrapped, user)
            true
        }.also { user?.wipe() } ?: false
    }

    /** Unlock with the master password (slow KDF, off the main thread). Returns an error, or null. */
    suspend fun unlockPassword(password: String): UnlockError? = withContext(Dispatchers.Default) {
        val s = session ?: return@withContext UnlockError.NO_ACCOUNT
        try {
            s.unlockWithPassword(password)
            s.ifLoggedIn { store.passwordRight() }
            unlocked(withSecret = true)
            null
        } catch (e: WrongSecretException) {
            UnlockError.WRONG
        } catch (e: CryptoException) {
            if (e.kind == CryptoException.Kind.UNSUPPORTED) UnlockError.UNSUPPORTED else UnlockError.WRONG
        }
    }

    enum class UnlockError { WRONG, NO_ACCOUNT, UNSUPPORTED, PIN_LIMIT, PASSWORD_LIMIT, PIN_UNAVAILABLE, PIN_NOT_COUNTED, KEY_CHANGED, BUSY }

    sealed class Confirmed {
        data object Yes : Confirmed()
        data object Wrong : Confirmed()
        /** Too many wrong tries: the vault locks, and only the master password opens it. */
        data object Limit : Confirmed()
        /** The password couldn't be checked, for example without enough memory: that isn't a wrong try. */
        data object NotChecked : Confirmed()
    }

    private val confirming = Mutex()

    /** Asks the open vault for its master password again, on the phone itself. */
    suspend fun confirmPassword(password: String): Confirmed = counted {
        it.checkPassword(password).wipe()
        true
    }

    /** Opens the saved copy with the key in use now. False: it needs the master password it had then ([openCopy] with it). */
    suspend fun openCopy(): Boolean = withContext(Dispatchers.Default) {
        _copyVault.value = runCatching { session?.copiedVault() }.getOrNull()
        _copyVault.value != null
    }

    /** Opens the saved copy with the master password it had then. */
    suspend fun openCopy(password: String): Confirmed = counted { s ->
        _copyVault.value = s.copiedVault(password) ?: error("no copy")
        s.copyHasPasswordOfNow()
    }

    fun closeCopy() {
        _copyVault.value = null
    }

    /** You chose the server's vault. False: the copy couldn't be deleted. */
    suspend fun dropCopy(): Boolean = withContext(Dispatchers.IO) {
        store.dropCopy().also {
            if (it) _copyVault.value = null
            lookForCopy()
        }
    }

    private fun lookForCopy() {
        _copy.value = if (!store.hasCopy()) null else when (val c = store.loadCopy()) {
            is SavedCopy.Here -> CopyInfo(c.copy.account.lastSync, (c.copy.vault["ciphers"] as? kotlinx.serialization.json.JsonArray)?.size ?: 0)
            else -> CopyInfo(0, -1)
        }
    }

    /** One master password at a time, see [VaultStore.tryPassword]. */
    private suspend fun counted(check: (Session) -> Boolean): Confirmed = confirming.withLock {
        withContext(Dispatchers.Default) {
            val s = session ?: return@withContext Confirmed.NotChecked
            when (store.tryPassword(s) { check(s) }) {
                VaultStore.PasswordTry.RIGHT -> Confirmed.Yes
                VaultStore.PasswordTry.WRONG -> Confirmed.Wrong
                VaultStore.PasswordTry.LIMIT -> tooManyTries()
                VaultStore.PasswordTry.NOT_CHECKED -> Confirmed.NotChecked
            }
        }
    }

    private fun tooManyTries(): Confirmed {
        // Not on the asking page's own scope: the vault locks also when that page is closed meanwhile.
        scope.launch(Dispatchers.Main) { lock() }
        return Confirmed.Limit
    }

    sealed class PinResult {
        data object Ok : PinResult()
        data class Wrong(val left: Int) : PinResult()
        data class Refused(val why: UnlockError) : PinResult()
    }

    /** A PIN is being checked: only one at a time. */
    private val pinChecking = AtomicBoolean(false)

    /**
     * Unlock with the PIN. One PIN at a time, and none past the limit: a PIN sent while another is being checked is
     * dropped. Every try is counted before it's checked, so ending the app mid-check doesn't give a free try. After
     * 5 wrong PINs the master password is needed.
     */
    suspend fun unlockPin(pin: String): PinResult {
        if (!pinChecking.compareAndSet(false, true)) return PinResult.Refused(UnlockError.BUSY)
        try {
            return withContext(Dispatchers.Default) {
                // Tries that can't be read, or a try that can't be written down: no PIN is checked at all.
                val known = store.unlockStateOrNull() ?: return@withContext PinResult.Refused(UnlockError.PIN_NOT_COUNTED)
                if (store.passwordOnly()) return@withContext PinResult.Refused(UnlockError.PASSWORD_LIMIT)
                if (known.pinFailures >= VaultStore.MAX_PIN_FAILURES) return@withContext PinResult.Refused(UnlockError.PIN_LIMIT)
                val s = session ?: return@withContext PinResult.Refused(UnlockError.NO_ACCOUNT)
                val wrapped = store.pinProtected() ?: return@withContext PinResult.Refused(UnlockError.PIN_UNAVAILABLE)
                val counted = s.ifLoggedIn { store.updateUnlock { it.copy(pinFailures = it.pinFailures + 1) } ?: UnlockState(pinFailures = -1) }?.takeIf { it.pinFailures >= 0 } ?: return@withContext PinResult.Refused(UnlockError.PIN_NOT_COUNTED)
                try {
                    s.unlockWithKey(pinUnlock(pin, s.account(), wrapped))
                    unlocked(withSecret = true)
                    PinResult.Ok
                } catch (e: KeyChangedException) {
                    // The right PIN, for a key that isn't the account's any more.
                    dropOldKey(s)
                    PinResult.Refused(UnlockError.KEY_CHANGED)
                } catch (e: Exception) {
                    PinResult.Wrong((VaultStore.MAX_PIN_FAILURES - counted.pinFailures).coerceAtLeast(0))
                }
            }
        } finally {
            pinChecking.set(false)
        }
    }

    /** The fingerprint may be offered now (set up, not after a restart or 72 hours without the master password or PIN). */
    fun fingerprintAllowed(): Boolean = store.fingerprintAllowed(bootCount())

    fun fingerprintSet(): Boolean = store.unlockState().bioWrapped.isNotEmpty()

    /** A fingerprint was added: the key can't come back. */
    @Volatile private var fingerprintInvalid = false

    /** A cipher for the unlock prompt. Nothing is deleted here; after an added fingerprint, the next unlock with the master password or PIN turns fingerprint unlock off. */
    fun biometricUnlockCipher(): UnlockKeys.Unwrap {
        val w = store.unlockState().bioWrapped
        val r = UnlockKeys.biometricUnlockCipher(w)
        if (r is UnlockKeys.Unwrap.Invalidated) fingerprintInvalid = true
        return r
    }

    suspend fun unlockBiometric(cipher: Cipher): Boolean = withContext(Dispatchers.Default) {
        val s = session ?: return@withContext false
        // The restart / 72-hour rule is enforced here too, not only by the lock screen offering the prompt
        // (security review: defence in depth for any other caller).
        if (!fingerprintAllowed()) return@withContext false
        val b = UnlockKeys.biometricOpen(cipher, store.unlockState().bioWrapped) ?: return@withContext false
        try {
            s.unlockWithKey(SymKey.fromBytes(b))
            unlocked(withSecret = false)
            true
        } catch (e: Exception) {
            if (e is KeyChangedException) dropOldKey(s)
            false
        } finally {
            b.fill(0)
        }
    }

    // ---------------------------------------------------------------------------------------- PIN and fingerprint settings

    /** Turns PIN unlock on. [persistent]: the PIN also works after VaultCtrl restarts. */
    suspend fun enablePin(pin: String, persistent: Boolean): Boolean = withContext(Dispatchers.Default) {
        val s = session ?: return@withContext false
        val user = s.userKey() ?: return@withContext false
        try {
            val wrapped = pinProtect(pin, s.account(), user)
            val pinSealed = enc(pin, user)
            s.ifLoggedIn { store.setPinProtected(wrapped, persistent, pin.length, pinSealed) } ?: false
        } catch (e: Exception) {
            false
        } finally {
            user.wipe()
        }
    }

    fun disablePin() = store.setPinProtected(null, false, 0, "")

    /** Finishes turning fingerprint unlock on with the cipher the enrolment prompt unlocked. */
    fun enableFingerprint(cipher: Cipher): Boolean {
        val user = session?.userKey() ?: return false
        val b = user.toBytes()
        try {
            val w = UnlockKeys.biometricWrap(cipher, b) ?: return false
            store.updateUnlock(renew = true) { it.copy(bioWrapped = w) } ?: return false
            fingerprintInvalid = false
            store.markSecretUsed(bootCount())
            return true
        } finally {
            b.fill(0)
            user.wipe()
        }
    }

    fun disableFingerprint() {
        if (store.updateUnlock { it.copy(bioWrapped = "") } == null) return
        UnlockKeys.delete(UnlockKeys.BIOMETRIC)
        fingerprintInvalid = false
    }

    /** The vault timeout changed: make (or remove) the never-lock copy of the key now. */
    fun timeoutChanged(secs: Long) {
        scope.launch(Dispatchers.Default) {
            if (secs == -2L) {
                val user = session?.userKey() ?: return@launch
                session?.ifLoggedIn { keepNeverLock(store.unlockState().autoWrapped, user) }
                user.wipe()
            } else if (session?.ifLoggedIn { store.updateUnlock { it.copy(autoWrapped = "") } != null } == true) {
                UnlockKeys.deleteNeverLock()
            }
        }
    }

    // ---------------------------------------------------------------------------------------- locking

    fun lock() {
        val s = session ?: return
        if (_state.value != State.UNLOCKED) return
        s.lock()
        _vault.value = null
        _copyVault.value = null
        generatorHistory.value = emptyList()
        clipboard.clearIfOurs()
        cancelTimer()
        _state.value = State.LOCKED
        _lockCount.value++
    }

    /** The server refused this login or has another account, and there are items here: they may be the last ones. */
    fun mayBeLast(): Boolean = session?.mayBeLast() == true

    /** Forgets this account and its offline copy on this phone. */
    fun logout() {
        val s = session
        s?.logout()
        session = null
        _notKept.value = null
        _vault.value = null
        _copy.value = null
        _copyVault.value = null
        generatorHistory.value = emptyList()
        clipboard.clearIfOurs()
        cancelTimer()
        disarmDuo()
        _syncing.value = false
        // The login page comes when everything is gone: what a new login saves must not be deleted with it.
        _state.value = State.LOADING
        scope.launch(Dispatchers.IO) {
            val forget = {
                store.forgetAll()
                UnlockKeys.delete(UnlockKeys.BIOMETRIC)
                UnlockKeys.deleteNeverLock()
            }
            try {
                if (s != null) s.afterLastWrite(forget) else forget()
            } finally {
                _state.value = State.LOGGED_OUT
            }
        }
        _lockCount.value++
    }

    private val main = Handler(Looper.getMainLooper())
    private var awayAt = 0L
    private var expectReturnAt = 0L
    private var awayLimitMs = 0L
    private val timeout = Runnable { timeoutNow() }

    private fun cancelTimer() = main.removeCallbacks(timeout)

    /** VaultCtrl itself opens something else (file picker, browser for Duo): that trip doesn't count as leaving, unless it takes more than 5 minutes. */
    fun expectReturn() {
        expectReturnAt = SystemClock.elapsedRealtime()
    }

    /** VaultCtrl left the screen: start the vault timeout. */
    fun onBackground() {
        if (_state.value != State.UNLOCKED || awayAt > 0) return
        awayAt = SystemClock.elapsedRealtime()
        val secs = settings.vaultTimeout
        if (secs < 0) return
        val exempt = expectReturnAt > 0 && awayAt - expectReturnAt < 5_000
        expectReturnAt = 0
        val limit = if (exempt) maxOf(secs, 300L) else secs
        awayLimitMs = limit * 1000
        if (limit == 0L) timeoutNow() else main.postDelayed(timeout, awayLimitMs)
    }

    /** VaultCtrl came back: stop the timeout (or lock now when it ran out while the phone slept). */
    fun onForeground() {
        cancelTimer()
        val since = awayAt
        awayAt = 0
        if (_state.value != State.UNLOCKED || since <= 0) return
        if (settings.vaultTimeout < 0) return
        // The handler doesn't run while the phone sleeps: check the time away (which counts sleep) now.
        if (SystemClock.elapsedRealtime() - since >= awayLimitMs) timeoutNow()
    }

    /** The vault timeout ran out: lock, or log out if that's the chosen action. */
    private fun timeoutNow() {
        if (_state.value != State.UNLOCKED) return
        end(settings.timeoutAction)
    }

    private fun end(action: String) = when (atTimeout(action, store.hasCopy(), mayBeLast())) {
        AtTimeout.LOCK -> lock()
        AtTimeout.LOCK_FOR_PASSWORD -> {
            // Before the lock screen looks at it.
            store.askPasswordNext()
            lock()
        }
        AtTimeout.LOG_OUT -> logout()
    }

    /** The phone's screen turned off: lock (or log out, with "log out" right away), when chosen. */
    fun onScreenOff() {
        if (!settings.lockWithPhone || _state.value != State.UNLOCKED) return
        end(if (settings.vaultTimeout == 0L) settings.timeoutAction else "lock")
    }

    // ---------------------------------------------------------------------------------------- sync and changes

    suspend fun refreshVault() {
        val s = session ?: return
        val v = withContext(Dispatchers.Default) {
            lookForCopy()
            runCatching { s.vault() }.getOrNull()
        }
        if (s.unlocked && session === s) _vault.value = v
    }

    /** Syncs now; offline the vault stays as it was (the offline copy). [quiet]: by itself, so a login the server refused isn't sent again. */
    fun sync(quiet: Boolean = false) {
        val s = session ?: return
        if (!quiet) s.allowLogin()
        if (_syncing.value) return
        _syncing.value = true
        scope.launch(Dispatchers.IO) {
            try {
                s.sync()
                copyDamaged = false
                if (_notKept.value != null) keepAgain()
                if (session !== s) return@launch
                refreshVault()
                if (!quiet) _messages.tryEmit(MSG_SYNCED)
            } catch (e: OfflineException) {
                if (session === s) _messages.tryEmit(MSG_OFFLINE)
            } catch (e: ApiException) {
                if (lockForNewKey(s)) return@launch
                // Logged out meanwhile: its answer is nobody's any more.
                if (session !== s) return@launch
                if (e.status == 401) sessionEnded() else _messages.tryEmit(e.message ?: MSG_OFFLINE)
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: MSG_OFFLINE)
            } finally {
                if (session === s) _syncing.value = false
            }
        }
    }

    /** The server ended the session (the refresh token is no longer valid): log in again. */
    private fun sessionEnded() {
        _messages.tryEmit(MSG_SESSION_ENDED)
    }

    /** A change to the vault (save, delete, Send…), on an IO thread, then the decrypted vault again. */
    suspend fun <T> change(block: (Session) -> T): T {
        val s = session ?: throw IllegalStateException("locked")
        return try {
            withContext(Dispatchers.IO) { block(s) }
        } finally {
            // Also after a change with an unknown end: it was synced, so the page shows what the server has.
            withContext(NonCancellable) { if (!lockForNewKey(s)) refreshVault() }
        }
    }

    // ---------------------------------------------------------------------------------------- Duo

    /** Waiting for Duo's answer from the browser: (code, state). Only then are bitwarden:// links accepted at all. */
    private var duoHandler: ((String, String) -> Unit)? = null

    /** The manifest's bitwarden:// link handler (an activity alias, off unless a Duo login is waiting). */
    private val duoAlias get() = ComponentName(context.packageName, "com.vknxworks.vaultctrl.DuoCallback")

    /** A Duo login is waiting: accept bitwarden:// links until it's done (the link handler is switched on only now). */
    fun armDuo(handler: (String, String) -> Unit) {
        duoHandler = handler
        runCatching { context.packageManager.setComponentEnabledSetting(duoAlias, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP) }
    }

    fun disarmDuo() {
        duoHandler = null
        runCatching { context.packageManager.setComponentEnabledSetting(duoAlias, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP) }
    }

    /** bitwarden://duo-callback?code=…&state=… from the browser. Ignored unless a Duo login is waiting. */
    fun duoCallback(uri: android.net.Uri): Boolean {
        val h = duoHandler ?: return false
        if (uri.scheme != "bitwarden" || uri.host != "duo-callback") return false
        val code = uri.getQueryParameter("code")?.takeIf { it.isNotEmpty() && it.length < 4096 } ?: return false
        val state = uri.getQueryParameter("state") ?: ""
        h(code, state)
        return true
    }

    companion object {
        const val MSG_SYNCED = "synced"
        const val MSG_OFFLINE = "offline"
        const val MSG_SESSION_ENDED = "session-ended"
        const val MSG_NOT_SAVED = "not-saved"
    }
}
