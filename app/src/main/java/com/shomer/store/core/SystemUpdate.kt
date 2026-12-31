package com.shomer.store.core

import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.telephony.TelephonyManager
import android.util.Log
import android.widget.Toast
import com.shomer.store.MainActivity
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Updates of the system apps that always run (System UI). Such an app goes on running its old code after an update and
 * would get the new version's pictures and texts with it, so it is only put in right before a restart:
 *
 * 1. [prepare]: the checked APK is handed to Android as an install session that is complete but not started. It
 *    stays there over restarts, and it is written down here.
 * 2. [restartNow]: the session is started, and the phone restarts when Android says it is in. Only the Store's own
 *    restart does it. When the phone is turned off by its menu there is no time: Android checks a package with a
 *    broadcast of its own, and that one waits behind the one that says the phone goes down.
 * 3. [onStart]: the first start of the Store after that says how it went, and [watch] takes a version off again that
 *    keeps stopping. The ROM's own copy comes back then.
 *
 * Android's staged sessions are not used: Android makes a second session of them by itself while it starts, the
 * install lock refuses that one, and nothing catches the refusal: the phone would not start any more.
 */
internal object SystemUpdate {
    private const val TAG = "ShomerUpdater"
    private const val FILE = "system_updates"
    private const val WATCH_MS = 5 * 60 * 1000L

    /** [boot]: the phone's start number in which the session was started, 0 before that. */
    data class Waiting(val pkg: String, val label: String, val to: Long, val name: String, val session: Int,
                       val required: Boolean, val boot: Int = 0, val error: String? = null)

    /** A version that did not work: [hide] when it was taken off again, else it is only not forced any more. */
    data class Held(val to: Long, val name: String, val hide: Boolean) {
        fun matches(r: Release) = if (r.versionCode != null) r.versionCode == to else r.versionName == name
    }

    enum class End { WAITING, DONE, FAILED, GONE }

    /** [ready]: the session is still there and was not started. */
    fun end(w: Waiting, installed: Long, bootNow: Int, ready: Boolean): End = when {
        w.boot != 0 && w.boot == bootNow -> End.WAITING // put in already, the restart is still to come
        installed >= w.to -> End.DONE
        w.error != null -> End.FAILED
        ready -> End.WAITING
        w.boot != 0 -> End.FAILED
        else -> End.GONE // Android threw the prepared one away; it is offered again
    }

    fun line(label: String, name: String, end: End, why: String? = null): String =
        if (end == End.DONE) "$label $name is installed"
        else "$label $name was not installed" + (why?.let { ": $it" } ?: "")

    /** Three new processes within a minute: it doesn't stay up. */
    class Restarts(private val limit: Int = 3, private val within: Long = 60_000) {
        private var last = 0
        private val at = ArrayDeque<Long>()

        fun seen(pid: Int, now: Long): Boolean {
            if (pid == 0 || pid == last) return false
            if (last != 0) at += now
            last = pid
            while (at.isNotEmpty() && now - at.first() > within) at.removeFirst()
            return at.size >= limit
        }
    }

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun bootCount(c: Context) = Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, 0)

    fun isSystemApp(appFlags: Int): Boolean =
        appFlags and ApplicationInfo.FLAG_SYSTEM != 0 && appFlags and ApplicationInfo.FLAG_PERSISTENT != 0

    fun isSystemApp(c: Context, pkg: String): Boolean =
        pkg != c.packageName && isSystemApp(Verifier.installedInfo(c, pkg)?.applicationInfo?.flags ?: 0)

    /** A deliberately narrow exception: never remove the ROM copy or any other core package. */
    fun rollbackTarget(pkg: String, flags: Int): Boolean =
        (pkg == "com.android.webview" || pkg == "com.android.phone") &&
            flags and ApplicationInfo.FLAG_SYSTEM != 0 &&
            flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0 &&
            flags and ApplicationInfo.FLAG_INSTALLED != 0

    fun rollbackVersion(c: Context, pkg: String): Long? = runCatching {
        val pi = Verifier.installedInfo(c, pkg) ?: return null
        if (!rollbackTarget(pkg, pi.applicationInfo?.flags ?: 0) ||
            !Policy(c).isDeviceOwner || !Updater.manualInstallsAllowed(c) ||
            waiting(c, pkg) != null ||
            c.packageManager.packageInstaller.mySessions.any { it.appPackageName == pkg } ||
            Parental.isBlocked(c, pkg) ||
            !Verifier.installedAllowed(c, pkg)) return null
        pi.longVersionCode
    }.getOrNull()

    /** Called through Updater's per-package admission. Android performs the update removal.
     * Re-read eligibility and the exact version after confirmation and never remove a replacement.
     */
    @Synchronized
    fun rollback(c: Context, pkg: String, version: Long): Installer.Outcome {
        if (rollbackVersion(c, pkg) != version)
            return Installer.Outcome(false, "This update is no longer eligible. Refresh and try again.")
        if (c.getSystemService(TelephonyManager::class.java)?.callState != TelephonyManager.CALL_STATE_IDLE)
            return Installer.Outcome(false, "End the call first.")
        val dpm = c.getSystemService(DevicePolicyManager::class.java)
        val policy = Policy(c)
        val admin = policy.admin
        // Lift only the Store's own uninstall lock, just as the existing crash recovery does.
        // Android and every other administrator's restrictions stay in force.
        val blocked = dpm.isUninstallBlocked(admin, pkg)
        val out = try {
            if (blocked) dpm.setUninstallBlocked(admin, pkg, false)
            Installer.uninstallVersion(c, pkg, version)
        } finally {
            if (blocked) dpm.setUninstallBlocked(admin, pkg, true)
        }
        if (!out.ok) return out
        val after = Verifier.installedInfo(c, pkg)
        val flags = after?.applicationInfo?.flags ?: 0
        if (after == null || flags and ApplicationInfo.FLAG_SYSTEM == 0 ||
            flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0 || after.longVersionCode >= version)
            return Installer.Outcome(false, "Could not verify the ROM version. Refresh and check the installed version.")
        prefs(c).edit().remove("watch:$pkg").commit()
        notice(c, "ROM version restored.", restart = true)
        return Installer.Outcome(true, "ROM version restored. Restart to finish.", restart = true)
    }

    // ---- what is written down -----------------------------------------------------------------

    fun all(c: Context): List<Waiting> = prefs(c).all.keys.filter { it.startsWith("w:") }.sorted().mapNotNull { waiting(c, it.drop(2)) }

    fun waiting(c: Context, pkg: String): Waiting? = read(c, "w:$pkg", pkg)

    private fun read(c: Context, key: String, pkg: String): Waiting? = runCatching {
        val o = JSONObject(prefs(c).getString(key, null) ?: return null)
        Waiting(pkg, o.getString("label"), o.getLong("to"), o.getString("name"), o.getInt("session"), o.getBoolean("required"),
            o.getInt("boot"), if (o.has("error")) o.getString("error") else null)
    }.getOrNull()

    private fun write(c: Context, w: Waiting, key: String = "w:${w.pkg}") {
        val o = JSONObject().put("label", w.label).put("to", w.to).put("name", w.name).put("session", w.session)
            .put("required", w.required).put("boot", w.boot)
        w.error?.let { o.put("error", it) }
        check(prefs(c).edit().putString(key, o.toString()).commit()) { "Could not write down the update" }
    }

    private fun remove(c: Context, w: Waiting) {
        prefs(c).edit().remove("w:${w.pkg}").commit()
        Installer.abandon(c, w.session)
    }

    fun held(c: Context, pkg: String): Held? = runCatching {
        val o = JSONObject(prefs(c).getString("held:$pkg", null) ?: return null)
        Held(o.getLong("to"), o.getString("name"), o.getBoolean("hide"))
    }.getOrNull()

    private fun hold(c: Context, w: Waiting, hide: Boolean) {
        prefs(c).edit().putString("held:${w.pkg}",
            JSONObject().put("to", w.to).put("name", w.name).put("hide", hide).toString()).commit()
    }

    /** What the user has to be told when the Store is opened next. [restart]: with the question to restart. */
    data class Notice(val text: String?, val restart: Boolean)

    private fun notice(c: Context, text: String, restart: Boolean) {
        prefs(c).edit().putString("notice", text).putInt("noticeBoot", if (restart) bootCount(c) else 0).commit()
    }

    /** Once. The question for an update that was prepared is one too, until it was asked. */
    fun takeNotice(c: Context): Notice? {
        val p = prefs(c)
        val text = p.getString("notice", null)
        val restart = p.getInt("noticeBoot", 0).let { it != 0 && it == bootCount(c) }
        val ask = p.getBoolean("ask", false) && all(c).isNotEmpty()
        if (text == null && !ask) return null
        p.edit().remove("notice").remove("noticeBoot").remove("ask").apply()
        return Notice(if (text != null && restart) "$text Restart to finish." else text, restart || ask)
    }

    fun asked(c: Context) { prefs(c).edit().remove("ask").apply() }

    // ---- 1. prepare ---------------------------------------------------------------------------

    /** Hands an APK that has passed [Verifier.check] to Android, to go in with [restartNow]. */
    @Synchronized
    fun prepare(c: Context, apk: File, app: Verifier.Checked, required: Boolean): Installer.Outcome {
        val before = waiting(c, app.packageName)
        if (before != null && before.boot == bootCount(c)) return Installer.Outcome(false, "Restart the phone first")
        val session = try {
            Installer.stage(c, apk, app.packageName)
        } catch (e: Exception) {
            Log.w(TAG, "prepare ${app.packageName}", e)
            return Installer.Outcome(false, e.message ?: e.javaClass.simpleName)
        }
        try {
            write(c, Waiting(app.packageName, app.label, app.versionCode, app.versionName, session, required))
        } catch (e: Exception) {
            Installer.abandon(c, session)
            return Installer.Outcome(false, e.message ?: e.javaClass.simpleName)
        }
        before?.let { Installer.abandon(c, it.session) }
        prefs(c).edit().putBoolean("ask", true).putInt("askedBoot", bootCount(c)).commit()
        Log.i(TAG, "${app.packageName} ${app.versionName} waits for a restart")
        return Installer.Outcome(true, "Needs a restart", restart = true)
    }

    // ---- 2. put in ----------------------------------------------------------------------------

    /** Starts what is prepared. What Android refuses is written down with its reason. */
    @Synchronized
    private fun putIn(c: Context, until: Long) {
        for (w in all(c)) {
            if (w.boot != 0 || w.error != null) continue
            val left = until - SystemClock.elapsedRealtime()
            if (left <= 1000) return
            val started = w.copy(boot = bootCount(c))
            write(c, started)
            val out = Installer.commit(c, w.session, left)
            Log.i(TAG, "${w.pkg} ${w.name}: ${out?.message ?: "no answer yet"}")
            // Without an answer the next start looks at what is installed.
            if (out != null && !out.ok) write(c, w.copy(error = out.message))
        }
    }

    /** Null when the phone goes down now, or why not. */
    fun restartNow(c: Context): String? {
        val policy = Policy(c)
        // Asked before anything is put in: Android refuses a restart during a call.
        if (!policy.isDeviceOwner) return "The Store may not restart this phone, so this can't go in."
        if (c.getSystemService(TelephonyManager::class.java)?.callState ?: 0 != TelephonyManager.CALL_STATE_IDLE) return "End the call first."
        putIn(c, SystemClock.elapsedRealtime() + TimeUnit.MINUTES.toMillis(4))
        val (failed, rest) = all(c).partition { it.error != null }
        if (failed.isNotEmpty() && rest.isEmpty()) {
            failed.forEach { hold(c, it, hide = false); remove(c, it) }
            return failed.joinToString("\n") { line(it.label, it.name, End.FAILED, it.error) }
        }
        return try {
            c.getSystemService(DevicePolicyManager::class.java).reboot(policy.admin)
            null
        } catch (e: Exception) {
            Log.w(TAG, "restart", e)
            "Android did not restart the phone. Turn it off and on yourself."
        }
    }

    // ---- 3. after the restart -----------------------------------------------------------------

    /** First thing in a new process, after [SelfUpdate]. */
    fun onStart(c: Context) {
        for (w in all(c)) runCatching {
            val end = end(w, Verifier.installedVersionCode(c, w.pkg) ?: 0, bootCount(c), Installer.isReady(c, w.session))
            Log.i(TAG, "${w.pkg} ${w.name} after a start: $end")
            if (end == End.WAITING) return@runCatching
            if (end == End.DONE) write(c, w, "watch:${w.pkg}")
            remove(c, w)
            if (end == End.GONE) return@runCatching
            val line = line(w.label, w.name, end, w.error)
            if (end == End.FAILED) {
                hold(c, w, hide = false)
                notice(c, line, restart = false)
            }
            if (w.required) {
                val store = c.getSharedPreferences("store", Context.MODE_PRIVATE)
                store.edit().putString("lastForced", line).commit()
            }
            // This early nothing is on the screen yet.
            Handler(Looper.getMainLooper()).postDelayed({ Toast.makeText(c, line, Toast.LENGTH_LONG).show() }, 15_000)
        }.onFailure { Log.w(TAG, "after a start: ${w.pkg}", it) }
        // A required one nobody has put in yet: right after a start is the best moment to ask, once each time.
        if (all(c).any { it.required && it.boot == 0 } && prefs(c).getInt("askedBoot", 0) != bootCount(c)) {
            prefs(c).edit().putInt("askedBoot", bootCount(c)).putBoolean("ask", true).commit()
            Handler(Looper.getMainLooper()).postDelayed({
                c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }, 20_000)
        }
        // Written down until it is over: a version that keeps stopping can make Android restart in the middle of it.
        for (key in prefs(c).all.keys.filter { it.startsWith("watch:") }) {
            val w = read(c, key, key.removePrefix("watch:"))
            Thread {
                runCatching { if (w != null && Verifier.installedVersionCode(c, w.pkg) == w.to) watch(c, w) }
                    .onFailure { Log.w(TAG, "watch", it) }
                prefs(c).edit().remove(key).commit()
            }.start()
        }
    }

    /** A new version that keeps stopping goes off again. */
    private fun watch(c: Context, w: Waiting) {
        val name = Verifier.installedInfo(c, w.pkg)?.applicationInfo?.processName ?: return
        val am = c.getSystemService(ActivityManager::class.java)
        val restarts = Restarts()
        val end = SystemClock.elapsedRealtime() + WATCH_MS
        while (SystemClock.elapsedRealtime() < end) {
            val pid = am.runningAppProcesses.orEmpty().firstOrNull { it.processName == name }?.pid ?: 0
            if (restarts.seen(pid, SystemClock.elapsedRealtime())) return takeOff(c, w, name)
            if (closeCrashBox(c, am, name)) Log.w(TAG, "${w.pkg} ${w.name} stopped")
            Thread.sleep(400)
        }
        Log.i(TAG, "${w.pkg} ${w.name} stays up")
    }

    /**
     * Android's own box "keeps stopping". The stopped app starts again only when the box is closed, and the box lies on
     * top of the Store's question. After [takeOff] the phone still needs a restart to have its status bar back.
     */
    private fun closeCrashBox(c: Context, am: ActivityManager, name: String): Boolean {
        val stopped = am.processesInErrorState.orEmpty()
            .any { it.processName == name && it.condition == ActivityManager.ProcessErrorStateInfo.CRASHED }
        if (stopped) c.sendBroadcast(Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS))
        return stopped
    }

    @Synchronized
    private fun takeOff(c: Context, w: Waiting, name: String) {
        if (Verifier.installedVersionCode(c, w.pkg) != w.to) return
        Log.w(TAG, "${w.pkg} ${w.name} keeps stopping: taking it off")
        val flags = Verifier.installedInfo(c, w.pkg)?.applicationInfo?.flags ?: 0
        if (flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0) return // nothing under it to go back to
        hold(c, w, hide = true)
        val dpm = c.getSystemService(DevicePolicyManager::class.java)
        val admin = Policy(c).admin
        // The Store itself keeps its core apps from being uninstalled; that lock is off for this one moment.
        val blocked = runCatching { dpm.isUninstallBlocked(admin, w.pkg) }.getOrDefault(false)
        val out = try {
            if (blocked) dpm.setUninstallBlocked(admin, w.pkg, false)
            Installer.uninstall(c, w.pkg)
        } finally {
            if (blocked) runCatching { dpm.setUninstallBlocked(admin, w.pkg, true) }
        }
        Log.w(TAG, "${w.pkg} ${w.name} taken off: ${out.message}")
        // The box can come up a moment after the last crash.
        val am = c.getSystemService(ActivityManager::class.java)
        repeat(8) {
            Thread.sleep(500)
            closeCrashBox(c, am, name)
        }
        val text = if (out.ok) "${w.label} ${w.name} kept stopping, so the phone's own one is back."
            else "${w.label} ${w.name} keeps stopping and could not be taken off: ${out.message}"
        c.getSharedPreferences("store", Context.MODE_PRIVATE).edit().putString("lastForced", "${w.label} ${w.name} was taken off again").commit()
        notice(c, text, restart = true)
        c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
