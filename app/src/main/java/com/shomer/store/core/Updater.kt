package com.shomer.store.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Update rules (owner, Dec 3 2026): every release newer than the installed version shows as an
 * available update and the user chooses. If ANY release newer than the installed one is forced
 * ([force] in its title), the store silently installs the LATEST release. This applies only to
 * apps that are installed; after a factory reset nothing is reinstalled wholesale.
 */
object Updater {
    private const val TAG = "ShomerUpdater"
    // An AppActivity can be left/reopened while the job keeps running. Share admission
    // across those screens and with the required-update worker for the same package.
    private val installingPackages = ConcurrentHashMap.newKeySet<String>()

    data class State(
        val apps: AppReleases,
        val installedVersionName: String?,
        val installedVersionCode: Long?,
        val newer: List<Release>,
        /**
         * The installed app is a persistent system app (like the store itself on the Shomer ROM).
         * Android refuses to update those ("Persistent apps are not updateable"), so newer releases
         * are not offered; they come with the next ROM build.
         */
        val romOnly: Boolean = false,
    ) {
        val installed: Boolean get() = installedVersionName != null
        val hasUpdate: Boolean get() = installed && newer.isNotEmpty() && !romOnly
        val forced: Boolean get() = hasUpdate && newer.any { it.force }
        /** Newer releases exist but can only arrive with a ROM build. */
        val romUpdate: Boolean get() = installed && newer.isNotEmpty() && romOnly
    }

    /** Android won't update a persistent system app (PackageManagerService: "Persistent apps are not updateable"). */
    fun isRomOnly(appFlags: Int): Boolean =
        appFlags and ApplicationInfo.FLAG_SYSTEM != 0 && appFlags and ApplicationInfo.FLAG_PERSISTENT != 0

    fun state(context: Context, apps: AppReleases): State {
        val pi = Verifier.installedInfo(context, apps.packageName)
        if (pi == null) return State(apps, null, null, emptyList())
        val code = pi.longVersionCode
        val name = pi.versionName ?: ""
        val newer = apps.releases.filter { r ->
            if (r.versionCode != null) r.versionCode > code else Versions.compare(r.versionName, name) > 0
        }
        return State(apps, name, code, newer, isRomOnly(pi.applicationInfo?.flags ?: 0))
    }

    /** Downloads, verifies and installs one release. Throws [Verifier.Rejected] or returns the outcome. */
    fun installRelease(
        context: Context, release: Release, required: Boolean = false, onProgress: ((Long) -> Unit)? = null,
    ): Installer.Outcome {
        val mayRun = { required || !Parental.isOn(context) || isRequired(context, release) }
        if (!mayRun()) throw Verifier.Rejected(Parental.INSTALLS_OFF)
        return withInstallAdmission(release.packageName) {
            withStagedApk(File(context.cacheDir, "dl")) { apk ->
                val sha = Http.download(release.apkUrl, apk, onProgress)
                val checked = Verifier.check(context, apk, release.packageName, release.sha256, sha)
                // Parental controls may have been switched on during the download.
                if (!mayRun()) throw Verifier.Rejected(Parental.INSTALLS_OFF)
                installThenBlock(context, apk, checked.packageName)
            }
        }
    }

    /** The one update parental controls let through: the newest release of an app that has a required one waiting. */
    fun isRequired(context: Context, release: Release): Boolean =
        Catalog.releases.firstOrNull { it.packageName == release.packageName }
            ?.let { it.latest.tag == release.tag && state(context, it).forced } == true

    /** An update never lets a blocked app out. */
    private fun installThenBlock(context: Context, apk: File, pkg: String): Installer.Outcome =
        try { Installer.install(context, apk, pkg) } finally { runCatching { Parental.reconcile(context) } }

    fun installLocal(context: Context, file: File): Installer.Outcome {
        if (Parental.isOn(context)) throw Verifier.Rejected(Parental.INSTALLS_OFF)
        // Copy first so the checked bytes are exactly the installed bytes.
        return withStagedApk(File(context.cacheDir, "local")) { apk ->
            file.inputStream().use { i -> apk.outputStream().use { o -> i.copyTo(o) } }
            val checked = Verifier.check(context, apk)
            withInstallAdmission(checked.packageName) {
                if (Parental.isOn(context)) throw Verifier.Rejected(Parental.INSTALLS_OFF)
                installThenBlock(context, apk, checked.packageName)
            }
        }
    }

    private fun withInstallAdmission(packageName: String, install: () -> Installer.Outcome): Installer.Outcome {
        if (!installingPackages.add(packageName)) return Installer.Outcome(false, "An install is already in progress")
        return try {
            install()
        } finally {
            installingPackages.remove(packageName)
        }
    }

    /** Background run: fetch releases and apply forced updates silently. Returns a short summary. */
    fun runForced(context: Context, shouldStop: () -> Boolean = { false }): String {
        val all = Releases.fetch()
        val summary = RequiredUpdateSummary()
        // The store last, so its own restart doesn't cut other updates short.
        val ordered = all.sortedBy { it.packageName == context.packageName }
        for (apps in ordered) {
            if (shouldStop()) return summary.display()
            val s = state(context, apps)
            if (!s.forced) continue
            if (shouldStop()) return summary.display()
            try {
                val out = installRelease(context, apps.latest, required = true)
                Log.i(TAG, "forced ${apps.packageName} -> ${apps.latest.versionName}: ${out.message}")
                if (out.ok) summary.installed("${apps.packageName} ${apps.latest.versionName}") else summary.failed()
            } catch (e: Exception) {
                summary.failed()
                Log.w(TAG, "forced ${apps.packageName} failed", e)
            }
        }
        val result = summary.display()
        if (shouldStop()) return result
        context.getSharedPreferences("store", Context.MODE_PRIVATE).edit()
            .putLong("lastCheck", System.currentTimeMillis())
            .putString("lastForced", result)
            .apply()
        return result.ifEmpty { "No forced updates" }
    }
}
