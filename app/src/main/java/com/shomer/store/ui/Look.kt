package com.shomer.store.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import com.shomer.store.R
import java.util.Collections
import java.util.WeakHashMap

/**
 * Light or dark: the phone's own setting, or the one chosen in the Store's menu. The colours are res/values and
 * res/values-night. Views colour themselves in [painted], so a change repaints them where they stand: a typed
 * password, a running install and the place in a list stay.
 */
object Look {
    enum class Choice(val label: String) { SYSTEM("Follow system"), LIGHT("Shomer Light"), DARK("Shomer Dark") }

    private var colours: Context? = null
    /** Pop-ups on the screen, to repaint with the page under them. */
    private val dialogs: MutableSet<Dialog> = Collections.newSetFromMap(WeakHashMap())

    private fun prefs(c: Context) = c.getSharedPreferences("store", Context.MODE_PRIVATE)

    fun choice(c: Context): Choice = Choice.values().getOrElse(prefs(c).getInt("theme", 0)) { Choice.SYSTEM }

    fun choose(c: Context, choice: Choice) = prefs(c).edit().putInt("theme", choice.ordinal).apply()

    fun dark(c: Context): Boolean = when (choice(c)) {
        Choice.SYSTEM -> isNight(c)
        Choice.LIGHT -> false
        Choice.DARK -> true
    }

    private fun isNight(c: Context) =
        c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    /** Reads the look now in force; true when it is another one than before. */
    fun refresh(c: Context): Boolean {
        val dark = dark(c)
        if (colours?.let { isNight(it) } == dark) return false
        colours = c.applicationContext.createConfigurationContext(Configuration().apply {
            uiMode = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        })
        return true
    }

    private fun from(c: Context): Context = colours ?: run { refresh(c); colours!! }

    /** [id]: a colour of res/values, in the look now in force. */
    fun color(c: Context, id: Int): Int = from(c).getColor(id)

    fun light(c: Context): Boolean = !isNight(from(c))

    fun paintPage(a: Activity) {
        val page = color(a, R.color.bg)
        a.window.setBackgroundDrawable(ColorDrawable(page))
        a.window.statusBarColor = page
        val decor = a.window.decorView
        val flag = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        decor.systemUiVisibility = if (light(a)) decor.systemUiVisibility or flag else decor.systemUiVisibility and flag.inv()
        repaint(decor)
        for (d in dialogs.toList()) if (d.isShowing) paintDialog(d)
    }

    /** Call in a pop-up's onCreate, once its content is set. */
    fun paintDialog(d: Dialog) {
        dialogs += d
        val w = d.window ?: return
        w.setBackgroundDrawable(dialogBackground(d.context))
        repaint(w.decorView)
    }

    private fun dialogBackground(c: Context): Drawable? = from(c).getDrawable(R.drawable.dialog_bg)

    private fun repaint(v: View) {
        @Suppress("UNCHECKED_CAST")
        (v.getTag(R.id.paint) as? () -> Unit)?.invoke()
        if (v is ViewGroup) for (i in 0 until v.childCount) repaint(v.getChildAt(i))
    }
}

/** Colours this view with [paint], now and whenever the look changes. */
fun <V : View> V.painted(paint: V.() -> Unit): V {
    val again: () -> Unit = { paint() }
    setTag(R.id.paint, again)
    again()
    return this
}
