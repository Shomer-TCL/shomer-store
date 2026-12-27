package com.shomer.store.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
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
            setColor(Look.color(c, if (focused) R.color.surface_focus else fill))
            if (focused) setStroke(dp(c, 2f), Look.color(c, R.color.focus_ring))
            // Light on light: a hairline sets the card off the page.
            else if (Look.light(c) && fill != R.color.accent) setStroke(dp(c, 1f), Look.color(c, R.color.line))
        }

    /** The focused main button: in the light look a dark ring with a light gap, as dark on blue alone hardly shows. */
    fun focusedButton(c: Context): Drawable {
        if (!Look.light(c)) return card(c, false, R.color.accent).apply { setStroke(dp(c, 2f), Look.color(c, R.color.fg)) }
        val ring = card(c, false, R.color.surface).apply { setStroke(dp(c, 2f), Look.color(c, R.color.focus_fg)) }
        val fill = card(c, false, R.color.accent).apply { cornerRadius = dp(c, 5f).toFloat() }
        return LayerDrawable(arrayOf(ring, fill)).apply { dp(c, 4f).let { setLayerInset(1, it, it, it, it) } }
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
        "update", "waiting", "car only" -> R.color.chip_accent
        "new", "on" -> R.color.ok
        "blocked" -> R.color.bad
        else -> R.color.dim
    }

    fun styleChip(t: TextView, word: String) {
        t.text = word
        t.painted { paintChip(this) }
    }

    /** The word's own colour on a little of it over the card's: the same on a focused card, so it stays readable. */
    fun paintChip(t: TextView) {
        val colour = Look.color(t.context, chipColor(t.text.toString()))
        val part = if (Look.light(t.context)) 0.12f else 0.18f
        t.background = pill(t.context, mix(colour, Look.color(t.context, R.color.surface), part))
        t.setTextColor(colour)
    }

    private fun mix(a: Int, b: Int, part: Float): Int {
        fun at(shift: Int) = ((a shr shift and 0xFF) * part + (b shr shift and 0xFF) * (1 - part)).toInt() shl shift
        return 0xFF000000.toInt() or at(16) or at(8) or at(0)
    }

    fun text(c: Context, sp: Float, color: Int, bold: Boolean = false) = TextView(c).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        painted { setTextColor(Look.color(c, color)) }
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        includeFontPadding = false
    }

    fun bar(c: Context): ProgressBar =
        ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            painted { paintBar(this) }
            isFocusable = false
        }

    fun paintBar(b: ProgressBar) {
        b.progressTintList = ColorStateList.valueOf(Look.color(b.context, R.color.accent))
        b.progressBackgroundTintList = ColorStateList.valueOf(Look.color(b.context, R.color.track))
        b.indeterminateTintList = ColorStateList.valueOf(Look.color(b.context, R.color.accent))
    }
}
