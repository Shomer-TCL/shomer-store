package com.shomer.store.core

import android.content.Context
import android.util.Log
import java.io.File

/**
 * Update rules (owner, Dec 3 2026): every release newer than the installed version shows as an
 * available update and the user chooses. If ANY release newer than the installed one is forced
 * ([force] in its title), the store silently installs the LATEST release. This applies only to
 * apps that are installed; after a factory reset nothing is reinstalled wholesale.
 */
object Updater {
    private const val TAG = "ShomerUpdater"

    data class State(
        val apps: AppReleases,
        val installedVersionName: String?,
        val installedVersionCode: Long?,
        val newer: List<Release>,
    ) {
        val installed: Boolean get() = installedVersionName != null
        val hasUpdate: Boolean get() = installed && newer.isNotEmpty()
        val forced: Boolean get() = hasUpdate && newer.any { it.force }
    }

    fun state(context: Context, apps: AppReleases): State {
        val pi = Verifier.installedInfo(context, apps.packageName)
        if (pi == null) return State(apps, null, null, emptyList())
        val code = pi.longVersionCode
        val name = pi.versionName ?: ""
        val newer = apps.releases.filter { r ->
            if (r.versionCode != null) r.versionCode > code else Versions.compare(r.versionName, name) > 0
        }
        return State(apps, name, code, newer)
    }

    /** Downloads, verifies and installs one release. Throws [Verifier.Rejected] or returns the outcome. */
    fun installRelease(context: Context, release: Release, onProgress: ((Long) -> Unit)? = null): Installer.Outcome {
        val dir = File(context.cacheDir, "dl").apply { mkdirs() }
        val apk = File(dir, "${release.packageName}.apk")
        try {
            val sha = Http.download(release.apkUrl, apk, onProgress)
            val checked = Verifier.check(context, apk, release.packageName, release.sha256, sha)
            return Installer.install(context, apk, checked.packageName)
        } finally {
            apk.delete()
        }
    }

    fun installLocal(context: Context, file: File): Installer.Outcome {
        // Copy first so the checked bytes are exactly the installed bytes.
        val dir = File(context.cacheDir, "local").apply { mkdirs() }
        val apk = File(dir, "local.apk")
        try {
            file.inputStream().use { i -> apk.outputStream().use { o -> i.copyTo(o) } }
            val checked = Verifier.check(context, apk)
            return Installer.install(context, apk, checked.packageName)
        } finally {
            apk.delete()
        }
    }

    /** Background run: fetch releases and apply forced updates silently. Returns a short summary. */
    fun runForced(context: Context): String {
        val all = Releases.fetch()
        val done = mutableListOf<String>()
        // The store last, so its own restart doesn't cut other updates short.
        val ordered = all.sortedBy { it.packageName == context.packageName }
        for (apps in ordered) {
            val s = state(context, apps)
            if (!s.forced) continue
            try {
                val out = installRelease(context, apps.latest)
                Log.i(TAG, "forced ${apps.packageName} -> ${apps.latest.versionName}: ${out.message}")
                if (out.ok) done += "${apps.packageName} ${apps.latest.versionName}"
            } catch (e: Exception) {
                Log.w(TAG, "forced ${apps.packageName} failed", e)
            }
        }
        context.getSharedPreferences("store", Context.MODE_PRIVATE).edit()
            .putLong("lastCheck", System.currentTimeMillis())
            .putString("lastForced", done.joinToString(", "))
            .apply()
        return if (done.isEmpty()) "No forced updates" else "Updated: ${done.joinToString(", ")}"
    }
}
