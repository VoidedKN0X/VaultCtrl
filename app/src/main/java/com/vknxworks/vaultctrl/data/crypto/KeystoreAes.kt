package com.vknxworks.vaultctrl.data.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM keys that live in the Android Keystore and can't be exported. New keys are made in the phone's ordinary
 * secure hardware, not in the separate security chip (StrongBox): keys there can stop working after a system update.
 * The key handle is looked up once and kept in memory (the key itself never leaves
 * the Keystore), so the Keystore isn't opened again every time it's used.
 */
object KeystoreAes {
    private const val PROVIDER = "AndroidKeyStore"
    const val TRANSFORMATION = "AES/GCM/NoPadding"

    private val handles = ConcurrentHashMap<String, SecretKey>()

    /** The key called [alias], made the first time it's needed. */
    fun key(alias: String): SecretKey = handles[alias] ?: synchronized(this) {
        handles[alias] ?: loadOrCreate(alias).also { handles[alias] = it }
    }

    /**
     * The key called [alias] only if it already exists; never makes one. For decrypting: a key that's gone
     * must show as "no key", not be quietly replaced by a new one that can't open anything.
     */
    fun existing(alias: String): SecretKey? = handles[alias] ?: synchronized(this) {
        handles[alias] ?: (KeyStore.getInstance(PROVIDER).apply { load(null) }.getKey(alias, null) as? SecretKey)
            ?.also { handles[alias] = it }
    }

    /** Deletes the key called [alias] (and the handle kept for it). */
    fun delete(alias: String) = synchronized(this) {
        handles.remove(alias)
        runCatching { KeyStore.getInstance(PROVIDER).apply { load(null) }.deleteEntry(alias) }
    }

    private fun loadOrCreate(alias: String): SecretKey {
        val ks = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        return generate(alias)
    }

    private fun generate(alias: String): SecretKey {
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }
}
