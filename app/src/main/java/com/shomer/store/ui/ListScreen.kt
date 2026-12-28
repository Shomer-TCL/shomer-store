package com.shomer.store.ui

import android.app.Activity
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.shomer.store.R
import com.shomer.store.dpad.DpadKeys
import com.shomer.store.dpad.ListKeys
import com.shomer.store.dpad.MenuKeyPress

/**
 * Base screen: a title (or a page's own [top]), optional tabs, a status line, one list of cards and the
 * soft-key bar. Left soft key / Menu opens [onMenu]; the right soft key does the main action ([onMain]);
 * Up/Down move one card, and go on while held; Left/Right go to [onLeftRight]; Back goes back. While [keysBlocked] every key but
 * Back is swallowed for an explicitly locked screen operation; catalog installs never set this flag.
 */
abstract class ListScreen : Activity() {

    protected lateinit var header: TextView
    /** Room for a page's own top (icon, name, progress) in place of the title. */
    protected lateinit var top: LinearLayout
    protected lateinit var subheader: TextView
    protected lateinit var tabBar: LinearLayout
    protected lateinit var soft: SoftBar
    protected lateinit var list: RecyclerView
    protected lateinit var adapter: RowAdapter
    private val menuPress = MenuKeyPress()
    private val mainPress = MenuKeyPress()
    private lateinit var listKeys: ListKeys
    var keysBlocked = false
        set(value) {
            field = value
            if (value) cancelPresses()
        }

    private fun cancelPresses() {
        menuPress.cancel()
        mainPress.cancel()
        if (::listKeys.isInitialized) listKeys.stop()
    }

    override fun onPause() {
        super.onPause()
        cancelPresses()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) cancelPresses()
    }

    private fun d(v: Float) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        // before any content, so TCL's MenuBar is never added
        com.shomer.store.TclMenuBar.beforeContent(this)
        super.onCreate(savedInstanceState)
        Look.refresh(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            painted { setBackgroundColor(Look.color(context, R.color.bg)) }
        }
        header = Ui.text(this, 17f, R.color.fg, bold = true).apply {
            id = R.id.screen_title
            setPadding(d(12f), d(8f), d(12f), d(6f))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        tabBar = LinearLayout(this).apply {
            id = R.id.screen_tabs
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
        }
        subheader = Ui.text(this, 12f, R.color.warn).apply {
            id = R.id.screen_status
            setPadding(d(12f), d(5f), d(12f), d(5f))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        adapter = RowAdapter(this) { onRowFocused(it) }
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@ListScreen)
            adapter = this@ListScreen.adapter
            itemAnimator = null
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            clipToPadding = false
            setHasFixedSize(true)
            setPadding(0, d(4f), 0, d(4f))
        }
        listKeys = ListKeys(list)
        soft = SoftBar(this)
        root.addView(header)
        root.addView(top)
        root.addView(tabBar)
        root.addView(subheader)
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(soft, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(30f)))
        setContentView(root)
        Look.paintPage(this)
        light = Look.light(this)
    }

    /** The look this page was last coloured in. */
    private var light = false

    /** The phone went light or dark, or another theme was chosen: everything on the screen is coloured again in place. */
    protected fun repaint() {
        Look.refresh(this)
        if (light == Look.light(this)) return
        light = Look.light(this)
        Look.paintPage(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        repaint()
    }

    override fun onStart() {
        super.onStart()
        repaint()
    }

    /** Equal tabs under the title: the open one bright with a blue line under it. */
    protected fun setTabs(names: List<String>, selected: Int) {
        tabBar.removeAllViews()
        names.forEachIndexed { i, name ->
            val on = i == selected
            tabBar.addView(Ui.text(this, 12.5f, if (on) R.color.fg else R.color.dim, bold = true).apply {
                text = name
                isSelected = on
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(0, d(4f), 0, d(8f))
                painted {
                    setTextColor(Look.color(context, if (on) R.color.fg else R.color.dim))
                    background = LayerDrawable(arrayOf(
                        ColorDrawable(Look.color(context, if (on) R.color.accent else R.color.line)), ColorDrawable(Look.color(context, R.color.bg)),
                    )).apply { setLayerInset(1, 0, 0, 0, d(if (on) 2f else 1f)) }
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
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
        // The same card can keep the focus while what it does has changed: name the soft keys again.
        list.post { list.post { focusedPosition().let { if (it >= 0) onRowFocused(it) } } }
    }

    protected fun focusedPosition(): Int {
        val f = currentFocus ?: return -1
        val row = list.findContainingItemView(f) ?: return -1
        return list.getChildAdapterPosition(row)
    }

    /** The card at [position] got the focus: the place to name what the soft keys do now. */
    protected open fun onRowFocused(position: Int) {}

    /** Menu for this screen (left soft key / Menu). */
    protected open fun onMenu() {}

    /** The main action (right soft key): what OK does on the focused card, unless the screen has a better one. */
    protected open fun onMain() {
        adapter.rowAt(focusedPosition())?.onClick?.invoke()
    }

    /** Left/Right on this screen; return true when handled. */
    protected open fun onLeftRight(event: KeyEvent): Boolean = false

    /** Runs [action] on the release of a press that began in this window, so a key that closed a dialog does nothing here. */
    private fun softKey(press: MenuKeyPress, event: KeyEvent, action: () -> Unit): Boolean {
        when (event.action) {
            KeyEvent.ACTION_DOWN -> press.down(event.keyCode, event.deviceId, event.downTime, event.repeatCount)
            KeyEvent.ACTION_UP -> if (press.up(event.keyCode, event.deviceId, event.downTime, event.isCanceled)) action()
        }
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Only explicitly locked screen operations suppress navigation other than Back.
        if (keysBlocked && event.keyCode != KeyEvent.KEYCODE_BACK) return true
        // First, so that any other key ends a held Up or Down.
        if (listKeys.onKey(currentFocus, event)) return true
        if (event.keyCode == KeyEvent.KEYCODE_SOFT_RIGHT) return softKey(mainPress, event, ::onMain)
        if (DpadKeys.isMenu(event.keyCode)) return softKey(menuPress, event, ::onMenu)
        if ((event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) &&
            onLeftRight(event)
        ) return true
        return super.dispatchKeyEvent(event)
    }
}
