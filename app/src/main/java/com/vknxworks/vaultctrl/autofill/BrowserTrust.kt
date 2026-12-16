package com.vknxworks.vaultctrl.autofill

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.vknxworks.vaultctrl.data.bw.UriMatch
import java.security.MessageDigest

/**
 * Who really asks for a website's login: Android tells the autofill service the app's package name, and a
 * sideloaded app can carry a browser's name when that browser isn't installed. So the app's signing certificate is
 * read from the system and compared ([UriMatch.browser]) before its claimed website is believed.
 */
object BrowserTrust {
    /** The app's current signing certificates (SHA-256, lower-case hex) and whether it came with the phone. */
    fun identity(context: Context, packageName: String): Pair<Set<String>, Boolean> = try {
        val info = context.packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val signing = info.signingInfo
        val certs = when {
            signing == null -> emptyArray()
            // Several signers: all of them sign the APK. One signer: the newest certificate of its history.
            signing.hasMultipleSigners() -> signing.apkContentsSigners
            else -> signing.apkContentsSigners ?: signing.signingCertificateHistory
        }.orEmpty().map { sha256(it.toByteArray()) }.toSet()
        val flags = info.applicationInfo?.flags ?: 0
        certs to (flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0)
    } catch (e: Exception) {
        emptySet<String>() to false
    }

    fun verdict(context: Context, packageName: String, confirmed: Map<String, String>): UriMatch.Browser {
        if (packageName !in UriMatch.TRUSTED_BROWSERS) return UriMatch.Browser.NO
        val (certs, system) = identity(context, packageName)
        return UriMatch.browser(packageName, certs, system, confirmed[packageName])
    }

    private fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}
