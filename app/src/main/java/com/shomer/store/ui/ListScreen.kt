package com.shomer.store.ui

import android.app.Activity
import android.os.Bundle
import android.util.TypedValue
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.shomer.store.R
import com.shomer.store.dpad.DpadKeys
import com.shomer.store.dpad.ListKeys

/**
 * Base screen: a header line, one list, and a footer that names the soft keys.
 * Left soft key / Menu opens [onMenu]; Up/Down move one row; Left/Right go to [onLeftRight].
 */
abstract class ListScreen : Activity() {

    protected lateinit var header: TextView
    protected lateinit var footer: TextView
    protected lateinit var list: RecyclerView
    protected lateinit var adapter: RowAdapter
    private var menuDown = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = dp(4)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        header = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(getColor(R.color.fg))
            setBackgroundColor(getColor(R.color.header_bg))
            setPadding(pad * 2, pad, pad * 2, pad)
            maxLines = 2
        }
        adapter = RowAdapter(this)
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@ListScreen)
            adapter = this@ListScreen.adapter
            itemAnimator = null
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        footer = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(getColor(R.color.dim))
            setBackgroundColor(getColor(R.color.header_bg))
            setPadding(pad * 2, pad, pad * 2, pad)
            text = "Menu"
        }
        root.addView(header)
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(footer)
        setContentView(root)
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    /** Replace the rows and keep focus near [keepPosition] (or the first row). */
    protected fun showRows(rows: List<Row>, keepPosition: Int = focusedPosition()) {
        adapter.submit(rows)
        ListKeys.focusFirst(list, if (keepPosition < 0) 0 else keepPosition)
    }

    protected fun focusedPosition(): Int {
        val f = currentFocus ?: return -1
        val row = list.findContainingItemView(f) ?: return -1
        return list.getChildAdapterPosition(row)
    }

    protected fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    /** Menu for this screen (left soft key / Menu). */
    protected open fun onMenu() {}

    /** Left/Right on this screen; return true when handled. */
    protected open fun onLeftRight(event: KeyEvent): Boolean = false

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (ListKeys.step(list, currentFocus, event)) return true
        if (DpadKeys.isMenu(event.keyCode)) {
            // Open on key-up only after our own key-down, so a key that closed a dialog doesn't reopen it.
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) menuDown = true
            if (event.action == KeyEvent.ACTION_UP && menuDown) {
                menuDown = false
                onMenu()
            }
            return true
        }
        if ((event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) &&
            onLeftRight(event)
        ) return true
        return super.dispatchKeyEvent(event)
    }
}
