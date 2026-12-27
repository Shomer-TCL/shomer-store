package com.shomer.store.core

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import com.android.apksig.ApkVerifier
import java.io.File

/**
 * Every APK, from the releases or from a local file, passes the same checks before install:
 * a valid signature by exactly one signer whose certificate is the allowed one, the expected
 * package (for releases), and a newer versionCode than what is installed (no downgrades, no
 * reinstall of the same version). The package name itself is not limited: the key decides.
 */
object Verifier {

    class Rejected(message: String) : Exception(message)

    data class Checked(val packageName: String, val versionName: String, val versionCode: Long, val label: String)

    fun check(context: Context, apk: File, expectedPackage: String? = null, expectedSha256: String? = null,
              actualSha256: String? = null): Checked {
        if (expectedSha256 != null && actualSha256 != null && !expectedSha256.equals(actualSha256, true)) {
            throw Rejected("Download does not match the index (SHA-256 differs)")
        }

        val result = try {
            ApkVerifier.Builder(apk).build().verify()
        } catch (e: Exception) {
            throw Rejected("Not a valid APK: ${e.message}")
        }
        if (!result.isVerified) {
            val why = result.errors.firstOrNull()?.toString() ?: "signature check failed"
            throw Rejected("Signature not valid: $why")
        }
        val certs = result.signerCertificates
        if (certs.size != 1) throw Rejected("APK must have exactly one signer (has ${certs.size})")
        val cert = Config.sha256Hex(certs[0].encoded)
        if (cert != Config.allowedCert(context)) throw Rejected("Signed with a key that is not allowed")
        // A rotated (v3 lineage) key would let a second key count as ours; refuse rotation outright.
        val lineage = result.signingCertificateLineage
        if (lineage != null && lineage.size() > 1) throw Rejected("Key rotation is not allowed")

        val pm = context.packageManager
        val info: PackageInfo = pm.getPackageArchiveInfo(apk.path, 0)
            ?: throw Rejected("Could not read the APK's package")
        val pkg = info.packageName
        if (expectedPackage != null && pkg != expectedPackage) {
            throw Rejected("APK is $pkg, but the release is for $expectedPackage")
        }
        val code = info.longVersionCode
        val installed = installedVersionCode(context, pkg)
        if (installed != null) {
            if (code < installed) throw Rejected("Downgrade refused ($code is older than installed $installed)")
            if (code == installed) throw Rejected("This version is already installed")
            if (SystemUpdate.isSystemApp(context, pkg) && !installedAllowed(context, pkg)) {
                throw Rejected("The one on the phone has another key, so this can't replace it")
            }
        }
        info.applicationInfo?.let { ai ->
            ai.sourceDir = apk.path
            ai.publicSourceDir = apk.path
        }
        val label = info.applicationInfo?.loadLabel(pm)?.toString() ?: pkg
        return Checked(pkg, info.versionName ?: "", code, label)
    }

    fun installedVersionCode(context: Context, pkg: String): Long? = installedInfo(context, pkg)?.longVersionCode

    /** PackageInfo of an installed package, hidden ones included (they still count as installed). */
    fun installedInfo(context: Context, pkg: String): PackageInfo? = try {
        val pi = context.packageManager.getPackageInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES)
        val flags = pi.applicationInfo?.flags ?: 0
        if (flags and android.content.pm.ApplicationInfo.FLAG_INSTALLED != 0) pi else null
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    /** True when an installed package passes the store's rule (signed with the allowed cert). */
    fun installedAllowed(context: Context, pkg: String): Boolean =
        context.packageManager.hasSigningCertificate(pkg, Config.allowedCertBytes(context), PackageManager.CERT_INPUT_SHA256)
}
