package com.shomer.store.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import java.util.concurrent.ConcurrentHashMap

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

    /** An installed app's label and icon, kept until the app is updated or the language changes. */
    private class Look(val updated: Long, val locales: String, val label: String, val icon: Drawable)
    private val looks = ConcurrentHashMap<String, Look>()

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
        val locales = context.resources.configuration.locales.toLanguageTags()
        val look = looks[pi.packageName]?.takeIf { it.updated == pi.lastUpdateTime && it.locales == locales }
            ?: Look(
                pi.lastUpdateTime,
                locales,
                ai.loadLabel(pm).toString(),
                runCatching { ai.loadIcon(pm) }.getOrNull() ?: genericIcon(context),
            ).also { looks[pi.packageName] = it }
        return Entry(
            packageName = pi.packageName,
            label = look.label,
            // Each list gets its own copy: one Drawable must not sit in two views at once.
            icon = look.icon.constantState?.newDrawable(context.resources) ?: look.icon,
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
