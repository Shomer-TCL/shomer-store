package com.shomer.store.core

import android.content.Context
import android.util.Log
import com.shomer.store.BuildConfig
import java.io.File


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
    private val turns = InstallTurns(BuildConfig.APPLICATION_ID)

    data class State(
        val apps: AppReleases,
        val installedVersionName: String?,
        val installedVersionCode: Long?,
        val newer: List<Release>,
        /** The version that is prepared and goes in with a restart from the Store ([SystemUpdate]); [newer] is newer than that. */
        val waiting: String? = null,
        /** The latest version was tried and did not work, so it is not forced again. */
        val held: Boolean = false,
    ) {
        val installed: Boolean get() = installedVersionName != null
        val hasUpdate: Boolean get() = installed && newer.isNotEmpty()
        val forced: Boolean get() = hasUpdate && !held && newer.any { it.force }
    }

    fun state(context: Context, apps: AppReleases): State {
        val pi = Verifier.installedInfo(context, apps.packageName) ?: return State(apps, null, null, emptyList())
        return state(apps, pi.versionName ?: "", pi.longVersionCode,
            SystemUpdate.waiting(context, apps.packageName), SystemUpdate.held(context, apps.packageName))
    }

    internal fun state(apps: AppReleases, name: String, code: Long, waiting: SystemUpdate.Waiting?, held: SystemUpdate.Held?): State {
        val overCode = maxOf(code, waiting?.to ?: 0)
        val overName = if (waiting != null && waiting.to > code) waiting.name else name
        val isHeld = held?.matches(apps.latest) == true
        val newer = if (isHeld && held?.hide == true) emptyList() else apps.releases.filter { r ->
            if (r.versionCode != null) r.versionCode > overCode else Versions.compare(r.versionName, overName) > 0
        }
        return State(apps, name, code, newer, waiting?.name, isHeld)
    }

    /** Ordinary apps, then system apps, then the Store, whose own update ends this process. */
    fun turn(context: Context, pkg: String): Int = when {
        pkg == context.packageName -> 2
        SystemUpdate.isSystemApp(context, pkg) -> 1
        else -> 0
    }

    /** Install from a file, and anything else picked by hand, needs parental controls to be off. */
    fun manualInstallsAllowed(context: Context): Boolean =
        InstallAdmission.manualAllowed(runCatching { Parental.isOn(context) }.getOrNull())

    /** The one update parental controls let through: the newest release of an app that has a required one waiting. */
    fun isRequired(context: Context, release: Release): Boolean = runCatching {
        Catalog.releases.firstOrNull { it.packageName == release.packageName }
            ?.let { InstallAdmission.requiredLatest(state(context, it), release) } == true
    }.getOrDefault(false)

    fun mayInstall(context: Context, release: Release): Boolean = manualInstallsAllowed(context) || isRequired(context, release)

    private fun denied(): Nothing = throw Verifier.Rejected(Parental.INSTALLS_OFF)
    private fun noLongerRequired() = Installer.Outcome(false, "The required update is no longer applicable")

    /** Downloads, verifies and installs one manually selected release. */
    fun installRelease(context: Context, release: Release, onProgress: ((Long) -> Unit)? = null): Installer.Outcome =
        installCatalog(context, release, onProgress, false, { mayInstall(context, release) }, { denied() })

    /** This private route is used only with the fresh catalog fetched by runForced.
     * Recheck the actual installed version both before download and just before admission.
     * The latest release need not itself have a force marker: a newer required predecessor suffices.
     */
    private fun installRequired(context: Context, apps: AppReleases): Installer.Outcome {
        val release = apps.latest
        val allowed = { runCatching { InstallAdmission.requiredLatest(state(context, apps), release) }.getOrDefault(false) }
        return installCatalog(context, release, null, true, allowed, ::noLongerRequired)
    }

    private fun installCatalog(context: Context, release: Release, onProgress: ((Long) -> Unit)?, required: Boolean,
        allowed: () -> Boolean, onDenied: () -> Installer.Outcome): Installer.Outcome =
        InstallAdmission.ifAllowed(allowed, onDenied) {
            withInstallAdmission(release.packageName, release.size) { ticket ->
                InstallAdmission.ifAllowed(allowed, onDenied) {
                    withStagedApk(File(context.cacheDir, "dl")) { apk ->
                        val sha = Http.download(release.apkUrl, apk) { n ->
                            InstallWork.change(ticket, InstallWork.Phase.DOWNLOADING, n)
                            onProgress?.invoke(n)
                        }
                        InstallWork.change(ticket, InstallWork.Phase.CHECKING)
                        val checked = Verifier.check(context, apk, release.packageName, release.sha256, sha)
                        // Admission boundary: an already admitted PackageInstaller session is not canceled.
                        InstallAdmission.ifAllowed(allowed, onDenied) {
                            InstallWork.change(ticket, InstallWork.Phase.INSTALLING)
                            installThenBlock(context, apk, checked, required)
                        }
                    }
                }
            }
        }

    /** An update never lets a blocked app out. The Store's own update normally doesn't return: see [SelfUpdate]. */
    private fun installThenBlock(context: Context, apk: File, app: Verifier.Checked, required: Boolean): Installer.Outcome {
        val self = app.packageName == context.packageName
        if (SystemUpdate.isSystemApp(context, app.packageName)) return SystemUpdate.prepare(context, apk, app, required)
        if (self) {
            if (Parental.carShowing()) return Installer.Outcome(false, "The car is showing an app. Try again when it is done.")
            SelfUpdate.begin(context, app, required)
        }
        return try { Installer.install(context, apk, app.packageName) } finally {
            if (self) SelfUpdate.forget(context)
            runCatching { Parental.reconcile(context) }
        }
    }

    fun installLocal(context: Context, file: File): Installer.Outcome {
        val allowed = { manualInstallsAllowed(context) }
        // Copy first so the checked bytes are exactly the installed bytes.
        return InstallAdmission.ifAllowed(allowed, { denied() }) {
            withStagedApk(File(context.cacheDir, "local")) { apk ->
                file.inputStream().use { i -> apk.outputStream().use { o -> i.copyTo(o) } }
                val checked = Verifier.check(context, apk)
                withInstallAdmission(checked.packageName) { ticket ->
                    InstallAdmission.ifAllowed(allowed, { denied() }) {
                        InstallWork.change(ticket, InstallWork.Phase.INSTALLING)
                        installThenBlock(context, apk, checked, required = false)
                    }
                }
            }
        }
    }

    private fun withInstallAdmission(packageName: String, total: Long = 0, install: (InstallWork.Ticket) -> Installer.Outcome): Installer.Outcome {
        turns.take(packageName)?.let { return Installer.Outcome(false, it) }
        try {
            val ticket = InstallWork.begin(packageName, total)
            return try { install(ticket) } finally { InstallWork.end(ticket) }
        } finally {
            turns.done(packageName)
        }
    }

    /** Serialize manual rollback with downloads, required updates and Store self-update. */
    fun rollbackSystemUpdate(context: Context, pkg: String, version: Long): Installer.Outcome =
        withInstallAdmission(pkg) { ticket ->
            InstallWork.change(ticket, InstallWork.Phase.INSTALLING)
            SystemUpdate.rollback(context, pkg, version)
        }

    /** Background run: fetch releases and apply forced updates silently. Returns a short summary. */
    fun runForced(context: Context, shouldStop: () -> Boolean = { false }): String {
        val all = Releases.fetch()
        val summary = RequiredUpdateSummary()
        // The store last, so its own restart doesn't cut other updates short. System apps are only prepared here.
        val ordered = all.sortedBy { turn(context, it.packageName) }
        for (apps in ordered) {
            if (shouldStop()) return summary.display()
            val s = state(context, apps)
            if (!s.forced) continue
            if (shouldStop()) return summary.display()
            if (apps.packageName == context.packageName) {
                if (Parental.carShowing()) { Log.i(TAG, "the Store waits: the car is showing an app"); continue }
                // The process may end in the next line; what was done so far is kept, and SelfUpdate adds the Store.
                save(context, summary.display())
            }
            try {
                val out = installRequired(context, apps)
                Log.i(TAG, "forced ${apps.packageName} -> ${apps.latest.versionName}: ${out.message}")
                if (out.ok) summary.installed("${apps.packageName} ${apps.latest.versionName}" + if (out.restart) " (needs a restart)" else "") else summary.failed()
            } catch (e: Exception) {
                summary.failed()
                Log.w(TAG, "forced ${apps.packageName} failed", e)
            }
        }
        val result = summary.display()
        if (shouldStop()) return result
        save(context, result)
        return result.ifEmpty { "No forced updates" }
    }

    private fun save(context: Context, result: String) {
        context.getSharedPreferences("store", Context.MODE_PRIVATE).edit()
            .putLong("lastCheck", System.currentTimeMillis())
            .putString("lastForced", result)
            .commit()
    }
}
