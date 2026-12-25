package com.shomer.store.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.widget.ProgressBar
import android.widget.TextView
import com.shomer.store.R

/** The shared Shomer look: rounded cards, a blue ring on the focused one, small tinted chips, thin progress bars. */
object Ui {
    fun dp(c: Context, v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.resources.displayMetrics).toInt()

    fun card(c: Context, focused: Boolean, fill: Int = R.color.surface): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(c, 8f).toFloat()
            setColor(c.getColor(if (focused) R.color.surface_focus else fill))
            if (focused) setStroke(dp(c, 2f), c.getColor(R.color.accent))
        }

    fun pill(c: Context, fill: Int, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(c, 99f).toFloat()
            setColor(fill)
            if (stroke != null) setStroke(dp(c, 1f), stroke)
        }

    /** The colour of a status word. */
    fun chipColor(word: String): Int = when (word.lowercase()) {
        "required" -> R.color.warn
        "update", "car only" -> R.color.accent
        "new", "on" -> R.color.ok
        "blocked" -> R.color.bad
        else -> R.color.dim
    }

    fun styleChip(t: TextView, word: String) {
        val colour = t.context.getColor(chipColor(word))
        t.text = word
        t.background = pill(t.context, (colour and 0x00FFFFFF) or 0x2E000000)
        t.setTextColor(colour)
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
