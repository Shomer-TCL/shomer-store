package com.shomer.store.core

import android.app.admin.DeviceAdminService

/**
 * Keeps the Store running without being a persistent app, which Android would never update.
 *
 * Android itself holds on to this service for as long as the Store is the phone's owner: it binds to it when the
 * phone starts, again right after the Store was updated, and brings it back if the process was killed. There is
 * nothing to do in it: every start of the process puts the locks and blocks in place (see StoreApp).
 */
class OwnerService : DeviceAdminService()
