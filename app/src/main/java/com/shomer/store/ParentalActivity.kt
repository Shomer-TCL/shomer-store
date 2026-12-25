package com.shomer.store

import android.app.Dialog
import android.os.Bundle
import com.shomer.store.core.Catalog
import com.shomer.store.core.Entry
import com.shomer.store.core.Parental
import com.shomer.store.core.Parental.Choice
import com.shomer.store.core.ParentalLock
import com.shomer.store.core.ParentalState
import com.shomer.store.core.Policy
import com.shomer.store.ui.Bg
import com.shomer.store.ui.BusyDialog
import com.shomer.store.ui.ListDialog
import com.shomer.store.ui.ListScreen
import com.shomer.store.ui.PasswordDialog
import com.shomer.store.ui.Row
import com.shomer.store.ui.toastShort

/**
 * Parental controls: the switch, then every app with its choice. Nothing shows before the right password (the
 * first time a new one is set, typed twice), and leaving the screen or the screen going off closes it again.
 */
class ParentalActivity : ListScreen() {
    private var open = false
    private var password: Dialog? = null
    private var pages: List<App> = emptyList()
    private var always = ""

    private class App(val pkg: String, val name: String, val entry: Entry?, val choice: Choice)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        header.text = "Parental controls"
        soft.set("", "", "")
        val first = !ParentalLock.get(this).isSet
        password = PasswordDialog.ask(this, onCancel = ::finish) {
            open = true
            load()
            if (first) howItWorks()
        }
    }

    override fun onStop() {
        super.onStop()
        open = false
        password?.dismiss()
        finish()
    }

    private fun load() {
        Bg.run(this, {
            val all = Catalog.build(this, showSystem = true).filter { it.installed }.associateBy { it.packageName }
            val launchable = Parental.launchable(this)
            val apps = all.values.filter { listed(it.packageName, launchable) }
                .map { App(it.packageName, it.label, it, Parental.choice(this, it.packageName)) }
            // A choice for an app that was taken off stays, so putting it back does not get round it.
            val gone = (Parental.recorded(this) - all.keys).sorted().map { pkg ->
                App(pkg, Catalog.releases.firstOrNull { it.packageName == pkg }?.displayName ?: pkg, null, Parental.choice(this, pkg))
            }
            val fixed = all.values.filter { it.packageName in launchable && !listed(it.packageName, launchable) }.map { it.label }.distinct()
            Triple(apps, gone, fixed)
        }) { res ->
            if (!open) return@run
            val found = res.getOrNull()
            if (found == null) {
                showRows(listOf(Row("Could not list the apps", "Something went wrong on the phone.", kind = Row.Kind.NOTICE, onClick = ::load)), 0)
                return@run
            }
            val (apps, gone, fixed) = found
            val held = pages.getOrNull(focusedPosition() - 1)?.pkg
            pages = apps + gone
            always = fixed.joinToString(", ")
            draw(held)
        }
    }

    /** Store 0.1.4 also let Clock and Contacts be blocked: such a choice stays, and can be taken back here. Car has no
     *  place in the launcher, as it shows only in the car, and can be blocked all the same. */
    private fun listed(pkg: String, launchable: Set<String>) =
        pkg in Parental.recorded(this) || (pkg in launchable || pkg == ParentalState.CAR_APP) && Parental.blockable(this, pkg)

    /** [held]: the app the ring is on. It stays there when apps came or went meanwhile, or the next OK would be for another app. */
    private fun draw(held: String?) {
        val on = Parental.isOn(this)
        setStatus(when {
            !on && pages.any { it.choice != Choice.ALLOWED } -> "Off: nothing is blocked now. Your choices are kept."
            on && pages.any { it.pkg == ParentalState.CAR_APP && it.choice != Choice.ALLOWED } -> "Car is blocked, so only-in-the-car apps are too."
            else -> null
        })
        val rows = mutableListOf(Row(
            "Parental controls",
            if (on) "Installs and updates are off, except required ones" else "Turn on to block apps, installs and updates",
            badge = if (on) "On" else "Off",
            onClick = ::flip,
        ))
        rows += pages.map { app ->
            Row(app.name, if (app.entry == null) "Not on the phone" else app.entry.installedVersion, app.entry?.icon,
                app.choice.chip, onClick = { choose(app) })
        }
        if (always.isNotEmpty()) rows += Row("Always allowed", "$always. The phone needs these.", kind = Row.Kind.TEXT)
        val at = if (held == null) -1 else pages.indexOfFirst { it.pkg == held }
        showRows(rows, if (at >= 0) at + 1 else focusedPosition())
    }

    override fun onRowFocused(position: Int) {
        if (!open) return
        val action = when {
            position == 0 -> if (Parental.isOn(this)) "Turn off" else "Turn on"
            adapter.rowAt(position)?.onClick != null -> "Change"
            else -> ""
        }
        soft.set("Menu", if (action.isEmpty()) "" else "Select", action)
    }

    private fun flip() {
        val on = !Parental.isOn(this)
        if (on && !Policy(this).isDeviceOwner) {
            message("Can't turn on: the Store does not have the right to block apps on this phone.")
            return
        }
        val go = { change(if (on) "Turning on…" else "Turning off…", if (on) "Parental controls are on" else "Parental controls are off") { Parental.setOn(this, on) } }
        if (on) go() else ListDialog.confirm(this, "Turn off parental controls? All apps open again, and installs and updates work.", "Turn off") { go() }
    }

    private fun choose(app: App) {
        val why = mapOf(
            Choice.ALLOWED to "Works as usual",
            Choice.BLOCKED to when (app.pkg) {
                ParentalState.MESSAGES -> "Can't be opened, no alerts; new texts are kept"
                ParentalState.CAR_APP -> "Nothing opens in the car, only-in-the-car apps too"
                else -> "Gone from the phone and the car; its data stays"
            },
            Choice.CAR to "Gone from the phone; opens in the car if it is in the car's apps",
        )
        ListDialog(this, app.name, Parental.offered(this, app.pkg, app.choice).map { c ->
            Row(c.label, why[c], badge = if (c == app.choice) "Now" else null, onClick = {
                if (c != app.choice) change("One moment…", "${app.name}: ${c.label.lowercase()}") { Parental.choose(this, app.pkg, c) }
            })
        }).show()
    }

    /** Hiding and showing apps takes a moment each. The controls being off is not a failure of a choice. */
    private fun change(doing: String, done: String, work: () -> Boolean) {
        val busy = BusyDialog(this, doing).also { it.show() }
        Bg.run(this, work) { res ->
            busy.dismiss()
            if (res.getOrDefault(false) || !Policy(this).isDeviceOwner) toastShort(done)
            else message("The phone did not accept all of this. Look through the list and try again.")
            load()
        }
    }

    private fun message(text: String) = ListDialog(this, text, listOf(Row("OK", onClick = {}))).show()

    override fun onMenu() {
        if (!open) return
        val rows = mutableListOf(Row(if (Parental.isOn(this)) "Turn off" else "Turn on", onClick = ::flip))
        rows += Row("Change password", "Asks for the present one first", onClick = {
            password = PasswordDialog.change(this) { toastShort("Password changed") }
        })
        if (pages.any { it.choice != Choice.ALLOWED }) rows += Row("Allow all apps", onClick = {
            ListDialog.confirm(this, "Allow every app again?", "Allow all") { change("One moment…", "All apps are allowed") { Parental.allowAll(this) } }
        })
        rows += Row("How it works", onClick = ::howItWorks)
        ListDialog(this, "Menu", rows).show()
    }

    private fun howItWorks() = ListDialog(this, "How it works", listOf(
        Row("Choose", "Set each app to Allowed, Blocked or Only in the car, then turn the controls on.", kind = Row.Kind.TEXT),
        Row("Blocked", "The app is gone from the phone: not in the launcher, no notifications, nothing can open it. Its data stays.", kind = Row.Kind.TEXT),
        Row("Only in the car", "Blocked on the phone. Opens in the car once you add it in Settings, Car apps.", kind = Row.Kind.TEXT),
        Row("While on", "Installs and updates are off, except required updates. Removing an app asks for the password.", kind = Row.Kind.TEXT),
        Row("Turned off", "Everything opens and updates again. Your choices and password are kept.", kind = Row.Kind.TEXT),
    )).show()
}
