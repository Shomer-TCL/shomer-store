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
import com.shomer.store.core.ReleaseNotes
import com.shomer.store.core.Updater
import com.shomer.store.core.StoreVisibility
import com.shomer.store.core.Verifier
import com.shomer.store.PermissionsActivity

/** The actions one app offers, as rows. Used by the app screen and the hold-OK menu. */
class AppActions(
    private val activity: Activity,
    private val refresh: () -> Unit,
) {

    private val policy = Policy(activity)
    private var uninstallPending = false

    private fun screenOpen(): Boolean = !activity.isFinishing && !activity.isDestroyed

    /** The one thing to do with an app now: update it, install it, or open it. */
    class Primary(val label: String, val run: () -> Unit)

    fun primary(e: Entry): Primary? {
        if (InstallWork.status(e.packageName) != null) return null
        val latest = e.state?.newer?.firstOrNull()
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
                val versions = e.state?.newer.orEmpty()
                versions.firstOrNull()?.let { latest -> out += Row("Install ${latest.versionName}", sizeLine(latest), onClick = { install(latest, e.label) }) }
                if (versions.size > 1) out += Row("Choose version…", "${versions.size} versions", onClick = { chooseVersion(versions, e.label, false) })
            }
            if (e.hasUpdate && rel != null) {
                out += Row(
                    "Update to ${e.state!!.newer.first().versionName}",
                    if (e.state!!.forced) "Required update" else sizeLine(e.state.newer.first()),
                    onClick = { install(e.state.newer.first(), e.label) },
                )
                val newer = e.state.newer
                if (newer.size > 1 && !Parental.isOn(activity)) {
                    out += Row("Choose version…", "${newer.size} newer versions", onClick = { chooseVersion(newer, e.label) })
                }
            }
        }
        e.state?.waiting?.let { out += Row("Restart now…", "$it is ready to go in", onClick = { askRestart(activity) }) }
        if (!Parental.isOn(activity) && !Parental.isBlocked(activity,e.packageName)) {
            if (!e.installed && rel != null) out += Row("Hide from Store", onClick = {
                if (!Parental.isOn(activity) && InstallWork.status(e.packageName) == null) {
                    StoreVisibility.hideNew(activity,e.packageName); refresh()
                }
            })
            if (e.installed && e.hasUpdate) {
                val newest = e.state!!.newer.first()
                if (e.state?.forced != true) out += Row("Hide this update", "Until a newer version is released", onClick = {
                    if (!Parental.isOn(activity) && InstallWork.status(e.packageName) == null) {
                        StoreVisibility.hideUpdate(activity,e.packageName,newest); refresh()
                    }
                })
                out += Row("Hide future updates", "Required updates still install", onClick = {
                    if (!Parental.isOn(activity) && InstallWork.status(e.packageName) == null) {
                        StoreVisibility.hideFuture(activity,e.packageName); refresh()
                    }
                })
            }
            if (e.storeUpdateHidden) out += Row("Show updates in Store", onClick = {
                if (!Parental.isOn(activity)) { StoreVisibility.showUpdates(activity,e.packageName); refresh() }
            })
        }
        if (!e.installed) return out

        if (openIntent(e.packageName) != null) {
            out += Row("Open", onClick = { open(e.packageName) })
        }
        if (e.system) {
            val choice = com.shomer.store.core.FactoryRollback.option(activity,e.packageName,e.releases)
            if (choice != null) out += Row("Remove updates…", "Restore ${choice.factoryName}", onClick = {
                ListDialog(activity, "App data may be erased. A restart is required.", listOf(
                    Row("Cancel", onClick = {}),
                    Row("Restore", "Built-in ${choice.factoryName}", onClick = {
                        val busy = BusyDialog(activity,"Restoring built-in version…").also { it.show() }
                        Bg.run(activity,{ com.shomer.store.core.FactoryRollback.remove(activity.applicationContext,choice) }) { result ->
                            busy.dismiss(); finish(result,"${e.label} restored")
                        }
                    })
                )).show()
            }) else com.shomer.store.core.FactoryRollback.unavailableReason(activity,e.packageName,e.releases)?.let {
                out += Row("Can't remove updates",it,kind = Row.Kind.TEXT)
            }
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
                out += Row(if (hidden) "Show in app menu" else "Hide from app menu", onClick = {
                    report(policy.setHidden(e.packageName, !hidden), if (hidden) "Shown in app menu" else "Hidden from app menu")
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

    private fun chooseVersion(newer: List<Release>, label: String, installed: Boolean = true) {
        ListDialog(activity, if (installed) "Update $label to" else "Install $label", newer.map { r ->
            val changes = ReleaseNotes.parse(r.body).changes
            Row(r.versionName, listOfNotNull(if (r.force) "Required" else sizeLine(r), changes.firstOrNull()).joinToString(" · "), onClick = {
                ListDialog(activity, "$label ${r.versionName}", listOf(Row(if (installed) "Update" else "Install", sizeLine(r), onClick = { install(r, label) })) +
                    changes.map { Row("", it, kind = Row.Kind.TEXT) }).show()
            })
        }).show()
    }

    /** Update all is one process-owned queue; Back and reopening never stop or duplicate it. */
    fun installAll(all: List<Entry>) {
        start(all.mapNotNull { e -> e.state?.newer?.firstOrNull()?.let { InstallWork.Request(it, e.label) } }, true)
    }

    fun install(r: Release, label: String) {
        start(listOf(InstallWork.Request(r, label)))
    }

    private fun start(plan: List<InstallWork.Request>, batch: Boolean = false) {
        if (!screenOpen()) return
        val visible = plan.filterNot { StoreVisibility.manualHidden(activity,it.release.packageName) }
        if (visible.isEmpty()) { activity.toastShort("App or update is hidden"); refresh(); return }
        when (InstallWork.start(activity.applicationContext, visible, batch)) {
            InstallWork.Start.STARTED, InstallWork.Start.ALREADY_RUNNING -> Unit
            InstallWork.Start.BUSY -> activity.toastShort("Install queue unavailable or full")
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
