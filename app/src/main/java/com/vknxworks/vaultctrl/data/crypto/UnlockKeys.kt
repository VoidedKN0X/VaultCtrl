package com.vknxworks.vaultctrl.data.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The Android Keystore keys that wrap the vault's user key for the quick ways back in (VaultCtrl for Linux keeps the
 * same keys in the keyring):
 *
 * - **Fingerprint**: an AES-256-GCM key that only works right after a strong biometric match (class 3), for each single
 *   use, and stops working for good when a fingerprint is added. A faked "success" can't unwrap anything: the key
 *   itself is locked in the Keystore until the sensor says yes.
 * - **Never lock**: with "Never" as vault timeout, the user key is kept wrapped by a Keystore key that needs nothing
 *   (anyone who can unlock the phone can open the vault, which the setting says).
 *
 * Neither key can leave the phone's secure hardware.
 */
object UnlockKeys {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val AES_GCM = "AES/GCM/NoPadding"
    private const val IV_LEN = 12
    const val BIOMETRIC = "vaultctrl_unlock_biometric"
    private const val NEVER_LOCK = "vaultctrl_never_lock"
    /** The same, made by this version: never in the separate security chip. What it wrapped starts with [NEW]. */
    private const val NEVER_LOCK_2 = "vaultctrl_never_lock_2"
    private const val NEW = "2:"

    private fun keyStore() = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    fun delete(alias: String) = KeystoreAes.delete(alias)

    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)
    private fun unb64(s: String): ByteArray? = runCatching { Base64.getDecoder().decode(s) }.getOrNull()

    /** A new fingerprint-bound key and a cipher to encrypt with it, for the prompt that turns fingerprint unlock on. */
    fun biometricEnrolCipher(): Cipher? = runCatching {
        delete(BIOMETRIC)
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(BIOMETRIC, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(true)
                // 0 = a fresh fingerprint match for every single use.
                .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                .setInvalidatedByBiometricEnrollment(true)
                .build(),
        )
        Cipher.getInstance(AES_GCM).apply { init(Cipher.ENCRYPT_MODE, gen.generateKey()) }
    }.getOrNull()

    /** The user key wrapped with the cipher the enrolment prompt unlocked. */
    fun biometricWrap(cipher: Cipher, userKey: ByteArray): String? = runCatching { b64(cipher.iv + cipher.doFinal(userKey)) }.getOrNull()

    sealed class Unwrap {
        class Ready(val cipher: Cipher) : Unwrap()
        /** A fingerprint was added or removed: the key is gone for good. */
        data object Invalidated : Unwrap()
        data object Unavailable : Unwrap()
    }

    /** A cipher for the unlock prompt. */
    fun biometricUnlockCipher(wrapped: String): Unwrap {
        val data = unb64(wrapped)?.takeIf { it.size > IV_LEN } ?: return Unwrap.Unavailable
        return try {
            val key = keyStore().getKey(BIOMETRIC, null) as? SecretKey ?: return Unwrap.Unavailable
            Unwrap.Ready(Cipher.getInstance(AES_GCM).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, IV_LEN)) })
        } catch (e: KeyPermanentlyInvalidatedException) {
            Unwrap.Invalidated
        } catch (e: Exception) {
            Unwrap.Unavailable
        }
    }

    /** The user key, with the cipher a strong fingerprint match unlocked. */
    fun biometricOpen(cipher: Cipher, wrapped: String): ByteArray? {
        val data = unb64(wrapped)?.takeIf { it.size > IV_LEN } ?: return null
        return runCatching { cipher.doFinal(data, IV_LEN, data.size - IV_LEN) }.getOrNull()
    }

    /** The user key wrapped for "Never" as timeout, checked by opening it again. */
    fun neverLockWrap(userKey: ByteArray): String? = runCatching {
        val c = Cipher.getInstance(AES_GCM)
        c.init(Cipher.ENCRYPT_MODE, KeystoreAes.key(NEVER_LOCK_2))
        val wrapped = NEW + b64(c.iv + c.doFinal(userKey))
        val back = (neverLockOpen(wrapped) as? NeverLock.Open)?.key ?: return null
        wrapped.takeIf { back.contentEquals(userKey) }.also { back.fill(0) }
    }.getOrNull()

    sealed class NeverLock {
        class Open(val key: ByteArray) : NeverLock()
        /** Not now: the phone's secure storage didn't answer. */
        data object Busy : NeverLock()
        /** Its key doesn't work any more. */
        data object Dead : NeverLock()
    }

    /** Made by an earlier version: replaced while it still opens. */
    fun neverLockIsOld(wrapped: String) = !wrapped.startsWith(NEW)

    fun neverLockOpen(wrapped: String): NeverLock = try {
        val data = unb64(wrapped.removePrefix(NEW))!!
        val key = KeystoreAes.existing(if (neverLockIsOld(wrapped)) NEVER_LOCK else NEVER_LOCK_2)
        if (key == null) NeverLock.Dead else {
            val c = Cipher.getInstance(AES_GCM)
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, IV_LEN))
            NeverLock.Open(c.doFinal(data, IV_LEN, data.size - IV_LEN))
        }
    } catch (e: Exception) {
        if (keystoreIsBusy(e)) NeverLock.Busy else NeverLock.Dead
    }

    /** The key of today, so the next [neverLockWrap] makes another: only after the vault was opened another way. */
    fun renewNeverLock() = delete(NEVER_LOCK_2)

    fun deleteOldNeverLock() = delete(NEVER_LOCK)

    fun deleteNeverLock() {
        delete(NEVER_LOCK)
        delete(NEVER_LOCK_2)
    }
}
