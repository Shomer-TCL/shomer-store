package com.shomer.store.core

import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.UserManager
import android.util.Log

/**
 * Device-owner powers, with the privileged-permission route as fallback when the store
 * is not (yet) device owner. Every call is wrapped so one refused call never stops the rest.
 */
class Policy(private val context: Context) {

    private val dpm = context.getSystemService(DevicePolicyManager::class.java)
    private val pm = context.packageManager
    val admin = ComponentName(context, AdminReceiver::class.java)

    val isDeviceOwner: Boolean get() = dpm.isDeviceOwnerApp(context.packageName)

    /** Restrictions that block every install except the store's own sessions. */
    private val installRestrictions = listOf(
        UserManager.DISALLOW_INSTALL_APPS,
        UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
        UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY,
    )

    fun setInstallsBlocked(blocked: Boolean): Boolean {
        if (!isDeviceOwner) return false
        // Attempt every restriction, even if an earlier write was refused.
        return writeOrder(installRestrictions, blocked).map { restrict(it, blocked) }.all { it }
    }

    fun setDebuggingBlocked(blocked: Boolean): Boolean {
        if (!isDeviceOwner) return false
        val restrictionOk = restrict(UserManager.DISALLOW_DEBUGGING_FEATURES, blocked)
        val adbOk = safe(if (blocked) "adb off" else "adb on") {
            dpm.setGlobalSetting(admin, android.provider.Settings.Global.ADB_ENABLED, if (blocked) "0" else "1")
        }
        return restrictionOk && adbOk
    }

    private fun restrict(key: String, on: Boolean) = safe("restriction $key=$on") {
        if (on) dpm.addUserRestriction(admin, key) else dpm.clearUserRestriction(admin, key)
    }

    /** Lock the store and the core apps against uninstall, disable and force stop. */
    fun protectCore() {
        if (!isDeviceOwner) return
        val list = (Config.protectedPackages + context.packageName).filter { installed(it) }
        for (p in list) safe("uninstall block $p") { dpm.setUninstallBlocked(admin, p, true) }
        safe("user control") { dpm.setUserControlDisabledPackages(admin, list) }
        for (p in list) {
            safe("unhide $p") { if (dpm.isApplicationHidden(admin, p)) dpm.setApplicationHidden(admin, p, false) }
            safe("enable $p") {
                val s = pm.getApplicationEnabledSetting(p)
                if (s == PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
                    s == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                ) pm.setApplicationEnabledSetting(p, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, 0)
            }
        }
    }

    /** Apply the normal locked state (used at start, on boot and when dev mode ends). */
    fun applyLockedState(devMode: Boolean): Boolean {
        if (!isDeviceOwner) return false
        val installsOk = setInstallsBlocked(!devMode)
        val debuggingOk = setDebuggingBlocked(!devMode)
        protectCore()
        return installsOk && debuggingOk
    }

    fun installed(pkg: String): Boolean = try {
        pm.getPackageInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES); true
    } catch (e: PackageManager.NameNotFoundException) { false }

    // ---- per-app actions -------------------------------------------------------------

    fun isHidden(pkg: String): Boolean = isDeviceOwner && runCatching { dpm.isApplicationHidden(admin, pkg) }.getOrDefault(false)

    fun setHidden(pkg: String, hidden: Boolean): Boolean {
        if (!isDeviceOwner) return false
        return runCatching { dpm.setApplicationHidden(admin, pkg, hidden) }.getOrDefault(false)
    }

    fun isEnabled(pkg: String): Boolean = runCatching {
        val s = pm.getApplicationEnabledSetting(pkg)
        s == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT || s == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    }.getOrDefault(true)

    fun setEnabled(pkg: String, enabled: Boolean): Boolean = runCatching {
        pm.setApplicationEnabledSetting(
            pkg,
            if (enabled) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
            0,
        )
        true
    }.getOrElse { Log.w(TAG, "enable $pkg=$enabled", it); false }

    fun forceStop(pkg: String): Boolean = runCatching {
        val am = context.getSystemService(ActivityManager::class.java)
        ActivityManager::class.java.getMethod("forceStopPackage", String::class.java).invoke(am, pkg)
        true
    }.getOrElse { Log.w(TAG, "forceStop $pkg", it); false }

    enum class ClearDataResult { CLEARED, REQUESTED, FAILED }

    /** Reports completion when Android supplies it, otherwise only request submission. */
    fun clearData(pkg: String, done: (ClearDataResult) -> Unit) {
        if (isDeviceOwner && android.os.Build.VERSION.SDK_INT >= 28) {
            val ok = runCatching {
                dpm.clearApplicationUserData(admin, pkg, context.mainExecutor) { _, success ->
                    done(if (success) ClearDataResult.CLEARED else ClearDataResult.FAILED)
                }
            }.isSuccess
            if (ok) return
        }
        // Fallback: hidden PackageManager.clearApplicationUserData(String, IPackageDataObserver) with no observer.
        done(runCatching {
            val m = pm.javaClass.getMethod("clearApplicationUserData", String::class.java,
                Class.forName("android.content.pm.IPackageDataObserver"))
            if (m.invoke(pm, pkg, null) == false) ClearDataResult.FAILED else ClearDataResult.REQUESTED
        }.getOrElse { Log.w(TAG, "clearData $pkg", it); ClearDataResult.FAILED })
    }

    /** Returns whether the request was submitted; this API call has no completion observer. */
    fun clearCache(pkg: String): Boolean = runCatching {
        val m = pm.javaClass.getMethod("deleteApplicationCacheFiles", String::class.java,
            Class.forName("android.content.pm.IPackageDataObserver"))
        m.invoke(pm, pkg, null) != false
    }.getOrElse { Log.w(TAG, "clearCache $pkg", it); false }

    /** Grants or revokes a runtime permission; returns true on success. */
    fun setPermission(pkg: String, perm: String, grant: Boolean): Boolean {
        if (isDeviceOwner) {
            val state = if (grant) DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED else DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED
            val ok = runCatching { dpm.setPermissionGrantState(admin, pkg, perm, state) }.getOrDefault(false)
            if (ok) {
                // Drop the policy lock again so the app (and later the user) may change it.
                runCatching { dpm.setPermissionGrantState(admin, pkg, perm, DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT) }
                return true
            }
        }
        return runCatching {
            val user = android.os.Process.myUserHandle()
            val name = if (grant) "grantRuntimePermission" else "revokeRuntimePermission"
            pm.javaClass.getMethod(name, String::class.java, String::class.java, android.os.UserHandle::class.java)
                .invoke(pm, pkg, perm, user)
            true
        }.getOrElse { Log.w(TAG, "permission $pkg $perm=$grant", it); false }
    }

    private inline fun safe(what: String, block: () -> Unit): Boolean = try {
        block()
        true
    } catch (e: Exception) {
        Log.w(TAG, "policy: $what failed", e)
        false
    }

    companion object {
        private const val TAG = "ShomerStore"

        /** The first one alone refuses every install: it goes on first and comes off last, so installs are open as briefly as can be. */
        internal fun writeOrder(restrictions: List<String>, blocked: Boolean) = if (blocked) restrictions else restrictions.asReversed()
    }
}
