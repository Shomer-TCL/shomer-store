package com.shomer.store.core

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import android.os.SystemClock
import android.os.UserHandle
import android.provider.Settings
import android.util.Log
import java.security.MessageDigest

private object UnlockProtocol {
    const val PACKAGE = "com.shomer.store.unlocker"
    const val PERMISSION = "com.shomer.store.permission.REQUEST_DEVELOPER_SESSION"
    const val REQUEST = 1
    const val RESULT = 2
    const val GRANTED = 0
    const val DENIED = 1
    const val INVALID_DURATION = 2
    const val ALREADY_ACTIVE = 3
    const val UNAVAILABLE = 4
    const val DEADLINE_KEY = "expiresAtElapsedRealtimeMs"
}

/** The Store owns the elapsed-time grant and alarm; old PIN/mode preferences are never read. */
object DevMode {
    private const val TAG = "StoreDeveloperSession"
    private const val PREFS = "developerSessionV1"
    private const val PHASE = "phase"
    private const val PREPARED = 1
    private const val ACTIVE = 2
    private const val BOOT = "bootCount"
    private const val DEADLINE = "deadlineElapsed"
    private const val MAX_MS = 240L * 60_000L
    private const val RELOCK_RETRY_MS = 15_000L

    internal data class Reply(val status: Int, val deadline: Long = 0L)
    private data class Session(val boot: Int, val deadline: Long)
    // A failed preferences commit can mutate in-process memory without committing to disk.
    private var storageUncertain = false

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun bootIdentity(c: Context): Int = try {
        Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, -1)
    } catch (_: RuntimeException) {
        -1
    }

    private fun isCurrent(c: Context, grant: Session): Boolean {
        val now = SystemClock.elapsedRealtime()
        return grant.boot >= 0 && grant.deadline > now && grant.deadline - now <= MAX_MS &&
            bootIdentity(c) == grant.boot
    }

    private fun load(c: Context): Session? {
        if (storageUncertain) return null
        // Parental controls keep installs shut, so no session can be open with them.
        if (Parental.isOn(c)) return null
        return try {
            val p = prefs(c)
            if (p.getInt(PHASE, 0) != ACTIVE) return null
            val grant = Session(p.getInt(BOOT, -1), p.getLong(DEADLINE, 0L))
            grant.takeIf { isCurrent(c, it) }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not read developer session", e)
            null
        }
    }

    @Synchronized
    fun isOn(c: Context): Boolean = load(c) != null

    /** Used by Store start, boot/package reconciliation, Guard sweeps and the expiry alarm. */
    @Synchronized
    fun reconcile(c: Context) {
        restore(c)
    }

    private fun restore(c: Context): Boolean {
        val active = load(c)
        if (active != null && arm(c, active.deadline) &&
            applyPolicy(c, true) && isCurrent(c, active)
        ) return true
        close(c)
        return false
    }

    /** Only the authenticated service calls this, after its per-message identity check. */
    @Synchronized
    internal fun request(c: Context, minutes: Int): Reply {
        if (minutes !in 1..240) return Reply(UnlockProtocol.INVALID_DURATION)
        if (load(c) != null) return Reply(UnlockProtocol.ALREADY_ACTIVE)

        if (Parental.isOn(c)) return Reply(UnlockProtocol.UNAVAILABLE)
        val boot = bootIdentity(c)
        if (!close(c) || boot < 0) return Reply(UnlockProtocol.UNAVAILABLE)
        val deadline = SystemClock.elapsedRealtime() + minutes * 60_000L
        val grant = Session(boot, deadline)
        // A partially prepared transition is never restored after process death.
        if (!write(c, grant, PREPARED) || !arm(c, deadline) ||
            !applyPolicy(c, true) || !isCurrent(c, grant) || !write(c, grant, ACTIVE) ||
            !isCurrent(c, grant)
        ) {
            close(c)
            return Reply(UnlockProtocol.UNAVAILABLE)
        }
        return Reply(UnlockProtocol.GRANTED, deadline)
    }

    private fun write(c: Context, grant: Session, phase: Int): Boolean {
        storageUncertain = true
        val committed = runCatching {
            prefs(c).edit().putInt(PHASE, phase).putInt(BOOT, grant.boot)
                .putLong(DEADLINE, grant.deadline).commit()
        }.getOrDefault(false)
        if (committed) storageUncertain = false
        return committed
    }

    private fun clear(c: Context): Boolean {
        val cleared = runCatching {
            val p = prefs(c)
            // Retry a prior failed commit even if the in-memory snapshot now looks empty.
            (!storageUncertain && p.all.isEmpty()) || p.edit().clear().commit()
        }.getOrDefault(false)
        storageUncertain = !cleared
        return cleared
    }

    private fun close(c: Context): Boolean {
        val storedClosed = clear(c)
        val owner = try {
            Policy(c).isDeviceOwner
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not verify policy authority", e)
            arm(c, SystemClock.elapsedRealtime() + RELOCK_RETRY_MS)
            return false
        }
        if (!owner) return false
        val policyClosed = applyPolicy(c, false)
        if (storedClosed && policyClosed) {
            runCatching { c.getSystemService(AlarmManager::class.java)?.cancel(expiryIntent(c)) }
            return true
        }
        // Reconciliation also runs periodically if the alarm cannot be scheduled.
        arm(c, SystemClock.elapsedRealtime() + RELOCK_RETRY_MS)
        return false
    }

    private fun applyPolicy(c: Context, unlocked: Boolean): Boolean = try {
        Policy(c).applyLockedState(unlocked)
    } catch (e: RuntimeException) {
        Log.w(TAG, "Could not apply developer-session policy", e)
        false
    }

    private fun expiryIntent(c: Context): PendingIntent = PendingIntent.getBroadcast(
        c, 28, Intent(c, DeveloperUnlockExpiryReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun arm(c: Context, deadline: Long): Boolean = try {
        val alarms = c.getSystemService(AlarmManager::class.java)
        if (alarms == null) false else {
            alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, deadline, expiryIntent(c))
            true
        }
    } catch (e: RuntimeException) {
        Log.w(TAG, "Could not arm developer-session reconciliation", e)
        false
    }
}

/** Explicit bound service. Messenger supplies the real sending Binder UID on every IPC message. */
class DeveloperUnlockService : Service() {
    private lateinit var thread: HandlerThread
    private lateinit var endpoint: Messenger

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("store-developer-session").apply { start() }
        endpoint = Messenger(Handler(thread.looper) { msg ->
            process(msg)
            true
        })
    }

    override fun onBind(intent: Intent): IBinder = endpoint.binder

    override fun onDestroy() {
        thread.quitSafely()
        super.onDestroy()
    }

    private fun process(msg: Message) {
        val client = msg.replyTo ?: return
        val reply = when {
            !trustedCaller(msg.sendingUid) -> DevMode.Reply(UnlockProtocol.DENIED)
            msg.what != UnlockProtocol.REQUEST -> DevMode.Reply(UnlockProtocol.DENIED)
            else -> try {
                DevMode.request(applicationContext, msg.arg1)
            } catch (e: RuntimeException) {
                Log.w("StoreDeveloperSession", "Could not reconcile developer session", e)
                DevMode.Reply(UnlockProtocol.UNAVAILABLE)
            }
        }
        val response = Message.obtain(null, UnlockProtocol.RESULT).apply {
            arg1 = reply.status
            arg2 = msg.arg2
            if (reply.status == UnlockProtocol.GRANTED) {
                data = Bundle().apply { putLong(UnlockProtocol.DEADLINE_KEY, reply.deadline) }
            }
        }
        // A lost reply or later uninstall does not own/revoke an admitted Store session.
        try { client.send(response) } catch (_: RemoteException) {}
    }

    private fun trustedCaller(uid: Int): Boolean = try {
        val pm = packageManager
        if (uid <= 0 || uid == Process.myUid() ||
            UserHandle.getUserHandleForUid(uid) != Process.myUserHandle() ||
            checkPermission(UnlockProtocol.PERMISSION, -1, uid) != PackageManager.PERMISSION_GRANTED ||
            pm.getPackagesForUid(uid)?.singleOrNull() != UnlockProtocol.PACKAGE ||
            pm.getApplicationInfo(UnlockProtocol.PACKAGE, 0).uid != uid
        ) {
            false
        } else {
            val callerSigner = pm.getPackageInfo(
                UnlockProtocol.PACKAGE, PackageManager.GET_SIGNING_CERTIFICATES
            ).signingInfo?.apkContentsSigners?.singleOrNull()
            val storeSigner = pm.getPackageInfo(
                packageName, PackageManager.GET_SIGNING_CERTIFICATES
            ).signingInfo?.apkContentsSigners?.singleOrNull()
            callerSigner != null && storeSigner != null &&
                MessageDigest.isEqual(callerSigner.toByteArray(), storeSigner.toByteArray())
        }
    } catch (_: Exception) {
        false
    }
}

/** Internal elapsed-realtime wakeup. It can only reconcile; it never admits a request. */
class DeveloperUnlockExpiryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.applicationContext
        Thread {
            try {
                DevMode.reconcile(app)
            } catch (e: RuntimeException) {
                Log.w("StoreDeveloperSession", "Could not reconcile developer session", e)
            } finally {
                pending.finish()
            }
        }.start()
    }
}
