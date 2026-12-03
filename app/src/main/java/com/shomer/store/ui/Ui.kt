package com.shomer.store.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.widget.ProgressBar
import android.widget.TextView
import com.shomer.store.R

/** Shared look: 8dp spacing scale, rounded cards, pill chips, thin accent progress bars. */
object Ui {
    fun dp(c: Context, v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.resources.displayMetrics).toInt()

    fun card(c: Context, focused: Boolean, radiusDp: Float = 12f): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(c, radiusDp).toFloat()
            setColor(c.getColor(if (focused) R.color.surface_focus else R.color.surface))
            if (focused) setStroke(dp(c, 2f), c.getColor(R.color.accent))
        }

    fun pill(c: Context, fill: Int, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(c, 99f).toFloat()
            setColor(fill)
            if (stroke != null) setStroke(dp(c, 1f), stroke)
        }

    /** Chip fill and text colour for a status word. */
    fun chipColors(c: Context, word: String): Pair<Int, Int> = when (word.lowercase()) {
        "required" -> c.getColor(R.color.warn) to c.getColor(R.color.bg)
        "update" -> c.getColor(R.color.accent) to c.getColor(R.color.accent_fg)
        "new", "get" -> c.getColor(R.color.ok) to c.getColor(R.color.bg)
        else -> c.getColor(R.color.chip) to c.getColor(R.color.dim)
    }

    fun styleChip(t: TextView, word: String) {
        val (fill, fg) = chipColors(t.context, word)
        t.text = word
        t.background = pill(t.context, fill)
        t.setTextColor(fg)
    }

    fun text(c: Context, sp: Float, color: Int, bold: Boolean = false) = TextView(c).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(c.getColor(color))
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        includeFontPadding = false
    }

    fun bar(c: Context): ProgressBar =
        ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(c.getColor(R.color.accent))
            progressBackgroundTintList = ColorStateList.valueOf(c.getColor(R.color.track))
            indeterminateTintList = ColorStateList.valueOf(c.getColor(R.color.accent))
            isFocusable = false
        }
}
