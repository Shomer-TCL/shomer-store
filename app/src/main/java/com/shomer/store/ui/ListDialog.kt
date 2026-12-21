package com.shomer.store.ui

import android.app.Dialog
import android.content.Context
import android.util.TypedValue
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.shomer.store.R
import com.shomer.store.dpad.DpadKeys
import com.shomer.store.dpad.ListKeys
import com.shomer.store.dpad.OkHoldTracker

/**
 * A key-driven list dialog used for menus and confirmations. Picking a row closes the
 * dialog first, then runs the row's action. Back or either soft key closes it.
 */
class ListDialog(context: Context, private val heading: String?, private val rows: List<Row>) :
    Dialog(context, R.style.StoreDialog) {

    private lateinit var list: RecyclerView
    private val dismissPress = OkHoldTracker()
    private var actionAccepted = false

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val d = { v: Float -> Ui.dp(context, v) }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, d(6f), 0, d(6f))
        }
        if (!heading.isNullOrEmpty()) {
            root.addView(Ui.text(context, 15f, R.color.fg, bold = true).apply {
                text = heading
                maxLines = 3
                setPadding(d(12f), d(4f), d(12f), d(6f))
            })
        }
        val adapter = RowAdapter(context, compact = true)
        adapter.submit(rows.map { row ->
            row.copy(
                onClick = row.onClick?.let { action -> { activate(action) } },
                onHold = null,
            )
        })
        list = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            this.adapter = adapter
            itemAnimator = null
            clipToPadding = false
            clipChildren = false
        }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(Ui.text(context, 11f, R.color.dim).apply {
            text = "OK select · Back close"
            setPadding(d(12f), d(4f), d(12f), 0)
        })
        setContentView(root)
        window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        ListKeys.focusFirst(list)
    }

    private fun activate(action: () -> Unit) {
        if (!isShowing || actionAccepted) return
        actionAccepted = true
        dismissPress.cancel()
        dismiss()
        action()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) dismissPress.cancel()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_SOFT_RIGHT) {
            // Same as the left soft key: close on release of our own press.
            return dismissPress.onOkKey(event, onClick = ::dismiss, onHold = null)
        }
        if (ListKeys.step(list, currentFocus, event)) return true
        if (DpadKeys.isMenu(event.keyCode)) {
            return dismissPress.onOkKey(event, onClick = ::dismiss, onHold = null)
        }
        return super.dispatchKeyEvent(event)
    }

    companion object {
        fun confirm(context: Context, question: String, yes: String, onYes: () -> Unit) {
            ListDialog(context, question, listOf(Row(yes, onClick = onYes), Row("Cancel", onClick = {}))).show()
        }
    }
}
