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
    const val NEVER_LOCK = "vaultctrl_never_lock"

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
            val key = keyStore().getKey(BIOMETRIC, null) as? SecretKey ?: return Unwrap.Invalidated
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

    /** The user key wrapped for "Never" as timeout. */
    fun neverLockWrap(userKey: ByteArray): String? = runCatching {
        val c = Cipher.getInstance(AES_GCM)
        c.init(Cipher.ENCRYPT_MODE, KeystoreAes.key(NEVER_LOCK))
        b64(c.iv + c.doFinal(userKey))
    }.getOrNull()

    fun neverLockOpen(wrapped: String): ByteArray? = runCatching {
        val data = unb64(wrapped)!!
        val key = KeystoreAes.existing(NEVER_LOCK) ?: return null
        val c = Cipher.getInstance(AES_GCM)
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, IV_LEN))
        c.doFinal(data, IV_LEN, data.size - IV_LEN)
    }.getOrNull()
}
