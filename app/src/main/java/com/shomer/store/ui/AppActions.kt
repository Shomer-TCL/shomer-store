package com.shomer.store.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.text.format.Formatter
import com.shomer.store.core.Config
import com.shomer.store.core.Entry
import com.shomer.store.core.Installer
import com.shomer.store.core.Parental
import com.shomer.store.core.Policy
import com.shomer.store.core.Release
import com.shomer.store.core.Updater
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

    /** The one thing to do with an app now: update it, install it, or open it. */
    class Primary(val label: String, val run: () -> Unit)

    fun primary(e: Entry): Primary? {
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
        e.state?.waiting?.let { out += Row("Restart now…", "$it goes in when the phone restarts", onClick = { askRestart(activity) }) }
        if (!e.installed) return out

        if (openIntent(e.packageName) != null) {
            out += Row("Open", onClick = { open(e.packageName) })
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

    fun sizeLine(r: Release): String? =
        if (r.size > 0) Formatter.formatShortFileSize(activity, r.size) else null

    private fun chooseVersion(newer: List<Release>, label: String) {
        ListDialog(activity, "Update $label to", newer.map { r ->
            Row(r.versionName, if (r.force) "Required" else sizeLine(r), onClick = { install(r, label) })
        }).show()
    }

    /** One after another; an app that fails is named at the end and the rest go on. */
    fun installAll(all: List<Entry>) {
        val failed = mutableListOf<String>()
        var restart = false
        fun next(i: Int) {
            if (!screenOpen()) return
            val e = all.getOrNull(i)
            if (e == null) {
                if (restart) askRestart(activity, failed = failed.joinToString(", ").ifEmpty { null })
                else if (failed.isEmpty()) activity.toastShort("All apps updated")
                else message("Not updated", failed.joinToString(", "))
                refresh()
                return
            }
            install(e.releases!!.latest, e.label) { out ->
                if (out?.ok != true) failed += e.label
                if (out?.restart == true) restart = true
                next(i + 1)
            }
        }
        next(0)
    }

    /** [then] takes the place of the message at the end (used by [installAll]). */
    fun install(r: Release, label: String, then: ((Installer.Outcome?) -> Unit)? = null) {
        if (installPending || !screenOpen()) return
        if (!Updater.mayInstall(activity, r)) {
            if (then != null) return then(null)
            message("Not installed", Parental.INSTALLS_OFF)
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
                Updater.installRelease(app, r, onProgress = { n ->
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
                })
            }) { res ->
                installPending = false
                screen?.keysBlocked = false
                inline(r.packageName, null, null)
                if (then != null) then(res.getOrNull()) else finish(res, "$label ${r.versionName} installed")
            }
            return
        }
        val busy = BusyDialog(activity, "Downloading $label ${r.versionName}…").also { it.show() }
        Bg.run(activity, {
            Updater.installRelease(activity, r, onProgress = { n ->
                activity.runOnUiThread {
                    if (screenOpen()) busy.update("Downloading $label… ${Formatter.formatShortFileSize(activity, n)}")
                }
            })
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
