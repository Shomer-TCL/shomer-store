package com.shomer.store.core

import android.content.Context
import android.content.pm.PackageManager
import com.shomer.store.BuildConfig
import java.security.MessageDigest

/** Build-time settings and the certificate every installable app must carry. */
object Config {
    const val PACKAGE_PREFIX = "com.shomer."

    val releasesRepo: String get() = BuildConfig.RELEASES_REPO
    val indexPubKey: String get() = BuildConfig.INDEX_PUBKEY.trim()
    val useIndex: Boolean get() = indexPubKey.isNotEmpty()

    val protectedPackages: Set<String> by lazy {
        BuildConfig.PROTECTED_PACKAGES.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    @Volatile private var certCache: String? = null

    /** Lower-case hex SHA-256 of the allowed signing certificate. */
    fun allowedCert(context: Context): String {
        certCache?.let { return it }
        val baked = BuildConfig.ALLOWED_CERT_SHA256.trim().lowercase().replace(":", "")
        val value = if (baked.isNotEmpty()) baked else ownCert(context)
        certCache = value
        return value
    }

    fun allowedCertBytes(context: Context): ByteArray = hexToBytes(allowedCert(context))

    /** SHA-256 of the store's own signing certificate. */
    fun ownCert(context: Context): String {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val signers = info.signingInfo!!.apkContentsSigners
        return sha256Hex(signers[0].toByteArray())
    }

    fun isProtected(pkg: String, self: String): Boolean = pkg == self || pkg in protectedPackages

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}
