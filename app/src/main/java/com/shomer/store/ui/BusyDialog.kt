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
        val d = { v: Float -> Ui.dp(context, v) }
        val root = android.widget.LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(d(16f), d(16f), d(16f), d(16f))
        }
        label = Ui.text(context, 15f, R.color.fg, bold = true).apply { text = message }
        root.addView(label)
        root.addView(Ui.bar(context).apply { isIndeterminate = true },
            android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, d(4f)).apply { topMargin = d(12f) })
        setContentView(root)
        Look.paintDialog(this)
        window?.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
        setCancelable(false)
    }

    fun update(text: String) { if (::label.isInitialized) label.text = text }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = true
}
