package com.shomer.store.core

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import org.json.JSONArray

/** Signature-protected state for the current Android user; no password material or write interface. */
class OrdinaryParentalProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri): String {
        require(uri == OrdinaryParentalState.URI)
        return "vnd.android.cursor.item/vnd.com.shomer.store.parental"
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        require(uri == OrdinaryParentalState.URI && selection == null && selectionArgs == null && sortOrder == null)
        val columns = OrdinaryParentalState.columns
        require(projection == null || projection.contentEquals(columns))
        val ctx = requireNotNull(context)
        val s = OrdinaryParentalState.read(ctx)
        return MatrixCursor(columns, 1).apply {
            addRow(arrayOf(if (s.enabled) 1 else 0, JSONArray(s.blocked.sorted()).toString(), s.revision))
            setNotificationUri(ctx.contentResolver, uri)
        }
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("Read only")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("Read only")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("Read only")
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? = throw UnsupportedOperationException("Read only")
}
