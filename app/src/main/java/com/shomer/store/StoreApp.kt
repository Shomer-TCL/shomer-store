package com.shomer.store

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.shomer.store.core.Config
import com.shomer.store.core.Guard
import com.shomer.store.core.Parental
import com.shomer.store.core.SelfUpdate
import com.shomer.store.core.SystemUpdate
import com.shomer.store.core.UpdateJobService
import com.shomer.store.core.parentalAsync

class StoreApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Always on: keep the TCL flip phone's MenuBar strip out of every activity's window.
        TclMenuBar.install(this)
        // Before the first sweep, or that would bring blocked apps of ours back.
        Config.heldBack = { Parental.heldBack(this) }
        SelfUpdate.onStart(this)
        SystemUpdate.onStart(this)
        Thread { com.shomer.store.core.InstallWork.resume(this) }.start()
        // OwnerService keeps the process running, so this receiver sees every install as it happens.
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                intent.data?.schemeSpecificPart?.let { Guard.checkAsync(context, it) }
                parentalAsync(context)
            }
        }, filter)
        parentalAsync(this)
        Guard.sweepAsync(this)
        Guard.schedule(this)
        UpdateJobService.schedule(this, now = false)
    }
}
