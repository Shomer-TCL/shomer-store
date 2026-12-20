package com.shomer.store.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable

/** What the lists show: every app from the releases, plus every installed app. */
class Entry(
    val packageName: String,
    val label: String,
    val icon: Drawable,
    val installedVersion: String?,
    val system: Boolean,
    val releases: AppReleases?,
    val state: Updater.State?,
) {
    val installed: Boolean get() = installedVersion != null
    val hasUpdate: Boolean get() = state?.hasUpdate == true
    val latestVersion: String? get() = releases?.latest?.versionName
}

object Catalog {
    @Volatile var releases: List<AppReleases> = emptyList()
    @Volatile var releasesError: String? = null
    @Volatile var fetchedAt: Long = 0

    /** Network: refresh the release list (call off the main thread). */
    fun refresh() {
        try {
            releases = Releases.fetch()
            releasesError = null
            fetchedAt = System.currentTimeMillis()
        } catch (e: Exception) {
            releasesError = e.message ?: e.javaClass.simpleName
        }
    }

    fun genericIcon(context: Context): Drawable =
        context.getDrawable(android.R.drawable.sym_def_app_icon)!!

    fun build(context: Context, showSystem: Boolean): List<Entry> {
        val pm = context.packageManager
        val releaseSnapshot = releases
        val byPkg = releaseSnapshot.associateBy { it.packageName }
        val out = linkedMapOf<String, Entry>()
        for (pi in pm.getInstalledPackages(PackageManager.MATCH_UNINSTALLED_PACKAGES)) {
            val rel = byPkg[pi.packageName]
            val entry = installedEntry(context, pi, rel, showSystem) ?: continue
            out[entry.packageName] = entry
        }
        for (rel in releaseSnapshot) {
            if (rel.packageName !in out) out[rel.packageName] = availableEntry(context, rel)
        }
        return out.values.sortedBy { it.label.lowercase() }
    }

    fun entry(context: Context, pkg: String): Entry? {
        val release = releases.firstOrNull { it.packageName == pkg }
        val info = try {
            context.packageManager.getPackageInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        return info?.let { installedEntry(context, it, release, showSystem = true) }
            ?: release?.let { availableEntry(context, it) }
    }

    private fun installedEntry(context: Context, pi: PackageInfo, rel: AppReleases?, showSystem: Boolean): Entry? {
        val ai = pi.applicationInfo ?: return null
        if (ai.flags and ApplicationInfo.FLAG_INSTALLED == 0) return null
        val system = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0
        if (system && !showSystem && rel == null) return null
        val pm = context.packageManager
        return Entry(
            packageName = pi.packageName,
            label = ai.loadLabel(pm).toString(),
            icon = runCatching { ai.loadIcon(pm) }.getOrNull() ?: genericIcon(context),
            installedVersion = pi.versionName ?: "",
            system = system,
            releases = rel,
            state = rel?.let { Updater.state(context, it) },
        )
    }

    private fun availableEntry(context: Context, rel: AppReleases): Entry = Entry(
        packageName = rel.packageName,
        label = rel.displayName,
        icon = genericIcon(context),
        installedVersion = null,
        system = false,
        releases = rel,
        state = Updater.state(context, rel),
    )
}
