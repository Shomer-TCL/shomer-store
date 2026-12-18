package com.shomer.store.core

import android.app.admin.DeviceAdminReceiver
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Device admin / device owner component (com.shomer.store/.core.AdminReceiver). */
class AdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        Guard.sweepAsync(context)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Existing Guard reconciliation reapplies locked policy on boot and package replacement.
        Guard.sweepAsync(context)
        Guard.schedule(context)
        UpdateJobService.schedule(context, now = intent.action == Intent.ACTION_BOOT_COMPLETED)
    }
}

/** Backup for the receiver StoreApp registers at runtime (the store's process is persistent). */
class PackageReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pkg = intent.data?.schemeSpecificPart ?: return
        Guard.checkAsync(context, pkg)
    }
}

class SweepReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Guard.schedule(context)
        val pending = goAsync()
        Thread {
            try { runCatching { Guard.sweep(context.applicationContext) } } finally { pending.finish() }
        }.start()
    }
}
