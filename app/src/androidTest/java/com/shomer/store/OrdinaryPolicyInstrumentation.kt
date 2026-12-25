package com.shomer.store

import android.app.Activity
import android.app.Instrumentation
import android.content.ContentValues
import android.content.Intent
import com.shomer.store.core.Entry
import com.shomer.store.ui.AppActions
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.shomer.store.core.OrdinaryParentalState as Policy
import com.shomer.store.core.ParentalLock
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONArray

/** Disposable emulator only. Same-app instrumentation, no production key or real app data. */
class OrdinaryPolicyInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    override fun onStart() {
        val result = Bundle()
        try {
            val ctx = targetContext
            val uri = Policy.URI
            val resolver = ctx.contentResolver
            // The only launch fixture belongs to this ephemeral same-signed instrumentation APK.
            val dummy = context.packageName
            check(dummy == "com.shomer.store.test")
            fun verify(enabled: Boolean, blocked: Set<String>, revision: Long) {
                resolver.query(uri, null, null, null, null)!!.use { c ->
                    check(c.columnNames.contentEquals(Policy.columns))
                    check(c.count == 1 && c.moveToFirst())
                    check(c.getInt(0) == if (enabled) 1 else 0)
                    val arr = JSONArray(c.getString(1))
                    check((0 until arr.length()).map { arr.getString(it) }.toSet() == blocked)
                    check(c.getLong(2) == revision)
                }
            }
            verify(false, emptySet(), 0)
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
                entry = Entry(dummy, "Ordinary test fixture", info.loadIcon(pm), "0", false, null, null)
                actions = AppActions(screen) {}
                // Prove the intent resolves only to our own synthetic activity.
                check(actions.openIntent(dummy)?.component?.packageName == dummy)
            }
            verifyOpen(true)
            val changed = CountDownLatch(1)
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) { changed.countDown() }
            }
            resolver.registerContentObserver(uri, false, observer)
            try {
                check(Policy.change(ctx, 0) { it.copy(enabled = true, blocked = setOf(dummy, "com.shomer.store")) })
                check(changed.await(5, TimeUnit.SECONDS))
                verify(true, setOf(dummy), 1)
                verifyOpen(false)
                check(!Policy.change(ctx, 0) { it.copy(enabled = false) })
                verify(true, setOf(dummy), 1)
                check(Policy.change(ctx, 1) { it.copy(enabled = false) })
                verify(false, setOf(dummy), 2)
                verifyOpen(true)
                val saved = ctx.getSharedPreferences("ordinary_parental", 0)
                check(!saved.getBoolean("enabled", true) && saved.getLong("revision", 0) == 2L)
                check(saved.getStringSet("blocked", emptySet()) == setOf(dummy))
            } finally { resolver.unregisterContentObserver(observer); runOnMainSync { screen.finish() } }
            check(runCatching { resolver.insert(uri, ContentValues()) }.isFailure)
            check(runCatching { resolver.update(uri, ContentValues(), null, null) }.isFailure)
            check(runCatching { resolver.delete(uri, null, null) }.isFailure)
            check(runCatching { resolver.call(uri, "write", null, null) }.isFailure)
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
            result.putString("stream", "PASS ordinary provider: defaults, exact schema, notification, durable revision, stale mutation rejection, protected package, off retains choices, actual synthetic Open intent/row gating, read only, password change and persisted cooldown.\n")
            finish(Activity.RESULT_OK, result)
        } catch (t: Throwable) {
            result.putString("stream", "FAIL ordinary provider: " + t.javaClass.simpleName + " " + t.message)
            finish(Activity.RESULT_CANCELED, result)
        }
    }
}
