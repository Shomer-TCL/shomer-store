package com.shomer.store.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.text.format.Formatter
import com.shomer.store.core.Config
import com.shomer.store.core.Entry
import com.shomer.store.core.Installer
import com.shomer.store.core.Policy
import com.shomer.store.core.Release
import com.shomer.store.core.Updater
import com.shomer.store.core.OrdinaryParentalState
import com.shomer.store.core.Verifier
import com.shomer.store.PermissionsActivity

/** The actions one app offers, as rows. Used by the app screen and the hold-OK menu. */
class AppActions(
    private val activity: Activity,
    /** When set, install progress shows on the app's own card (pkg, progress, line) instead of a dialog. */
    private val onProgress: ((String, Int?, String?) -> Unit)? = null,
    private val refresh: () -> Unit,
) {

    private val policy = Policy(activity)
    private var installPending = false
    private var uninstallPending = false

    private fun screenOpen(): Boolean = !activity.isFinishing && !activity.isDestroyed

    fun rows(e: Entry): List<Row> {
        val out = mutableListOf<Row>()
        val self = activity.packageName
        val protected = Config.isProtected(e.packageName, self)
        val rel = e.releases

        val allowInstall = Updater.manualInstallsAllowed(activity)
        if (!allowInstall && rel != null && (!e.installed || e.state?.hasUpdate == true)) {
            out += Row("Installs and updates disabled", "Parental controls are on")
        }
        if (allowInstall && !e.installed && rel != null) {
            out += Row("Install ${rel.latest.versionName}", sizeLine(rel.latest), onClick = { install(rel.latest, e.label) })
        }
        if (allowInstall && e.installed && e.state?.hasUpdate == true && rel != null) {
            val newer = e.state.newer
            out += Row(
                "Update to ${rel.latest.versionName}",
                if (e.state.forced) "Required update" else sizeLine(rel.latest),
                onClick = { install(rel.latest, e.label) },
            )
            if (newer.size > 1) {
                out += Row("Choose version…", "${newer.size} newer versions", onClick = { chooseVersion(newer, e.label) })
            }
        }
        if (e.state?.romUpdate == true && rel != null) {
            out += Row("Comes with the ROM", "${rel.latest.versionName} is out. Android can't update this built-in app; the next ROM build brings it.")
        }
        if (!e.installed) return out

        if (openIntent(e.packageName) != null) {
            out += Row("Open", onClick = { open(e.packageName) })
        }
        if (!protected && !e.system) {
            out += Row("Uninstall", onClick = {
                ListDialog.confirm(activity, "Uninstall ${e.label}?", "Uninstall") { uninstall(e) }
            })
        }
        if (!protected) {
            out += Row("Force stop", onClick = { report(policy.forceStop(e.packageName), "Stopped") })
            if (policy.isDeviceOwner) {
                val hidden = policy.isHidden(e.packageName)
                out += Row(if (hidden) "Unhide" else "Hide", onClick = {
                    report(policy.setHidden(e.packageName, !hidden), if (hidden) "Shown again" else "Hidden")
                    refresh()
                })
            }
            val enabled = policy.isEnabled(e.packageName)
            out += Row(if (enabled) "Disable" else "Enable", onClick = {
                if (enabled) {
                    ListDialog.confirm(activity, "Disable ${e.label}?", "Disable") {
                        report(policy.setEnabled(e.packageName, false), "Disabled"); refresh()
                    }
                } else {
                    report(policy.setEnabled(e.packageName, true), "Enabled"); refresh()
                }
            })
            out += Row("Clear data", onClick = {
                ListDialog.confirm(activity, "Delete all data of ${e.label}?", "Clear data") {
                    policy.clearData(e.packageName) { result -> activity.runOnUiThread {
                        if (screenOpen()) {
                            when (result) {
                                Policy.ClearDataResult.CLEARED -> report(true, "Data cleared")
                                Policy.ClearDataResult.REQUESTED -> report(true, "Data clear requested")
                                Policy.ClearDataResult.FAILED -> report(false, "")
                            }
                            refresh()
                        }
                    } }
                }
            })
        }
        out += Row("Clear cache", onClick = { report(policy.clearCache(e.packageName), "Cache clear requested"); refresh() })
        out += Row("Permissions", onClick = {
            activity.startActivity(Intent(activity, PermissionsActivity::class.java).putExtra("pkg", e.packageName))
        })
        return out
    }

    private fun sizeLine(r: Release): String? =
        if (r.size > 0) Formatter.formatShortFileSize(activity, r.size) else null

    private fun chooseVersion(newer: List<Release>, label: String) {
        ListDialog(activity, "Update $label to", newer.map { r ->
            Row(r.versionName, if (r.force) "Required" else sizeLine(r), onClick = { install(r, label) })
        }).show()
    }

    fun install(r: Release, label: String) {
        if (installPending || !screenOpen()) return
        if (!Updater.manualInstallsAllowed(activity)) {
            message("Not installed", "Installs and updates are disabled by parental controls")
            refresh()
            return
        }
        installPending = true
        val inline = onProgress
        if (inline != null) {
            val screen = activity as? ListScreen
            screen?.keysBlocked = true
            inline(r.packageName, -1, "Starting…")
            val app = activity.applicationContext
            Bg.run(activity, {
                Updater.installRelease(app, r) { n ->
                    activity.runOnUiThread {
                        if (!screenOpen()) return@runOnUiThread
                        val done = Formatter.formatShortFileSize(activity, n)
                        when {
                            r.size > 0 && n >= r.size -> inline(r.packageName, -1, "Installing…")
                            r.size > 0 -> inline(r.packageName, (n * 100 / r.size).toInt(),
                                "Downloading ${n * 100 / r.size}% · $done")
                            else -> inline(r.packageName, -1, "Downloading $done")
                        }
                    }
                }
            }) { res ->
                installPending = false
                screen?.keysBlocked = false
                inline(r.packageName, null, null)
                finish(res, "$label ${r.versionName} installed")
            }
            return
        }
        val busy = BusyDialog(activity, "Downloading $label ${r.versionName}…").also { it.show() }
        Bg.run(activity, {
            Updater.installRelease(activity, r) { n ->
                activity.runOnUiThread {
                    if (screenOpen()) busy.update("Downloading $label… ${Formatter.formatShortFileSize(activity, n)}")
                }
            }
        }) { res ->
            installPending = false
            busy.dismiss()
            finish(res, "$label ${r.versionName} installed")
        }
    }

    private fun uninstall(e: Entry) {
        if (uninstallPending || !screenOpen()) return
        uninstallPending = true
        val busy = BusyDialog(activity, "Removing ${e.label}…").also { it.show() }
        Bg.run(activity, { Installer.uninstall(activity, e.packageName) }) { res ->
            uninstallPending = false
            busy.dismiss()
            finish(res, "${e.label} removed")
        }
    }

    private fun finish(res: Result<Installer.Outcome>, okText: String) {
        val err = res.exceptionOrNull()
        when {
            err is Verifier.Rejected -> message("Not installed", err.message ?: "Refused")
            err != null -> message("Failed", err.message ?: err.javaClass.simpleName)
            res.getOrNull()?.ok == true -> activity.toastShort(okText)
            else -> message("Failed", res.getOrNull()?.message ?: "Unknown error")
        }
        refresh()
    }

    private fun message(heading: String, text: String) {
        ListDialog(activity, "$heading: $text", listOf(Row("OK", onClick = {}))).show()
    }

    /** The app's own start screen, or null when there is none or [OpenRules] keeps it closed. */
    private fun openIntent(pkg: String): Intent? {
        val ordinary = runCatching { OrdinaryParentalState.read(activity) }.getOrNull()
        if (ordinary == null || ordinary.enabled && pkg in ordinary.blocked) return null
        val pm = activity.packageManager
        val intent = pm.getLaunchIntentForPackage(pkg) ?: return null
        val screen = intent.resolveActivityInfo(pm, 0)
        return intent.takeIf { OpenRules.mayOpen(pkg, screen?.packageName, screen?.targetActivity ?: screen?.name, activity.packageName) }
    }

    private fun open(pkg: String) {
        if (!screenOpen()) return
        try {
            val intent = openIntent(pkg)
            if (intent == null) {
                message("Can't open app", "This app is no longer available to open.")
                refresh()
                return
            }
            activity.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            message("Can't open app", "This app is no longer available to open.")
            refresh()
        } catch (_: SecurityException) {
            message("Can't open app", "Android did not allow this app to open.")
        }
    }

    private fun report(ok: Boolean, okText: String) {
        if (ok) activity.toastShort(okText) else message("Failed", "The phone refused this action")
    }
}

fun Activity.toastShort(text: String) = android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT).show()
