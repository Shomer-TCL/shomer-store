package com.shomer.store.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.text.format.Formatter
import com.shomer.store.core.Config
import com.shomer.store.core.Entry
import com.shomer.store.core.Installer
import com.shomer.store.core.InstallWork
import com.shomer.store.core.Parental
import com.shomer.store.core.Policy
import com.shomer.store.core.Release
import com.shomer.store.core.Updater
import com.shomer.store.core.SystemUpdate
import com.shomer.store.core.Verifier
import com.shomer.store.PermissionsActivity

/** The actions one app offers, as rows. Used by the app screen and the hold-OK menu. */
class AppActions internal constructor(
    private val activity: Activity,
    private val refresh: () -> Unit,
    private val rollbackEligible: (String) -> Long?,
    private val performRollback: (String, Long) -> Installer.Outcome,
) {
    constructor(activity: Activity, refresh: () -> Unit) : this(activity, refresh,
        { pkg -> SystemUpdate.rollbackVersion(activity, pkg) },
        { pkg, version -> Updater.rollbackSystemUpdate(activity.applicationContext, pkg, version) })

    private val policy = Policy(activity)
    private var uninstallPending = false

    private fun screenOpen(): Boolean = !activity.isFinishing && !activity.isDestroyed

    /** The one thing to do with an app now: update it, install it, or open it. */
    class Primary(val label: String, val run: () -> Unit)

    fun primary(e: Entry): Primary? {
        if (InstallWork.status(e.packageName) != null) return null
        val latest = e.releases?.latest
        return when {
            latest != null && (e.hasUpdate || !e.installed) && !installsOff(e) ->
                Primary(if (e.installed) "Update" else "Install") { install(latest, e.label) }
            e.state?.waiting != null -> Primary("Restart") { askRestart(activity) }
            e.installed && openIntent(e.packageName) != null -> Primary("Open") { open(e.packageName) }
            else -> null
        }
    }

    /** Parental controls turn installs and updates off, all but a required update. */
    private fun installsOff(e: Entry) = Parental.isOn(activity) && e.state?.forced != true

    /** Why there is no Install or Update here, when parental controls are the reason. */
    fun whyOff(e: Entry): String? =
        if (e.releases != null && (e.hasUpdate || !e.installed) && installsOff(e)) Parental.INSTALLS_OFF else null

    fun badge(e: Entry): String = when {
        e.state?.forced == true -> "Required"
        e.hasUpdate -> "Update"
        e.state?.waiting != null -> "Waiting"
        !e.installed -> "New"
        else -> "Installed"
    }

    fun rows(e: Entry): List<Row> {
        InstallWork.status(e.packageName)?.let { return listOf(Row(it.line(activity), kind = Row.Kind.TEXT)) }
        val out = mutableListOf<Row>()
        val self = activity.packageName
        val protected = Config.isProtected(e.packageName, self)
        val rel = e.releases

        val off = whyOff(e)
        if (off != null) {
            out += Row(if (e.installed) "Update is off" else "Install is off", off)
        } else {
            if (!e.installed && rel != null) {
                out += Row("Install ${rel.latest.versionName}", sizeLine(rel.latest), onClick = { install(rel.latest, e.label) })
            }
            if (e.hasUpdate && rel != null) {
                out += Row(
                    "Update to ${rel.latest.versionName}",
                    if (e.state!!.forced) "Required update" else sizeLine(rel.latest),
                    onClick = { install(rel.latest, e.label) },
                )
                val newer = e.state.newer
                if (newer.size > 1 && !Parental.isOn(activity)) {
                    out += Row("Choose version…", "${newer.size} newer versions", onClick = { chooseVersion(newer, e.label) })
                }
            }
        }
        e.state?.waiting?.let { out += Row("Restart now…", "$it is ready to go in", onClick = { askRestart(activity) }) }
        if (!e.installed) return out

        if (openIntent(e.packageName) != null) {
            out += Row("Open", onClick = { open(e.packageName) })
        }
        val rollbackVersion = rollbackEligible(e.packageName)
        if (rollbackVersion != null) {
            out += Row("Uninstall updates", "Restore the ROM version", onClick = {
                val target = if (e.packageName == "com.android.phone") "TeleService" else "WebView"
                ListDialog(activity, "Restore ROM $target?\nApp data may be lost.", listOf(
                    Row("Cancel", onClick = {}),
                    Row("Uninstall updates", "Restart required", onClick = { rollback(e, rollbackVersion) }),
                )).show()
            })
        }
        if (!protected && !e.system) {
            out += Row("Uninstall", onClick = {
                ListDialog.confirm(activity, "Uninstall ${e.label}?", "Uninstall") {
                    // Taking an app off is behind the same password while the controls are on.
                    if (Parental.isOn(activity)) PasswordDialog.ask(activity) { uninstall(e) } else uninstall(e)
                }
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
                        if (InstallWork.status(e.packageName) == null) { report(policy.setEnabled(e.packageName, false), "Disabled"); refresh() }
                    }
                } else {
                    report(policy.setEnabled(e.packageName, true), "Enabled"); refresh()
                }
            })
            out += Row("Clear data", onClick = {
                ListDialog.confirm(activity, "Delete all data of ${e.label}?", "Clear data") {
                    if (InstallWork.status(e.packageName) != null) return@confirm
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
        return out.map { row -> row.copy(onClick = row.onClick?.let { action ->
            { if (InstallWork.status(e.packageName) == null) action() else activity.toastShort("Install in progress") }
        }) }
    }

    fun sizeLine(r: Release): String? =
        if (r.size > 0) Formatter.formatShortFileSize(activity, r.size) else null

    private fun chooseVersion(newer: List<Release>, label: String) {
        ListDialog(activity, "Update $label to", newer.map { r ->
            Row(r.versionName, if (r.force) "Required" else sizeLine(r), onClick = { install(r, label) })
        }).show()
    }

    /** Update all is one process-owned queue; Back and reopening never stop or duplicate it. */
    fun installAll(all: List<Entry>) {
        start(all.mapNotNull { e -> e.releases?.latest?.let { InstallWork.Request(it, e.label) } }, true)
    }

    fun install(r: Release, label: String) {
        start(listOf(InstallWork.Request(r, label)))
    }

    private fun start(plan: List<InstallWork.Request>, batch: Boolean = false) {
        if (!screenOpen()) return
        when (InstallWork.start(activity.applicationContext, plan, batch)) {
            InstallWork.Start.STARTED, InstallWork.Start.ALREADY_RUNNING -> Unit
            InstallWork.Start.BUSY -> activity.toastShort("Another install is in progress")
        }
    }

    internal fun reportInstallNotice(n: InstallWork.Notice) {
        when (n) {
            is InstallWork.Notice.Single -> finish(n.result, "${n.request.label} ${n.request.release.versionName} installed")
            is InstallWork.Notice.Batch -> {
                if (n.restart) askRestart(activity, failed = n.failed.joinToString(", ").ifEmpty { null })
                else if (n.failed.isEmpty()) activity.toastShort("All apps updated")
                else message("Not updated", n.failed.joinToString(", "))
                refresh()
            }
        }
    }

    private fun rollback(e: Entry, version: Long) {
        if (uninstallPending || !screenOpen() || InstallWork.status(e.packageName) != null) return
        uninstallPending = true
        val busy = BusyDialog(activity, "Restoring ROM version…").also { it.show() }
        Bg.run(activity, { performRollback(e.packageName, version) }) { res ->
            uninstallPending = false
            busy.dismiss()
            if (res.getOrNull()?.restart == true) {
                SystemUpdate.takeNotice(activity.applicationContext)
                askRestart(activity, "ROM version restored. Restart to finish.")
                refresh()
            } else finish(res, "ROM version restored")
        }
    }

    private fun uninstall(e: Entry) {
        if (uninstallPending || !screenOpen() || InstallWork.status(e.packageName) != null) return
        uninstallPending = true
        val busy = BusyDialog(activity, "Removing ${e.label}…").also { it.show() }
        Bg.run(activity, { Parental.uninstall(activity.applicationContext, e.packageName) }) { res ->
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
            res.getOrNull()?.restart == true -> askRestart(activity)
            res.getOrNull()?.ok == true -> activity.toastShort(okText)
            else -> message("Failed", res.getOrNull()?.message ?: "Unknown error")
        }
        refresh()
    }

    private fun message(heading: String, text: String) {
        ListDialog(activity, "$heading: $text", listOf(Row("OK", onClick = {}))).show()
    }

    /** The app's own start screen, or null when there is none or [OpenRules] keeps it closed. */
    internal fun openIntent(pkg: String): Intent? {
        if (Parental.isBlocked(activity, pkg)) return null
        val pm = activity.packageManager
        val intent = pm.getLaunchIntentForPackage(pkg) ?: return null
        val screen = intent.resolveActivityInfo(pm, 0)
        return intent.takeIf { OpenRules.mayOpen(pkg, screen?.packageName, screen?.targetActivity ?: screen?.name, activity.packageName) }
    }

    private fun open(pkg: String) {
        if (!screenOpen() || InstallWork.status(pkg) != null) return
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
