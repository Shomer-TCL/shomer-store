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

/**
 * A key-driven list dialog used for menus and confirmations. Picking a row closes the
 * dialog first, then runs the row's action. Back or the left soft key closes it.
 */
class ListDialog(context: Context, private val heading: String?, private val rows: List<Row>) :
    Dialog(context, R.style.StoreDialog) {

    private lateinit var list: RecyclerView

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 6f, context.resources.displayMetrics).toInt()
        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        if (!heading.isNullOrEmpty()) {
            root.addView(TextView(context).apply {
                text = heading
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTextColor(context.getColor(R.color.fg))
                setPadding(pad, pad, pad, pad)
            })
        }
        val adapter = RowAdapter(context)
        adapter.submit(rows.map { row ->
            row.copy(
                onClick = row.onClick?.let { action -> { dismiss(); action() } },
                onHold = null,
            )
        })
        list = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            this.adapter = adapter
            itemAnimator = null
        }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(root)
        window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        ListKeys.focusFirst(list)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (ListKeys.step(list, currentFocus, event)) return true
        if (DpadKeys.isMenu(event.keyCode)) {
            if (event.action == KeyEvent.ACTION_UP) dismiss()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    companion object {
        fun confirm(context: Context, question: String, yes: String, onYes: () -> Unit) {
            ListDialog(context, question, listOf(Row(yes, onClick = onYes), Row("Cancel", onClick = {}))).show()
        }
    }
}
