package com.shomer.store.core

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Bundle

/**
 * What Car, the Launcher and Settings may ask about parental controls: which apps to leave out, and (Car only)
 * to let an only-in-the-car app out while the car shows it. Nothing here can change a choice or the switch.
 */
class ParentalProvider : ContentProvider() {
    private companion object {
        const val CAR = "com.shomer.aare"
        val READERS = setOf(CAR, "com.shomer.launcher", "com.shomer.settings")
    }

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val c = context ?: return null
        val caller = caller()
        // Checked above by who is calling; the rest runs as the Store itself.
        val identity = Binder.clearCallingIdentity()
        try {
            return when (method) {
                "list" -> Bundle().apply {
                    putBoolean("on", Parental.isOn(c))
                    putStringArrayList("blocked", ArrayList(Parental.blocked(c)))
                    putStringArrayList("car", ArrayList(Parental.carOnly(c)))
                }
                "car_open" -> {
                    if (caller != CAR) throw SecurityException("Only the Car app")
                    val token = extras?.getBinder("token")
                    Bundle().apply { putBoolean("ok", arg != null && token != null && Parental.carOpen(c, arg, token)) }
                }
                "car_closed" -> {
                    if (caller != CAR) throw SecurityException("Only the Car app")
                    Parental.carClosed(c)
                    Bundle.EMPTY
                }
                else -> null
            }
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    /** The one package behind the calling uid, when it is one of ours and signed with the Store's key. */
    private fun caller(): String {
        val pm = context!!.packageManager
        val name = pm.getPackagesForUid(Binder.getCallingUid())?.singleOrNull() ?: throw SecurityException("Not allowed")
        if (name !in READERS || pm.checkSignatures(name, context!!.packageName) != PackageManager.SIGNATURE_MATCH) {
            throw SecurityException("Not allowed")
        }
        return name
    }

    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}
