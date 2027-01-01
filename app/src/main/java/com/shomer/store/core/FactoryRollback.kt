package com.shomer.store.core

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.telephony.TelephonyManager
import com.android.apksig.ApkVerifier
import java.io.File
import java.security.MessageDigest

/**
 * A normal user-build Store cannot request direct arbitrary version downgrades.
 * PackageInstaller's system-update removal restores only the factory package.
 * Never uninstall and then reinstall an intermediate release.
 */
internal object FactoryRollback {
    private const val MATCH_FACTORY_ONLY = 0x00200000
    private const val DIAG = "com.android.phone"
    private const val DIAG_NAME = "v11.0.0.0.VMDIAG"
    private const val DIAG_CODE = 2205302L
    private const val DIAG_SHA = "92af8c14a3bc389fbe07d85aad28d7723d2d74a732e20f946a178604af978173"
    private const val CORE_SHA = "a28e7ec62a46c32a8aef886bfc50c9a43c54342bea9e1e57f3d0eeb9c0e0bbbf"
    data class Choice(val pkg: String, val current: Long, val currentName: String,
                      val factory: Long, val factoryName: String, val historical: Boolean, val currentSha256: String)

    private fun historical(pkg: String, code: Long, name: String) =
        pkg == DIAG && code == DIAG_CODE && name == DIAG_NAME

    private fun factory(c: Context, pkg: String) = runCatching {
        c.packageManager.getPackageInfo(pkg, MATCH_FACTORY_ONLY or PackageManager.MATCH_UNINSTALLED_PACKAGES)
    }.getOrNull()

    private fun candidate(c: Context, pkg: String, apps: AppReleases?): Choice? {
        if (pkg == c.packageName || pkg == "android" || Parental.isOn(c) || Parental.isBlocked(c, pkg) ||
            SystemUpdate.waiting(c,pkg) != null || !Policy(c).isDeviceOwner) return null
        val current = Verifier.installedInfo(c, pkg) ?: return null
        val ai = current.applicationInfo ?: return null
        val mask = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
        if (ai.flags and mask != mask || !Verifier.installedAllowed(c,pkg)) return null
        val base = factory(c,pkg) ?: return null
        val original = base.applicationInfo ?: return null
        if (original.flags and ApplicationInfo.FLAG_SYSTEM == 0 ||
            original.sourceDir == ai.sourceDir || base.longVersionCode >= current.longVersionCode ||
            original.sourceDir.isNullOrEmpty() || !original.sourceDir.startsWith("/") ||
            original.sourceDir.startsWith("/data/")) return null
        val previousName = base.versionName ?: return null
        val currentName = current.versionName ?: return null
        val special = historical(pkg,current.longVersionCode,currentName)
        val list = apps?.releases.orEmpty().toMutableList()
        if (special && list.none { it.versionName == currentName })
            list += Release(pkg, currentName, DIAG_CODE, false, "", DIAG_SHA, 0, "$pkg-$currentName", pkg, removable = true)
        if (list.isEmpty()) return null
        if (!VersionPolicy.meetsRemembered(c,pkg,previousName,base.longVersionCode) ||
            !VersionPolicy.factoryRollbackAllowed(AppReleases(pkg,list),currentName,current.longVersionCode,previousName,base.longVersionCode)) return null
        if (special && base.longVersionCode != 2205301L) return null
        val currentRelease = list.singleOrNull { it.versionName == currentName && (it.versionCode == null || it.versionCode == current.longVersionCode) } ?: return null
        val releaseDigest = currentRelease.sha256?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{64}")) } ?: return null
        if (special && releaseDigest != DIAG_SHA) return null
        return Choice(pkg,current.longVersionCode,currentName,base.longVersionCode,previousName,special,releaseDigest)
    }

    fun option(c: Context, pkg: String, apps: AppReleases?): Choice? =
        runCatching { candidate(c,pkg,apps) }.getOrNull()

    fun unavailableReason(c: Context, pkg: String, apps: AppReleases?): String? {
        val current = Verifier.installedInfo(c,pkg) ?: return null
        val flags = current.applicationInfo?.flags ?: 0
        if (flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0) return null
        val marked = apps?.releases?.any { it.versionName == current.versionName && it.removable } == true ||
            historical(pkg,current.longVersionCode,current.versionName ?: "")
        if (!marked) return null
        return if (option(c,pkg,apps) != null) null else "This phone can only restore its built-in version; a protected update, pending operation or device policy prevents that."
    }

    private fun digest(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64*1024)
            while (true) { val n=input.read(buf); if (n<0) break; md.update(buf,0,n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
    private fun signedFactory(c: Context, pkg: String, path: String, code: Long, name: String): Boolean {
        val result = ApkVerifier.Builder(File(path)).build().verify()
        val info = c.packageManager.getPackageArchiveInfo(path,0) ?: return false
        return info.packageName == pkg && info.longVersionCode == code && info.versionName == name && result.isVerified && result.signerCertificates.size == 1 &&
            Config.sha256Hex(result.signerCertificates.single().encoded) == Config.allowedCert(c) &&
            (result.signingCertificateLineage?.size() ?: 1) <= 1
    }

    /** Explicit owner-confirmed operation only, re-check the precise versions and fresh catalog. */
    fun remove(c: Context, choice: Choice): Installer.Outcome = Updater.serialized {
        fun failed(s: String) = Installer.Outcome(false,s)
        if (InstallWork.snapshot().isNotEmpty() || SystemUpdate.all(c).isNotEmpty() ||
            c.packageManager.packageInstaller.mySessions.any { it.isCommitted }) return@serialized failed("Wait for the queued installs and system updates to finish")
        val calls = c.getSystemService(TelephonyManager::class.java) ?: return@serialized failed("Call status unavailable")
        if (calls.callState != TelephonyManager.CALL_STATE_IDLE) return@serialized failed("End the call first")
        val all = Releases.fetch(fresh = true)
        VersionPolicy.remember(c,all)
        val apps = all.firstOrNull { it.packageName == choice.pkg }
        if (candidate(c,choice.pkg,apps) != choice) return@serialized failed("This removal is no longer eligible")
        val installed = Verifier.installedInfo(c,choice.pkg) ?: return@serialized failed("App no longer installed")
        val base = factory(c,choice.pkg) ?: return@serialized failed("Built-in copy unavailable")
        val path = base.applicationInfo?.sourceDir ?: return@serialized failed("Built-in copy unavailable")
        if (!signedFactory(c,choice.pkg,path,choice.factory,choice.factoryName)) return@serialized failed("Built-in copy could not be verified")
        if (digest(File(installed.applicationInfo!!.sourceDir)) != choice.currentSha256)
            return@serialized failed("The installed update does not match the removable release")
        if (choice.historical && digest(File(path)) != CORE_SHA)
            return@serialized failed("The original phone service does not match the verified built-in version")
        val policy = Policy(c)
        val dpm = c.getSystemService(DevicePolicyManager::class.java)
        val locked = dpm.isUninstallBlocked(policy.admin, choice.pkg)
        if (candidate(c,choice.pkg,apps) != choice || calls.callState != TelephonyManager.CALL_STATE_IDLE)
            return@serialized failed("This removal is no longer eligible")
        val outcome = try {
            if (locked) dpm.setUninstallBlocked(policy.admin,choice.pkg,false)
            Installer.uninstallExact(c,choice.pkg,choice.current)
        } finally {
            if (locked) dpm.setUninstallBlocked(policy.admin,choice.pkg,true)
        }
        if (!outcome.ok) return@serialized outcome
        val now = Verifier.installedInfo(c,choice.pkg)
        if (now == null || now.longVersionCode != choice.factory || (now.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM == 0 ||
            (now.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0)
            return@serialized failed("Android did not confirm the built-in version")
        Installer.Outcome(true,"Built-in version restored",restart = true)
    }
}
