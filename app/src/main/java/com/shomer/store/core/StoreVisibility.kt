package com.shomer.store.core

import android.content.Context

/** Catalog display preferences only: never used by required update admission or the worker. */
internal object StoreVisibility {
    private const val FILE = "store_visibility"
    private const val NEW = "new:"
    private const val UPDATE = "update:"
    private const val FOREVER = "forever"
    data class Hidden(val pkg: String, val newApp: Boolean, val setting: String)
    data class Version(val name: String, val code: Long?) {
        fun encode() = "${code ?: ""}:$name"
        companion object {
            fun decode(s: String): Version? {
                val i = s.indexOf(':')
                if (i < 0 || i == s.lastIndex) return null
                val code = s.substring(0,i)
                return Version(s.substring(i+1), code.toLongOrNull())
            }
        }
    }
    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    fun hiddenUpdate(setting: String?, newest: Release?): Boolean {
        if (setting == FOREVER) return true
        val hidden = setting?.let { Version.decode(it) } ?: return false
        if (newest == null) return true
        return if (hidden.code != null && newest.versionCode != null) newest.versionCode <= hidden.code
            else Versions.compare(newest.versionName, hidden.name) <= 0
    }
    @Synchronized fun hideNew(c: Context, pkg: String) { prefs(c).edit().putBoolean(NEW+pkg,true).apply() }
    @Synchronized fun hideUpdate(c: Context, pkg: String, newest: Release) {
        prefs(c).edit().putString(UPDATE+pkg,Version(newest.versionName,newest.versionCode).encode()).apply()
    }
    @Synchronized fun hideFuture(c: Context, pkg: String) { prefs(c).edit().putString(UPDATE+pkg, FOREVER).apply() }
    @Synchronized fun show(c: Context, record: Hidden) { prefs(c).edit().remove((if (record.newApp) NEW else UPDATE)+record.pkg).apply() }
    @Synchronized fun showUpdates(c: Context, pkg: String) { prefs(c).edit().remove(UPDATE+pkg).apply() }
    fun isNewHidden(c: Context, pkg: String) = prefs(c).getBoolean(NEW+pkg,false)
    fun isUpdateHidden(c: Context, pkg: String, newest: Release?) = hiddenUpdate(prefs(c).getString(UPDATE+pkg,null),newest)
    fun records(c: Context): List<Hidden> = prefs(c).all.mapNotNull { (k,v) ->
        when {
            k.startsWith(NEW) && v == true -> Hidden(k.removePrefix(NEW),true,"New app")
            k.startsWith(UPDATE) && v is String && v == FOREVER -> Hidden(k.removePrefix(UPDATE),false,"Future updates")
            k.startsWith(UPDATE) && v is String -> Version.decode(v)?.let { Hidden(k.removePrefix(UPDATE),false,"Through ${it.name}") }
            else -> null
        }
    }.sortedBy { it.pkg }
    /** A successful fresh catalog permanently clears a one-time hide once a newer
     * eligible update exists. Compare under the same lock as user preference edits. */
    @Synchronized fun reconcileFresh(c: Context, apps: List<AppReleases>) {
        val p = prefs(c)
        for (app in apps) {
            val key = UPDATE + app.packageName
            val old = p.getString(key,null) ?: continue
            if (old == FOREVER) continue
            val newest = Updater.state(c,app).takeIf { it.installed }?.newer?.firstOrNull()
            if (clearsOnFresh(old,newest) && p.getString(key,null) == old)
                p.edit().remove(key).commit()
        }
    }
    fun clearsOnFresh(setting: String?, newest: Release?): Boolean =
        setting != null && setting != FOREVER && Version.decode(setting) != null &&
            newest != null && !hiddenUpdate(setting,newest)
    /** Keep the real package and all release metadata for independent actions (e.g. rollback).
     * Only user-visible update choices are removed. Restart remains available in installed details. */
    fun display(c: Context, e: Entry): Entry? {
        if (!e.installed) return e.takeUnless { isNewHidden(c,e.packageName) }
        if (!isUpdateHidden(c,e.packageName,e.state?.newer?.firstOrNull())) return e
        return Entry(e.packageName,e.label,e.icon,e.installedVersion,e.system,e.releases,
            e.state?.copy(newer = emptyList()), storeUpdateHidden = true)
    }
    /** Guard stale menus too, but don't affect jobs already admitted to the install queue. */
    fun manualHidden(c: Context, pkg: String): Boolean {
        val installed = Verifier.installedInfo(c,pkg) != null
        if (!installed) return isNewHidden(c,pkg)
        val newest = Catalog.releases.firstOrNull { it.packageName == pkg }?.let { Updater.state(c,it).newer.firstOrNull() }
        return isUpdateHidden(c,pkg,newest)
    }
}
