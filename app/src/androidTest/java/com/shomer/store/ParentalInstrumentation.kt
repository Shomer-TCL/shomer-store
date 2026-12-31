package com.shomer.store

import android.app.Activity
import android.app.Instrumentation
import android.content.pm.ApplicationInfo
import android.view.KeyEvent
import com.shomer.store.core.SystemUpdate
import com.shomer.store.core.Installer
import android.content.ContentValues
import android.content.Intent
import com.shomer.store.core.Entry
import com.shomer.store.ui.AppActions
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.shomer.store.core.Parental
import com.shomer.store.core.ParentalState
import com.shomer.store.core.ParentalLock
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONArray

/** Disposable emulator only. Same-app instrumentation, no production key or real app data. */
class ParentalInstrumentation : Instrumentation() {
    /** "-e upgraded 1": Store 0.1.4's own check ran before the update and left its password, list and number. */
    private var upgraded = false
    private var rollbackOnly = false
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        upgraded = arguments?.getString("upgraded") == "1"
        rollbackOnly = arguments?.getString("rollbackOnly") == "1"
        start()
    }
    override fun onStart() {
        val result = Bundle()
        try {
            val ctx = targetContext
            if (rollbackOnly) {
                check(context.packageName == "com.shomer.store.test")
                val screen = startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
                verifyRollbackDialog(screen)
                runOnMainSync { screen.finish() }
                result.putString("stream", "PASS rollback native: base hidden, no release needed, update-only row, default Cancel, controlled failure, controlled success and restart prompt. No system package touched.\n")
                finish(Activity.RESULT_OK, result)
                return
            }
            val uri = Parental.STATE
            val resolver = ctx.contentResolver
            // The only launch fixture belongs to this ephemeral same-signed instrumentation APK.
            val dummy = context.packageName
            check(dummy == "com.shomer.store.test")
            fun verify(enabled: Boolean, blocked: Set<String>, revision: Long) {
                resolver.query(uri, null, null, null, null)!!.use { c ->
                    check(c.columnNames.contentEquals(ParentalState.columns))
                    check(c.count == 1 && c.moveToFirst())
                    check(c.getInt(0) == if (enabled) 1 else 0)
                    val arr = JSONArray(c.getString(1))
                    check((0 until arr.length()).map { arr.getString(it) }.toSet() == blocked)
                    check(c.getLong(2) == revision)
                }
            }
            if (upgraded) verify(true, setOf(dummy), 2) else verify(false, emptySet(), 0)
            val screen = startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            lateinit var actions: AppActions
            lateinit var entry: Entry
            fun verifyOpen(allowed: Boolean) = runOnMainSync {
                check((actions.openIntent(dummy) != null) == allowed)
                check(actions.rows(entry).any { it.title == "Open" } == allowed)
            }
            runOnMainSync {
                val pm = ctx.packageManager
                val info = pm.getApplicationInfo(dummy, 0)
                entry = Entry(dummy, "Test fixture", info.loadIcon(pm), "0", false, null, null)
                actions = AppActions(screen) {}
                // Prove the intent resolves only to our own synthetic activity.
                if (!upgraded) check(actions.openIntent(dummy)?.component?.packageName == dummy)
            }
            if (!upgraded) verifyRollbackDialog(screen)
            if (upgraded) {
                verifyOpen(false)
                val lock = ParentalLock.get(ctx)
                val now = lock.generation
                check(lock.isSet && now != null)
                // Its five wrong tries still make one wait, then its password opens and no other does.
                check(lock.waitLeft() > 0 && lock.check("5678", now) == ParentalLock.Answer.WAIT)
                Thread.sleep(lock.waitLeft() + 500)
                check(lock.check("5678", now) == ParentalLock.Answer.RIGHT)
                check(lock.check("1234", now) == ParentalLock.Answer.WRONG)
                Parental.change(ctx) { it.copy(on = false) }
                // The old file still says on; it is brought over once only.
                check(ctx.getSharedPreferences("ordinary_parental", 0).getBoolean("enabled", false))
                verify(false, setOf(dummy), 3)
                verifyOpen(true)
                runOnMainSync { screen.finish() }
                result.putString("stream", "PASS update from Store 0.1.4: password, wait, switch, list and number kept.\n")
                finish(Activity.RESULT_OK, result)
                return
            }
            verifyOpen(true)
            val changed = CountDownLatch(1)
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) { changed.countDown() }
            }
            resolver.registerContentObserver(uri, false, observer)
            try {
                // Not device owner here: On is refused by the screen's way in, and nothing changes.
                check(!Parental.setOn(ctx, true))
                verify(false, emptySet(), 0)
                val car = "test.dummy.car"
                check(Parental.change(ctx) { it.copy(on = true, blocked = setOf(dummy, "com.shomer.store"), car = setOf(car)) })
                check(changed.await(5, TimeUnit.SECONDS))
                verify(true, setOf(dummy, car), 1)
                verifyOpen(false)
                check(!Parental.choose(ctx, "com.shomer.store", Parental.Choice.BLOCKED))
                verify(true, setOf(dummy, car), 1)
                check(Parental.change(ctx) { it.copy(on = false) })
                verify(false, setOf(dummy, car), 2)
                verifyOpen(true)
                val saved = ctx.getSharedPreferences("parental", 0)
                check(!saved.getBoolean("on", true) && saved.getLong("revision", 0) == 2L)
                check(saved.getStringSet("blocked", emptySet()) == setOf(dummy) && saved.getStringSet("car", emptySet()) == setOf(car))
            } finally { resolver.unregisterContentObserver(observer); runOnMainSync { screen.finish() } }
            check(runCatching { resolver.insert(uri, ContentValues()) }.isFailure)
            check(runCatching { resolver.update(uri, ContentValues(), null, null) }.isFailure)
            check(runCatching { resolver.delete(uri, null, null) }.isFailure)
            for (method in listOf("write", "list", "car_open", "car_closed"))
                check(runCatching { resolver.call(uri, method, null, null) }.isFailure)
            val lock = ParentalLock.get(ctx)
            check(!lock.isSet)
            check(lock.set("1234", false, null))
            val gen = lock.generation
            check(gen != null)
            check(lock.check("1234", gen) == ParentalLock.Answer.RIGHT)
            check(lock.set("5678", false, gen))
            check(lock.check("1234", gen) == ParentalLock.Answer.NOT_SAVED)
            val newer = lock.generation
            repeat(5) { check(lock.check("0000", newer) == ParentalLock.Answer.WRONG) }
            check(lock.waitLeft() > 0)
            check(ParentalLock.get(ctx).check("5678", newer) == ParentalLock.Answer.WAIT)
            result.putString("stream", "PASS parental provider: defaults, exact schema, notification, durable revision, On refused without device owner, protected package, off retains choices, actual synthetic Open intent/row gating, read only, password change and persisted cooldown.\n")
            finish(Activity.RESULT_OK, result)
        } catch (t: Throwable) {
            result.putString("stream", "FAIL parental provider: " + t.javaClass.simpleName + " " + t.message)
            finish(Activity.RESULT_CANCELED, result)
        }
    }

    /** Native Store row/dialog test with synthetic installed-system flags and controlled
     * platform outcomes. Never submits an uninstall or a restart on the emulator.
     */
    private fun verifyRollbackDialog(screen: MainActivity) {
        val fixtureFlags = ApplicationInfo.FLAG_INSTALLED or ApplicationInfo.FLAG_SYSTEM
        var flags = fixtureFlags
        var calls = 0
        var succeeds = false
        lateinit var actions: AppActions
        lateinit var fixture: Entry
        runOnMainSync {
            fixture = Entry("com.android.phone", "TeleService fixture",
                screen.getDrawable(android.R.drawable.sym_def_app_icon)!!, "2", true, null, null)
            actions = AppActions(screen, {},
                { pkg -> if (SystemUpdate.rollbackTarget(pkg, flags)) 2L else null },
                { pkg, version ->
                    check(pkg == fixture.packageName && version == 2L)
                    calls++
                    Installer.Outcome(succeeds, if (succeeds) "ROM version restored" else "Fixture refused",
                        restart = succeeds)
                })
            // Installed system base, no catalog release: no action until an update exists.
            check(actions.rows(fixture).none { it.title == "Uninstall updates" })
            flags = flags or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            check(actions.rows(fixture).none { it.title == "Uninstall" })
        }
        fun open() {
            runOnMainSync { actions.rows(fixture).single { it.title == "Uninstall updates" }.onClick!!.invoke() }
            waitForIdleSync()
        }
        fun key(code: Int) { sendKeyDownUpSync(code); waitForIdleSync() }
        fun contains(needle: String): Boolean {
            fun find(node: android.view.accessibility.AccessibilityNodeInfo?): Boolean {
                if (node == null) return false
                if (node.text?.toString()?.contains(needle) == true) return true
                return (0 until node.childCount).any { find(node.getChild(it)) }
            }
            repeat(30) {
                if (find(uiAutomation.rootInActiveWindow)) return true
                Thread.sleep(150)
            }
            return false
        }
        open()
        check(contains("App data may be lost"))
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        check(calls == 0) // Default focus Cancel.
        open()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        check(contains("Fixture refused"))
        check(calls == 1)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        succeeds = true
        open()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        check(contains("ROM version restored"))
        check(contains("Restart now"))
        check(calls == 2)
        key(KeyEvent.KEYCODE_BACK) // Never reboot the fixture.
    }
}
