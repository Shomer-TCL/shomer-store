package com.shomer.store.core

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Silent install and uninstall through PackageInstaller (the store holds INSTALL_PACKAGES and
 * DELETE_PACKAGES as a priv-app, or installs as device owner). The install restrictions that
 * block every other installer are lifted only while one of the store's own sessions runs.
 * Call from a background thread.
 */
object Installer {

    /** [restart]: it is prepared and goes in with a restart from the Store ([SystemUpdate]). */
    data class Outcome(val ok: Boolean, val message: String, val restart: Boolean = false)

    private class Waiter { val latch = CountDownLatch(1); @Volatile var outcome = Outcome(false, "No answer") }

    private val waiters = ConcurrentHashMap<Int, Waiter>()
    // Allocate per request, not per package: simultaneous removals must never share a callback.
    private val nextRemovalId = AtomicInteger(0x40000000)
    private val restrictionLock = Any()
    private var openSessions = 0

    const val ACTION_RESULT = "com.shomer.store.SESSION_RESULT"
    const val EXTRA_ID = "id"

    /** Called by [SessionResultReceiver]. */
    fun deliver(id: Int, status: Int, message: String?) {
        val ok = status == PackageInstaller.STATUS_SUCCESS
        val text = if (ok) "Done" else (message ?: "Failed (status $status)")
        waiters[id]?.let { it.outcome = Outcome(ok, text); it.latch.countDown() }
    }

    /** Opens a window in which installs are allowed; always paired with [closeWindow]. */
    private fun openWindow(context: Context) = synchronized(restrictionLock) {
        if (openSessions++ == 0) Policy(context).setInstallsBlocked(false)
    }

    private fun closeWindow(context: Context) = synchronized(restrictionLock) {
        if (--openSessions == 0 && !DevMode.isOn(context)) Policy(context).setInstallsBlocked(true)
    }

    /** Installs an APK that has already passed [Verifier.check]. */
    fun install(context: Context, apk: File, packageName: String): Outcome {
        val installer = context.packageManager.packageInstaller
        val until = SystemClock.elapsedRealtime() + 5000
        while (installer.mySessions.any { it.isCommitted }) {
            if (SystemClock.elapsedRealtime() >= until) throw IllegalStateException("An earlier install is still finishing")
            Thread.sleep(150)
        }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(packageName)
            setSize(apk.length())
            setInstallReason(android.content.pm.PackageManager.INSTALL_REASON_USER)
        }
        val asked = SystemClock.uptimeMillis()
        openWindow(context)
        val opened = SystemClock.uptimeMillis()
        var open = true
        fun shut() { if (open) { open = false; closeWindow(context) } }
        var sessionId = -1
        try {
            sessionId = installer.createSession(params)
            // Android looks at the restriction when a session is made, not when it is committed. The Store's own
            // update ends this process, so the lock is back before that and never waits for the next start.
            if (packageName == context.packageName) {
                val made = SystemClock.uptimeMillis()
                shut()
                Log.i("ShomerStore", "own update: lock off took ${opened - asked} ms, session ${made - opened} ms, lock on ${SystemClock.uptimeMillis() - made} ms")
            }
            val waiter = Waiter().also { waiters[sessionId] = it }
            installer.openSession(sessionId).use { session ->
                apk.inputStream().use { input ->
                    session.openWrite("base.apk", 0, apk.length()).use { out ->
                        input.copyTo(out, 64 * 1024)
                        session.fsync(out)
                    }
                }
                session.commit(resultSender(context, sessionId))
            }
            if (!waiter.latch.await(5, TimeUnit.MINUTES)) return Outcome(false, "Install timed out")
            return waiter.outcome
        } catch (e: Exception) {
            Log.w("ShomerStore", "install $packageName", e)
            if (sessionId >= 0) runCatching { installer.abandonSession(sessionId) }
            return Outcome(false, e.message ?: e.javaClass.simpleName)
        } finally {
            if (sessionId >= 0) waiters.remove(sessionId)
            shut()
        }
    }

    // ---- system apps that always run: see SystemUpdate ----

    /** PackageManager.INSTALL_STAGED. Android 11 refuses to update a persistent app without it. */
    private const val INSTALL_STAGED = 0x00200000

    /** A complete session that is not started. Android asks for the install restriction only when it is made. */
    fun stage(context: Context, apk: File, packageName: String): Int {
        val installer = context.packageManager.packageInstaller
        val until = SystemClock.elapsedRealtime() + 5000
        while (installer.mySessions.any { it.isCommitted }) {
            if (SystemClock.elapsedRealtime() >= until) throw IllegalStateException("An earlier install is still finishing")
            Thread.sleep(150)
        }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(packageName)
            setSize(apk.length())
            setInstallReason(android.content.pm.PackageManager.INSTALL_REASON_USER)
        }
        val flags = PackageInstaller.SessionParams::class.java.getField("installFlags")
        flags.setInt(params, flags.getInt(params) or INSTALL_STAGED)
        openWindow(context)
        val id = try { installer.createSession(params) } finally { closeWindow(context) }
        try {
            installer.openSession(id).use { session ->
                apk.inputStream().use { input ->
                    session.openWrite("base.apk", 0, apk.length()).use { out ->
                        input.copyTo(out, 64 * 1024)
                        session.fsync(out)
                    }
                }
            }
        } catch (e: Exception) {
            abandon(context, id)
            throw e
        }
        return id
    }

    /** Starts a session made by [stage]. Null when Android has not answered in [waitMs]. */
    fun commit(context: Context, id: Int, waitMs: Long): Outcome? {
        val waiter = Waiter().also { waiters[id] = it }
        return try {
            context.packageManager.packageInstaller.openSession(id).use { it.commit(resultSender(context, id)) }
            if (waiter.latch.await(waitMs, TimeUnit.MILLISECONDS)) waiter.outcome else null
        } catch (e: Exception) {
            Log.w("ShomerStore", "commit $id", e)
            Outcome(false, e.message ?: e.javaClass.simpleName)
        } finally {
            waiters.remove(id)
        }
    }

    /** Still there and not started. */
    fun isReady(context: Context, id: Int): Boolean =
        context.packageManager.packageInstaller.getSessionInfo(id)?.isCommitted == false

    fun abandon(context: Context, id: Int) {
        val installer = context.packageManager.packageInstaller
        if (installer.getSessionInfo(id) != null) runCatching { installer.abandonSession(id) }
    }

    fun uninstall(context: Context, packageName: String): Outcome = uninstallInternal(context,packageName,null)
    internal fun uninstallExact(context: Context, packageName: String, version: Long): Outcome =
        uninstallInternal(context,packageName,version)
    private fun uninstallInternal(context: Context, packageName: String, version: Long?): Outcome {
        val waiter = Waiter()
        var id: Int
        do {
            id = nextRemovalId.getAndUpdate { if (it == Int.MAX_VALUE) 0x40000000 else it + 1 }
        } while (waiters.putIfAbsent(id, waiter) != null)
        return try {
            val installer = context.packageManager.packageInstaller
            if (version == null) installer.uninstall(packageName,resultSender(context,id))
            else installer.uninstall(android.content.pm.VersionedPackage(packageName,version),resultSender(context,id))
            if (!waiter.latch.await(2, TimeUnit.MINUTES)) Outcome(false, "Uninstall timed out") else waiter.outcome
        } catch (e: Exception) {
            Outcome(false, e.message ?: e.javaClass.simpleName)
        } finally {
            waiters.remove(id, waiter)
        }
    }

    private fun resultSender(context: Context, id: Int) =
        PendingIntent.getBroadcast(
            context, id,
            Intent(ACTION_RESULT).setClass(context, SessionResultReceiver::class.java).putExtra(EXTRA_ID, id),
            PendingIntent.FLAG_UPDATE_CURRENT, // mutable by default below API 31: the installer adds the result extras
        ).intentSender
}
