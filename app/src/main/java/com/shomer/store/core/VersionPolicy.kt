package com.shomer.store.core

import android.content.Context

internal object VersionPolicy {
    private const val FILE = "version_floors"
    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    /** Only a legacy GitHub record without a digest may be enriched, never a known digest replaced. */
    fun sameReleaseDigest(cached: String?, live: String?, enrichLegacy: Boolean): Boolean =
        cached == live || (enrichLegacy && cached == null && live != null && live.matches(Regex("[0-9a-f]{64}")))
    fun floor(apps: AppReleases): Release? = apps.releases.filter { it.force }.maxWithOrNull(Comparator { a,b -> Releases.compareReleases(a,b) })
    fun allowed(apps: AppReleases, release: Release): Boolean =
        release.packageName == apps.packageName && release in apps.releases &&
            (floor(apps)?.let { Releases.compareReleases(release, it) >= 0 } ?: true)
    @Synchronized fun remember(c: Context, apps: List<AppReleases>) {
        val pref = prefs(c)
        val edit = pref.edit()
        for (app in apps) {
            val f = floor(app) ?: continue
            val old = pref.getString(app.packageName, null)
            if (old == null || Versions.compare(f.versionName, old) > 0) edit.putString(app.packageName, f.versionName)
            val known = app.releases.filter { it.force }.mapNotNull { it.versionCode }.maxOrNull()
            if (known != null && known > pref.getLong("code:${app.packageName}", 0L))
                edit.putLong("code:${app.packageName}", known)
        }
        check(edit.commit()) { "Could not save required update floors" }
    }
    fun meetsRemembered(c: Context, pkg: String, name: String, code: Long? = null): Boolean {
        val p = prefs(c)
        val nameOk = p.getString(pkg, null)?.let { Versions.compare(name, it) >= 0 } ?: true
        return nameOk && (code == null || code >= p.getLong("code:$pkg", 0L))
    }
    fun eligible(apps: AppReleases, installedName: String?, installedCode: Long?): List<Release> =
        apps.releases.filter { r ->
            allowed(apps, r) && when {
                installedName == null -> true
                r.versionCode != null && installedCode != null -> r.versionCode > installedCode
                else -> Versions.compare(r.versionName, installedName) > 0
            }
        }
    fun factoryRollbackAllowed(apps: AppReleases, installedName: String, installedCode: Long,
                               factoryName: String, factoryCode: Long): Boolean {
        if (factoryCode >= installedCode) return false
        val installed = apps.releases.singleOrNull {
            it.versionName == installedName && (it.versionCode == null || it.versionCode == installedCode)
        } ?: return false
        if (!installed.removable || installed.force) return false
        val crossed = apps.releases.filter { r ->
            val higherThanBase = if (r.versionCode != null) r.versionCode > factoryCode else Versions.compare(r.versionName, factoryName) > 0
            val noHigherThanCurrent = if (r.versionCode != null) r.versionCode <= installedCode else Versions.compare(r.versionName, installedName) <= 0
            higherThanBase && noHigherThanCurrent
        }
        return installed in crossed && crossed.all { it.removable && !it.force } &&
            (floor(apps)?.let { if (it.versionCode != null) factoryCode >= it.versionCode else Versions.compare(factoryName, it.versionName) >= 0 } ?: true)
    }
}
