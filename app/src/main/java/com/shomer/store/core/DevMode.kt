package com.shomer.store.core

import android.content.Context
import android.util.Base64
import java.security.SecureRandom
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

    /** Returns true when the PIN is right. After 5 wrong tries each try waits 30 s longer. */
    fun checkPin(c: Context, pin: String): Boolean {
        val p = prefs(c)
        val until = p.getLong("lockedUntil", 0)
        if (System.currentTimeMillis() < until) return false
        val salt = Base64.decode(p.getString("salt", "") ?: "", Base64.NO_WRAP)
        val want = Base64.decode(p.getString("hash", "") ?: "", Base64.NO_WRAP)
        val ok = want.isNotEmpty() && java.security.MessageDigest.isEqual(hash(pin, salt), want)
        val fails = if (ok) 0 else p.getInt("fails", 0) + 1
        p.edit().putInt("fails", fails)
            .putLong("lockedUntil", if (fails >= 5) System.currentTimeMillis() + 30_000L * (fails - 4) else 0)
            .apply()
        return ok
    }

    fun lockedSeconds(c: Context): Long =
        ((prefs(c).getLong("lockedUntil", 0) - System.currentTimeMillis()) / 1000).coerceAtLeast(0)

    fun setOn(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("on", on).commit()
        Policy(c).applyLockedState(on)
    }

    private fun hash(pin: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
            .generateSecret(PBEKeySpec(pin.toCharArray(), salt, ITER, 256)).encoded
}
