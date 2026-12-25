package com.shomer.store.core

import android.content.Context
import android.net.Uri

/** Ordinary per-user policy preferences. Actual app enforcement belongs to separately tested consumers. */
object OrdinaryParentalState {
    val URI: Uri get() = Uri.parse("content://com.shomer.store.parental/state")
    val columns get() = arrayOf("enabled", "blocked_packages", "revision")
    private val essential = setOf("com.shomer.store", "com.shomer.launcher", "com.shomer.settings",
        "com.shomer.phone", "com.shomer.messages")
    fun canBlock(pkg: String): Boolean = pkg.length <= 255 &&
        pkg.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")) && pkg !in essential
    data class State(val enabled: Boolean = false, val blocked: Set<String> = emptySet(), val revision: Long = 0)
    /** Ordinary known restrictions only. Never block an essential package, including from malformed state. */
    fun allowsOpen(state: State?, pkg: String): Boolean =
        state?.enabled != true || !canBlock(pkg) || pkg !in state.blocked
    private var durable: State? = null
    @Synchronized fun read(context: Context): State {
        durable?.let { return it }
        val p = context.getSharedPreferences("ordinary_parental", Context.MODE_PRIVATE)
        val s = State(p.getBoolean("enabled", false),
            p.getStringSet("blocked", emptySet()).orEmpty().filter(::canBlock).toSet(),
            p.getLong("revision", 0).coerceAtLeast(0))
        durable = s
        return s
    }
    @Synchronized fun change(context: Context, expectedRevision: Long, update: (State) -> State): Boolean {
        val old = read(context)
        if (old.revision != expectedRevision || old.revision == Long.MAX_VALUE) return false
        val requested = update(old)
        val next = State(requested.enabled, requested.blocked.filter(::canBlock).toSet(), old.revision + 1)
        if (next.copy(revision = old.revision) == old) return true
        val p = context.getSharedPreferences("ordinary_parental", Context.MODE_PRIVATE)
        fun save(s: State) = p.edit().putBoolean("enabled", s.enabled)
            .putStringSet("blocked", s.blocked).putLong("revision", s.revision).commit()
        if (!save(next)) { save(old); return false }
        durable = next
        context.contentResolver.notifyChange(URI, null)
        return true
    }
}
