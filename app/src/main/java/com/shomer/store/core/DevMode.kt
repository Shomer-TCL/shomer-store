package com.shomer.store.core

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import java.io.IOException
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * PIN-locked developer mode: while on, adb and installs from other sources are allowed.
 * The guard keeps removing non-Shomer apps meanwhile. It switches off again at every boot.
 * Only a salted PBKDF2 hash of the PIN is stored.
 */
object DevMode {
    private const val PREFS = "devmode"
    private const val ITER = 20_000
    private const val FIRST_LOCKED_FAILURE = 5
    private const val COOLDOWN_STEP_MS = 30_000L
    private const val ELAPSED_DEADLINE = "lockDeadlineElapsed"
    private const val LOCK_BOOT = "lockBoot"
    private const val LEGACY_DEADLINE = "lockedUntil"

    private data class Lockout(val fails: Int, val deadline: Long, val boot: String)
    private var bootIdentity: String? = null
    // A failed commit may already be visible in RAM. Retry this exact write before any new check.
    private var uncommittedLockout: Lockout? = null

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun hasPin(c: Context): Boolean = prefs(c).contains("hash")
    fun isOn(c: Context): Boolean = prefs(c).getBoolean("on", false)

    fun setPin(c: Context, pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs(c).edit()
            .putString("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("hash", Base64.encodeToString(hash(pin, salt), Base64.NO_WRAP))
            .putInt("fails", 0)
            .apply()
    }

    /** Call on a worker. The fifth wrong try waits 30 s; each later wrong try adds 30 s. */
    @Synchronized
    fun checkPin(c: Context, pin: String): Boolean {
        val p = prefs(c)
        val state = readLockout(c, p)
        if (state.deadline > SystemClock.elapsedRealtime()) return false
        val salt = Base64.decode(p.getString("salt", "") ?: "", Base64.NO_WRAP)
        val want = Base64.decode(p.getString("hash", "") ?: "", Base64.NO_WRAP)
        val ok = want.isNotEmpty() && java.security.MessageDigest.isEqual(hash(pin, salt), want)
        val fails = if (ok) 0 else if (state.fails == Int.MAX_VALUE) Int.MAX_VALUE else state.fails + 1
        val deadline = if (fails >= FIRST_LOCKED_FAILURE) newDeadline(fails) else 0L
        persistLockout(p, Lockout(fails, deadline, state.boot))
        return ok
    }

    /** Shares the same persisted state and clock as PIN admission. Call on a worker. */
    @Synchronized
    fun lockedSeconds(c: Context): Long {
        val remaining = readLockout(c, prefs(c)).deadline - SystemClock.elapsedRealtime()
        // Do not show the PIN prompt during the last partial second of a cooldown.
        return if (remaining <= 0L) 0L else 1L + (remaining - 1L) / 1000L
    }

    private fun currentBoot(c: Context): String {
        bootIdentity?.let { return it }
        val count = try {
            Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, -1)
        } catch (_: RuntimeException) {
            -1
        }
        // If the platform cannot identify a boot, only this process is safe to compare.
        return (if (count >= 0) "boot:$count" else "process:${UUID.randomUUID()}").also {
            bootIdentity = it
        }
    }

    private fun cooldownDuration(fails: Int): Long {
        val steps = (fails.toLong() - FIRST_LOCKED_FAILURE + 1L).coerceAtLeast(1L)
        return steps * COOLDOWN_STEP_MS
    }

    private fun newDeadline(fails: Int): Long {
        val now = SystemClock.elapsedRealtime()
        return now + cooldownDuration(fails).coerceAtMost(Long.MAX_VALUE - now)
    }

    private fun bootCount(identity: String?): Int? =
        identity?.takeIf { it.startsWith("boot:") }?.removePrefix("boot:")
            ?.toIntOrNull()?.takeIf { it >= 0 }

    private fun readLockout(c: Context, p: SharedPreferences): Lockout {
        uncommittedLockout?.let { persistLockout(p, it) }
        val boot = currentBoot(c)
        val fails = p.getInt("fails", 0).coerceAtLeast(0)
        val oldDeadline = p.getLong(ELAPSED_DEADLINE, 0L)
        val oldBoot = p.getString(LOCK_BOOT, null)
        if (oldDeadline > 0L && oldBoot == boot) {
            if (oldDeadline > SystemClock.elapsedRealtime()) return Lockout(fails, oldDeadline, boot)
            return Lockout(fails, 0L, boot).also { persistLockout(p, it) }
        }
        if (oldDeadline > 0L || p.getLong(LEGACY_DEADLINE, 0L) > 0L) {
            val previousCount = bootCount(oldBoot)
            val currentCount = bootCount(boot)
            val deadline = if (oldDeadline > 0L && previousCount != null &&
                currentCount != null && currentCount > previousCount
            ) {
                // A reliably observed reboot restarts the full interval at elapsed time zero.
                cooldownDuration(fails)
            } else {
                // Wall-only or unidentifiable evidence cannot prove time has elapsed.
                newDeadline(fails)
            }
            val pendingDeadline = deadline.takeIf { it > SystemClock.elapsedRealtime() } ?: 0L
            return Lockout(fails, pendingDeadline, boot).also { persistLockout(p, it) }
        }
        return Lockout(fails, 0L, boot)
    }

    private fun persistLockout(p: SharedPreferences, state: Lockout) {
        uncommittedLockout = state
        val editor = p.edit().putInt("fails", state.fails).remove(LEGACY_DEADLINE)
        if (state.deadline > 0L) {
            editor.putLong(ELAPSED_DEADLINE, state.deadline).putString(LOCK_BOOT, state.boot)
        } else {
            editor.remove(ELAPSED_DEADLINE).remove(LOCK_BOOT)
        }
        if (!editor.commit()) throw IOException("Could not save developer PIN cooldown")
        uncommittedLockout = null
    }

    fun setOn(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("on", on).commit()
        Policy(c).applyLockedState(on)
    }

    private fun hash(pin: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
            .generateSecret(PBEKeySpec(pin.toCharArray(), salt, ITER, 256)).encoded
}
