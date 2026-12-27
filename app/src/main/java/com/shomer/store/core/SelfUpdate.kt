package com.shomer.store.core

import android.content.Context
import android.util.Log
import android.widget.Toast
import java.io.File

/**
 * The Store's own update. Android ends this process while it puts the new version in, so nobody is left to hear
 * how it went: it is written down before, and the next start (the new version's first) reads it.
 * The hidden apps and the install lock are kept by Android itself and need no running Store.
 */
internal object SelfUpdate {
    private const val TAG = "ShomerUpdater"
    private const val FILE = "self_update"
    private const val WAIT_MS = 10 * 60 * 1000L

    data class Pending(val to: Long, val name: String, val required: Boolean, val at: Long)
    enum class End { DONE, WAITING, FAILED }

    /** A start in the middle of it (the process was killed for something else) doesn't call it failed yet. */
    fun end(p: Pending, installed: Long, now: Long): End = when {
        installed >= p.to -> End.DONE
        now - p.at in 0 until WAIT_MS -> End.WAITING
        else -> End.FAILED
    }

    fun line(before: String, name: String, end: End): String =
        listOf(before, if (end == End.DONE) "Store $name" else "Store $name was not installed").filter { it.isNotEmpty() }.joinToString(", ")

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun begin(c: Context, to: Verifier.Checked, required: Boolean) {
        val saved = prefs(c).edit().putLong("to", to.versionCode).putString("name", to.versionName)
            .putBoolean("required", required).putLong("at", System.currentTimeMillis()).commit()
        if (!saved) Log.w(TAG, "could not write down the Store's own update")
    }

    /** The installer answered, so this process is still the old version: nothing is under way any more. */
    fun forget(c: Context) { prefs(c).edit().clear().commit() }

    /** First thing in a new process, before anything can be installed here. */
    fun onStart(c: Context) {
        runCatching { clearLeftovers(c) }.onFailure { Log.w(TAG, "leftovers", it) }
        val p = prefs(c)
        if (!p.contains("to")) return
        val pending = Pending(p.getLong("to", 0), p.getString("name", "").orEmpty(), p.getBoolean("required", false), p.getLong("at", 0))
        val end = end(pending, Verifier.installedVersionCode(c, c.packageName) ?: 0, System.currentTimeMillis())
        if (end == End.WAITING) return
        Log.i(TAG, "the Store's own update to ${pending.name}: $end")
        if (pending.required) {
            val store = c.getSharedPreferences("store", Context.MODE_PRIVATE)
            store.edit().putString("lastForced", line(store.getString("lastForced", "").orEmpty(), pending.name, end)).commit()
        } else {
            Toast.makeText(c, line("", pending.name, end) + if (end == End.DONE) " is installed" else "", Toast.LENGTH_LONG).show()
        }
        forget(c)
    }

    /** A process that ended in the middle left its download and its open installer session behind. */
    private fun clearLeftovers(c: Context) {
        for (dir in listOf("dl", "local")) File(c.cacheDir, dir).listFiles()?.forEach { it.delete() }
        val installer = c.packageManager.packageInstaller
        // A system app's update waits for the next restart on purpose.
        val waiting = SystemUpdate.all(c).map { it.session }
        for (s in installer.mySessions) if (!s.isCommitted && s.sessionId !in waiting) runCatching { installer.abandonSession(s.sessionId) }
    }
}
