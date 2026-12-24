package com.shomer.store.ui

import android.app.Activity
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.shomer.store.R
import com.shomer.store.dpad.DpadKeys
import com.shomer.store.dpad.ListKeys
import com.shomer.store.dpad.MenuKeyPress

/**
 * Base screen: a title (with optional tab pills and a status line), one list of cards,
 * and a footer naming the soft keys (left: [footer], blank when the screen has no menu; a hint;
 * right: Back). Left soft key / Menu opens [onMenu]; Up/Down move
 * one card; Left/Right go to [onLeftRight]; the right soft key is Back. While [keysBlocked] every
 * key but Back and the right soft key is swallowed (an install in progress shows on its card instead of in a dialog).
 */
abstract class ListScreen : Activity() {

    protected lateinit var header: TextView
    protected lateinit var subheader: TextView
    protected lateinit var tabBar: LinearLayout
    protected lateinit var footer: TextView
    protected lateinit var footerHint: TextView
    /** Right soft key label: that key is Back on every screen. */
    protected lateinit var footerRight: TextView
    protected lateinit var list: RecyclerView
    protected lateinit var adapter: RowAdapter
    private val menuPress = MenuKeyPress()
    protected open val continuousScroll = false
    private val holdScroll = com.shomer.store.dpad.OrdinaryHoldScroll()
    var keysBlocked = false
        set(value) {
            field = value
            if (value) { menuPress.cancel(); holdScroll.cancel() }
        }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) { menuPress.cancel(); holdScroll.cancel() }
    }

    private fun d(v: Float) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        // before any content, so TCL's MenuBar is never added
        com.shomer.store.TclMenuBar.beforeContent(this)
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.bg))
        }
        header = Ui.text(this, 17f, R.color.fg, bold = true).apply {
            setPadding(d(12f), d(8f), d(12f), d(2f))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(d(10f), d(4f), d(10f), d(2f))
            visibility = View.GONE
        }
        subheader = Ui.text(this, 12f, R.color.warn).apply {
            setPadding(d(12f), d(2f), d(12f), 0)
            maxLines = 2
            visibility = View.GONE
        }
        adapter = RowAdapter(this)
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@ListScreen)
            adapter = this@ListScreen.adapter
            itemAnimator = null
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            clipToPadding = false
            clipChildren = false
            setPadding(0, d(4f), 0, d(4f))
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(getColor(R.color.surface))
            setPadding(d(10f), d(4f), d(10f), d(4f))
        }
        footer = Ui.text(this, 12f, R.color.fg, bold = true).apply { text = "Menu" }
        footerHint = Ui.text(this, 12f, R.color.dim).apply {
            gravity = Gravity.END
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        footerRight = Ui.text(this, 12f, R.color.fg, bold = true).apply { text = "Back" }
        bar.addView(footer)
        bar.addView(footerHint, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = d(8f); marginEnd = d(8f)
        })
        bar.addView(footerRight)
        root.addView(header)
        root.addView(tabBar)
        root.addView(subheader)
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(bar)
        setContentView(root)
    }

    /** Tab pills under the title: the selected one filled with the accent. */
    protected fun setTabs(names: List<String>, selected: Int) {
        tabBar.removeAllViews()
        names.forEachIndexed { i, name ->
            val on = i == selected
            tabBar.addView(Ui.text(this, 12f, if (on) R.color.accent_fg else R.color.dim, bold = on).apply {
                text = name
                setPadding(d(3f), d(3f), d(3f), d(4f))
                gravity = Gravity.CENTER
                maxLines = 1
                background = Ui.pill(this@ListScreen, getColor(if (on) R.color.accent else R.color.bg),
                    if (on) null else getColor(R.color.chip))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginEnd = d(2f) })
        }
        tabBar.visibility = View.VISIBLE
    }

    /** Status line under the title (offline, limited…); null hides it. */
    protected fun setStatus(text: String?) {
        subheader.text = text ?: ""
        subheader.visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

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

    /** The right soft key went down on this screen, so its release counts as Back. */
    private var softRightDown = false

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_SOFT_RIGHT) {
            // The right soft key is Back, also while an install runs.
            when (event.action) {
                KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) softRightDown = true
                KeyEvent.ACTION_UP -> {
                    val press = softRightDown && !event.isCanceled
                    softRightDown = false
                    if (press) {
                        @Suppress("DEPRECATION")
                        onBackPressed()
                    }
                }
            }
            return true
        }
        // Back may leave an inline installation running; keep all other actions blocked here.
        if (keysBlocked && event.keyCode != KeyEvent.KEYCODE_BACK) return true
        if (event.keyCode != KeyEvent.KEYCODE_DPAD_UP && event.keyCode != KeyEvent.KEYCODE_DPAD_DOWN) holdScroll.cancel()
        if (ListKeys.step(list, currentFocus, event, if (continuousScroll) holdScroll else null)) return true
        if (DpadKeys.isMenu(event.keyCode)) {
            // Open on key-up only after our own key-down, so a key that closed a dialog doesn't reopen it.
            when (event.action) {
                KeyEvent.ACTION_DOWN -> menuPress.down(event.keyCode, event.deviceId, event.downTime, event.repeatCount)
                KeyEvent.ACTION_UP -> if (menuPress.up(event.keyCode, event.deviceId, event.downTime, event.isCanceled)) onMenu()
            }
            return true
        }
        if ((event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) &&
            onLeftRight(event)
        ) return true
        return super.dispatchKeyEvent(event)
    }
}
