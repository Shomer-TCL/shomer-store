package com.shomer.store.core

import android.content.Context
import android.content.pm.PackageManager
import com.shomer.store.BuildConfig
import java.security.MessageDigest

/** Build-time settings and the certificate every installable app must carry. */
object Config {
    val releasesRepo: String get() = BuildConfig.RELEASES_REPO
    val indexPubKey: String get() = BuildConfig.INDEX_PUBKEY.trim()
    val useIndex: Boolean get() = indexPubKey.isNotEmpty()

    private val ours: Set<String> by lazy {
        BuildConfig.PROTECTED_PACKAGES.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    /** Which of our own apps parental controls hold back right now (set when the Store starts). */
    @Volatile var heldBack: () -> Set<String> = { emptySet() }

    /**
     * The apps every sweep brings back (unhidden, enabled, no force stop). Our own apps, without the ones a parent
     * has blocked: Android refuses to hide an app on this list, and a sweep would show it again.
     */
    val protectedPackages: Set<String> get() = ours - heldBack()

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

    /** One of our own, blocked or not: nobody is offered Uninstall, Disable, Force stop or Clear data for it. */
    fun isProtected(pkg: String, self: String): Boolean = pkg == self || pkg in ours

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}
