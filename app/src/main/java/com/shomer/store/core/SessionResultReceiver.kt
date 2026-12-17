package com.shomer.store.core

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller

class SessionResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(Installer.EXTRA_ID, -1)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // Only happens when the store runs without its privileged permissions (not in the ROM yet):
            // show the system confirmation so testing on a plain phone still works.
            @Suppress("DEPRECATION")
            val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            if (confirm != null) {
                try {
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    return
                } catch (_: ActivityNotFoundException) {
                    // This ROM may not expose the system confirmation activity.
                } catch (_: SecurityException) {
                    // Android may refuse to launch confirmation from the receiver.
                }
            }
            Installer.deliver(id, PackageInstaller.STATUS_FAILURE, "Could not open Android's confirmation")
            return
        }
        Installer.deliver(id, status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }
}
