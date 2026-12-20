package com.shomer.store.core

import android.content.Context
import android.content.pm.ApplicationInfo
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
        val installed = pm.getInstalledPackages(PackageManager.MATCH_UNINSTALLED_PACKAGES).filter {
            (it.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_INSTALLED != 0
        }
        for (pi in installed) {
            val ai = pi.applicationInfo ?: continue
            val system = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0
            val rel = byPkg[pi.packageName]
            if (system && !showSystem && rel == null) continue
            out[pi.packageName] = Entry(
                packageName = pi.packageName,
                label = ai.loadLabel(pm).toString(),
                icon = runCatching { ai.loadIcon(pm) }.getOrNull() ?: genericIcon(context),
                installedVersion = pi.versionName ?: "",
                system = system,
                releases = rel,
                state = rel?.let { Updater.state(context, it) },
            )
        }
        for (rel in releaseSnapshot) {
            if (rel.packageName in out) continue
            out[rel.packageName] = Entry(
                packageName = rel.packageName,
                label = rel.displayName,
                icon = genericIcon(context),
                installedVersion = null,
                system = false,
                releases = rel,
                state = Updater.state(context, rel),
            )
        }
        return out.values.sortedBy { it.label.lowercase() }
    }

    fun entry(context: Context, pkg: String): Entry? =
        build(context, showSystem = true).firstOrNull { it.packageName == pkg }
}
