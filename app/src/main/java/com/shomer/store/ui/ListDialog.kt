package com.shomer.store.ui

import android.app.Dialog
import android.content.Context
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.shomer.store.R
import com.shomer.store.dpad.DpadKeys
import com.shomer.store.dpad.ListKeys
import com.shomer.store.dpad.OkHoldTracker

/**
 * A key-driven list dialog used for menus and confirmations. Picking a row closes the
 * dialog first, then runs the row's action. The right soft key does the same as OK; the left one and Back close it.
 */
class ListDialog(context: Context, private val heading: String?, private val rows: List<Row>) :
    Dialog(context, R.style.StoreDialog) {

    private lateinit var list: RecyclerView
    private lateinit var adapter: RowAdapter
    private lateinit var listKeys: ListKeys
    private val dismissPress = OkHoldTracker()
    private val mainPress = OkHoldTracker()
    private var actionAccepted = false

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val d = { v: Float -> Ui.dp(context, v) }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, d(6f), 0, 0)
        }
        if (!heading.isNullOrEmpty()) {
            root.addView(Ui.text(context, 15f, R.color.fg, bold = true).apply {
                text = heading
                maxLines = 3
                setPadding(d(12f), d(4f), d(12f), d(6f))
            })
        }
        adapter = RowAdapter(context, compact = true)
        adapter.submit(rows.map { row ->
            row.copy(
                onClick = row.onClick?.let { action -> { activate(action) } },
                onHold = null,
            )
        })
        list = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            this.adapter = this@ListDialog.adapter
            itemAnimator = null
            clipToPadding = false
            clipChildren = false
        }
        listKeys = ListKeys(list)
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(SoftBar(context).apply { set("Close", "OK", if (rows.any { it.onClick != null }) "Select" else "") },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(30f)).apply { topMargin = d(4f) })
        setContentView(root)
        Look.paintDialog(this)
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

    private fun selectFocused() {
        val row = currentFocus?.let { list.findContainingItemView(it) } ?: return
        adapter.rowAt(list.getChildAdapterPosition(row))?.onClick?.invoke()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) { dismissPress.cancel(); mainPress.cancel(); listKeys.stop() }
    }

    override fun onStop() {
        super.onStop()
        listKeys.stop()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (listKeys.onKey(currentFocus, event)) return true
        if (event.keyCode == KeyEvent.KEYCODE_SOFT_RIGHT) {
            // On release of our own press, like OK.
            return mainPress.onOkKey(event, onClick = ::selectFocused, onHold = null)
        }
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
