package com.shomer.store.core

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executors

/**
 * Removes any app that is not allowed: every non-system package other than the store must be
 * signed with the allowed certificate. Runs on PACKAGE_ADDED/REPLACED and every
 * 10 minutes. A failing app is force-stopped and uninstalled; if the uninstall is refused it is
 * hidden and disabled instead. The sweep also puts the core apps back (unhidden, enabled, locked).
 */
object Guard {
    private const val TAG = "ShomerGuard"
    const val SWEEP_MS = 10 * 60 * 1000L
    private val worker = Executors.newSingleThreadExecutor()

    fun checkAsync(context: Context, pkg: String) {
        val app = context.applicationContext
        worker.execute { runCatching { check(app, pkg) }.onFailure { Log.w(TAG, "check $pkg", it) } }
    }

    fun sweepAsync(context: Context) {
        val app = context.applicationContext
        worker.execute { runCatching { sweep(app) }.onFailure { Log.w(TAG, "sweep", it) } }
    }

    fun sweep(context: Context) {
        runCatching { DevMode.reconcile(context) }
            .onFailure { Log.w(TAG, "developer-session reconciliation", it) }
        val pm = context.packageManager
        for (p in pm.getInstalledPackages(0)) {
            check(context, p.packageName)
        }
    }

    /** Returns true when the package is allowed (or not ours to judge). */
    fun check(context: Context, pkg: String): Boolean {
        if (pkg == context.packageName) return true
        val pm = context.packageManager
        val ai = try { pm.getApplicationInfo(pkg, 0) } catch (e: PackageManager.NameNotFoundException) { return true }
        // Preinstalled system apps (including updated ones) belong to the ROM.
        if (ai.flags and ApplicationInfo.FLAG_SYSTEM != 0) return true
        if (Verifier.installedAllowed(context, pkg)) return true
        Log.w(TAG, "removing $pkg: not signed with the allowed key")
        remove(context, pkg)
        return false
    }

    private fun remove(context: Context, pkg: String) {
        val policy = Policy(context)
        policy.forceStop(pkg)
        val out = Installer.uninstall(context, pkg)
        if (out.ok) return
        Log.w(TAG, "uninstall $pkg refused: ${out.message}; hiding and disabling it")
        policy.setHidden(pkg, true)
        policy.setEnabled(pkg, false)
    }

    /**
     * Arms the next sweep (inexact, also while idle). Each sweep arms the next one. The alarm does not wake
     * the phone: a sweep due while it sleeps runs when it next wakes, and installs are caught by PACKAGE_ADDED.
     */
    fun schedule(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            context, 7, Intent(context, SweepReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + SWEEP_MS, pi)
    }
}
