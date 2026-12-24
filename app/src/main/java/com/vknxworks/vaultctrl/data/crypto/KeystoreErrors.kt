package com.vknxworks.vaultctrl.data.crypto

import android.security.KeyStoreException

/**
 * Whether [error] says the phone's secure storage is busy or can't be reached right now, so that trying again can help.
 * Android's own [KeyStoreException.isTransientFailure] doesn't count "too many operations" and "not yet available".
 */
fun keystoreIsBusy(error: Throwable): Boolean =
    generateSequence(error) { it.cause }.take(8).filterIsInstance<KeyStoreException>()
        .any { it.isTransientFailure || isBusyCode(it.message) }

/** The secure hardware's own number is only in the message: "... (internal Keystore code: -31 message: ...)". */
internal fun isBusyCode(message: String?): Boolean =
    message?.let { CODE.find(it)?.groupValues?.get(1)?.toIntOrNull() } in BUSY

private val CODE = Regex("""internal Keystore code: (-?\d+)""")

// INVALID_OPERATION_HANDLE, TOO_MANY_OPERATIONS, SECURE_HW_BUSY, SECURE_HW_COMMUNICATION_FAILED, HARDWARE_NOT_YET_AVAILABLE.
private val BUSY = setOf(-28, -31, -48, -49, -85)
