package com.vknxworks.vaultctrl.data.crypto

/** Opens [sealed] with the data key, or with one from before a new start ([DataKeyStore.older]). Null: none of them does. */
fun DataKeyStore.openSealed(sealed: ByteArray): ByteArray? {
    get(create = false)?.let { key -> runCatching { SealedFile.open(key, sealed) }.onSuccess { return it } }
    older().forEach { key -> runCatching { SealedFile.open(key, sealed) }.onSuccess { return it } }
    return null
}

