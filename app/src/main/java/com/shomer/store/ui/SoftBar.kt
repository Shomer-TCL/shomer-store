package com.shomer.store.ui

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.widget.FrameLayout
import com.shomer.store.R

/**
 * The soft-key bar along the bottom, as in Settings and the Launcher: what the left soft key, OK and the
 * right soft key do right now. The main action is always on the right, menus and cancel on the left.
 */
class SoftBar(context: Context) : FrameLayout(context) {
    private val left = Ui.text(context, 12.5f, R.color.fg, bold = true)
    private val centre = Ui.text(context, 12f, R.color.accent_fg, bold = true)
    private val right = Ui.text(context, 12.5f, R.color.fg, bold = true)

    init {
        val d = { v: Float -> Ui.dp(context, v) }
        painted {
            background = LayerDrawable(arrayOf(ColorDrawable(Look.color(context, R.color.line)), ColorDrawable(Look.color(context, R.color.soft_bar))))
                .apply { setLayerInset(1, 0, d(1f), 0, 0) }
        }
        setPadding(d(8f), d(1f), d(8f), 0)
        left.id = R.id.soft_left
        centre.id = R.id.soft_ok
        right.id = R.id.soft_right
        centre.painted {
            background = Ui.pill(context, Look.color(context, R.color.accent))
            setTextColor(Look.color(context, R.color.accent_fg))
        }
        centre.setPadding(d(12f), d(3f), d(12f), d(4f))
        listOf(left to Gravity.START, centre to Gravity.CENTER_HORIZONTAL, right to Gravity.END).forEach { (view, side) ->
            view.maxLines = 1
            addView(view, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, side or Gravity.CENTER_VERTICAL))
        }
    }

    /** An empty label hides that key's place. */
    fun set(leftLabel: String, okLabel: String, rightLabel: String) {
        left.text = leftLabel
        centre.text = okLabel
        right.text = rightLabel
        centre.visibility = if (okLabel.isEmpty()) INVISIBLE else VISIBLE
    }
}
