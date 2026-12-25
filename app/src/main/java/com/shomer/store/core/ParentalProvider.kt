package com.shomer.store.core

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import org.json.JSONArray

/**
 * What Car, the Launcher and Settings may ask about parental controls: which apps to leave out, and (Car only)
 * to let an only-in-the-car app out while the car shows it. Nothing here can change a choice or the switch.
 *
 * Two ways to ask, at one address. [query] of /state is what Home has read since 0.1.6; only-in-the-car apps are
 * in its list, for on the phone they are blocked. [call] also tells the two apart and serves the car. Android asks
 * for the signature permission before either, and [call] looks at the caller itself too.
 */
class ParentalProvider : ContentProvider() {
    private companion object {
        const val CAR = "com.shomer.aare"
        val READERS = setOf(CAR, "com.shomer.launcher", "com.shomer.settings")
    }

    override fun onCreate() = true

    override fun getType(uri: Uri): String {
        require(uri == Parental.STATE)
        return "vnd.android.cursor.item/vnd.com.shomer.store.parental"
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        require(uri == Parental.STATE && selection == null && selectionArgs == null && sortOrder == null)
        val columns = ParentalState.columns
        require(projection == null || projection.contentEquals(columns))
        val c = requireNotNull(context)
        val s = Parental.state(c)
        return MatrixCursor(columns, 1).apply {
            addRow(arrayOf(if (s.on) 1 else 0, JSONArray(s.recorded.sorted()).toString(), s.revision))
            setNotificationUri(c.contentResolver, uri)
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val c = requireNotNull(context)
        val caller = caller()
        // Checked above by who is calling; the rest runs as the Store itself.
        val identity = Binder.clearCallingIdentity()
        try {
            return when (method) {
                "list" -> Bundle().apply {
                    val s = Parental.state(c)
                    putBoolean("on", s.on)
                    putStringArrayList("blocked", ArrayList(s.blocked))
                    putStringArrayList("car", ArrayList(s.car))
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
                else -> throw UnsupportedOperationException("Read only")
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

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("Read only")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("Read only")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("Read only")
}
