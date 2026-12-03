package com.shomer.store

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.shomer.store.core.Guard
import com.shomer.store.core.UpdateJobService

class StoreApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // The process is persistent, so this receiver sees every install as it happens.
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                intent.data?.schemeSpecificPart?.let { Guard.checkAsync(context, it) }
            }
        }, filter)
        Guard.sweepAsync(this)
        Guard.schedule(this)
        UpdateJobService.schedule(this, now = false)
    }
}
