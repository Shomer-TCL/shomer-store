package com.shomer.store.dpad

import android.view.View
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * Moves focus exactly one row in a vertical RecyclerView, even when the next row
 * is not laid out yet: scroll it into view first, then focus it once it exists.
 */
object RowStepper {

    /**
     * Scrolls [rv] so [position] is visible and focuses that row's [targetId] child
     * (or the row itself) after layout. Returns false when [position] is out of range.
     */
    fun focusRow(rv: RecyclerView, position: Int, targetId: Int = View.NO_ID): Boolean {
        val count = rv.adapter?.itemCount ?: return false
        if (position < 0 || position >= count) return false
        val lm = rv.layoutManager as? LinearLayoutManager ?: return false

        val existing = lm.findViewByPosition(position)
        if (existing != null && isFullyVisible(rv, existing)) {
            return focusTarget(existing, targetId)
        }
        // Keep one row of context above the target where possible.
        val offset = if (position > 0) rowGap(rv) else 0
        lm.scrollToPositionWithOffset(position, offset)
        rv.post {
            val row = lm.findViewByPosition(position) ?: return@post
            focusTarget(row, targetId)
        }
        return true
    }

    private fun focusTarget(row: View, targetId: Int): Boolean {
        val target = if (targetId != View.NO_ID) row.findViewById<View?>(targetId) ?: row else row
        return target.requestFocus()
    }

    private fun isFullyVisible(rv: RecyclerView, row: View): Boolean =
        row.top >= rv.paddingTop && row.bottom <= rv.height - rv.paddingBottom

    private fun rowGap(rv: RecyclerView): Int =
        (rv.resources.displayMetrics.density * 8).toInt()
}
