package com.vknxworks.vaultctrl.data.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Wraps the data key with AES-256-GCM keys in the Android Keystore (not exportable, no fingerprint or PIN needed):
 *
 *     "<APP>-KEY2" | name of the key (12 letters) | IV (12, chosen by the Keystore) | ciphertext + tag
 *
 * Every [wrap] makes a key of its own, so two wraps never depend on the same one and no key takes another's place. New
 * keys are never made in the phone's separate security chip (StrongBox): keys there can stop working after a system
 * update. Files from before ("<APP>-KEY1", made with the key [alias], maybe in that chip) can still be read.
 */
class KeystoreWrapper(private val alias: String) : KeyWrapper {
    override fun wrap(plain: ByteArray): ByteArray {
        val name = ByteArray(NAME_LEN / 2).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, make(alias + "_" + name))
        val iv = cipher.iv
        if (iv == null || iv.size != IV_LEN) throw IllegalStateException("unexpected IV")
        return MAGIC + name.toByteArray(Charsets.US_ASCII) + iv + cipher.doFinal(plain)
    }

    override fun unwrap(wrapped: ByteArray): ByteArray {
        val old = isOld(wrapped)
        val at = if (old) OLD_MAGIC.size else MAGIC.size + NAME_LEN
        if (!old && !starts(wrapped, MAGIC) || wrapped.size <= at + IV_LEN) throw IllegalStateException("not a key file")
        val key = store().getKey(if (old) alias else nameIn(wrapped), null) as? SecretKey ?: throw IllegalStateException("the Keystore key is gone")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, wrapped, at, IV_LEN))
        return cipher.doFinal(wrapped, at + IV_LEN, wrapped.size - at - IV_LEN)
    }

    override fun isOld(wrapped: ByteArray): Boolean = starts(wrapped, OLD_MAGIC)

    override fun isBusy(error: Throwable): Boolean = keystoreIsBusy(error)

    override fun drop(wrapped: ByteArray) {
        if (starts(wrapped, MAGIC)) store().deleteEntry(nameIn(wrapped))
    }

    private fun nameIn(wrapped: ByteArray) = alias + "_" + String(wrapped, MAGIC.size, NAME_LEN, Charsets.US_ASCII)

    private fun store() = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private fun make(name: String): SecretKey {
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        gen.init(
            KeyGenParameterSpec.Builder(name, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun starts(bytes: ByteArray, magic: ByteArray) = bytes.size >= magic.size && magic.indices.all { bytes[it] == magic[it] }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        val OLD_MAGIC = "VAULTCTRL-KEY1".toByteArray(Charsets.US_ASCII)
        val MAGIC = "VAULTCTRL-KEY2".toByteArray(Charsets.US_ASCII)
        const val NAME_LEN = 12
        const val IV_LEN = 12
    }
}
