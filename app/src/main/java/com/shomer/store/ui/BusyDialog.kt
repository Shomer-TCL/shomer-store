package com.shomer.store.ui

import android.app.Dialog
import android.content.Context
import android.util.TypedValue
import android.view.KeyEvent
import android.widget.TextView
import com.shomer.store.R

/** A small "working…" box that keys can't close; the work closes it. */
class BusyDialog(context: Context, private val message: String) : Dialog(context, R.style.StoreDialog) {
    private lateinit var label: TextView

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 12f, context.resources.displayMetrics).toInt()
        label = TextView(context).apply {
            text = message
            setTextColor(context.getColor(R.color.fg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(pad, pad, pad, pad)
        }
        setContentView(label)
        setCancelable(false)
    }

    fun update(text: String) { if (::label.isInitialized) label.text = text }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = true
}
