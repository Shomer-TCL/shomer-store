package com.shomer.store.core

import android.app.admin.DeviceAdminService

/**
 * Keeps the Store running without being a persistent app, which Android would never update.
 *
 * Android itself holds on to this service for as long as the Store is the phone's owner: it binds to it when the
 * phone starts, again right after the Store was updated, and brings it back if the process was killed.
 *
 * It also binds to it right after the Store became the owner, and that is the moment to lock. AdminReceiver.onEnabled
 * can be too early: Android sends it when the Store becomes an admin, just before it makes it the owner, and a sweep
 * that runs in between finds that it has no right to lock anything. The next one would come up to 10 minutes later.
 */
class OwnerService : DeviceAdminService() {
    override fun onCreate() {
        super.onCreate()
        Guard.sweepAsync(this)
        parentalAsync(this)
    }
}
