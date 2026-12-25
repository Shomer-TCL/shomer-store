package com.shomer.store.dpad

import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import androidx.recyclerview.widget.RecyclerView

/**
 * Up/Down for a vertical list: one row per press, and on and on while the key is held ([HoldScroll]),
 * clamped at the ends. Call [onKey] from dispatchKeyEvent of the activity or dialog that owns [rv], and
 * [stop] when its window loses the focus or goes away.
 */
class ListKeys(private val rv: RecyclerView) {

    private val main = Handler(Looper.getMainLooper())
    private val hold = HoldScroll({ r, ms -> main.postDelayed(r, ms) }, { main.removeCallbacks(it) }, ::step)

    /** Returns true when the key was a list step and has been handled. */
    fun onKey(focused: View?, event: KeyEvent): Boolean {
        val delta = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> -1
            KeyEvent.KEYCODE_DPAD_DOWN -> 1
            else -> {
                // Any other key ends a hold.
                if (event.action == KeyEvent.ACTION_DOWN) hold.stop()
                return false
            }
        }
        if (event.action == KeyEvent.ACTION_UP) hold.up(delta)
        if (DpadKeys.isTextField(focused) || count() == 0) return false
        if (event.action == KeyEvent.ACTION_DOWN) hold.down(delta, event.repeatCount)
        return event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP
    }

    fun stop() = hold.stop()

    private fun count() = rv.adapter?.itemCount ?: 0

    private fun step(delta: Int, held: Boolean): Boolean {
        val count = count()
        if (count == 0 || held && !rv.hasWindowFocus()) return false
        val current = rv.focusedChild?.let { rv.getChildAdapterPosition(it) } ?: RecyclerView.NO_POSITION
        // The list is being drawn again (a progress line, a fresh list): wait for the next turn.
        if (held && current == RecyclerView.NO_POSITION) return true
        val target = if (current == RecyclerView.NO_POSITION) 0 else current + delta
        if (target !in 0 until count) return false
        RowStepper.focusRow(rv, target)
        return true
    }

    companion object {
        /** Focus the first row (or [position]) once the list has rows. */
        fun focusFirst(rv: RecyclerView, position: Int = 0) {
            rv.post {
                val count = rv.adapter?.itemCount ?: 0
                if (count > 0) RowStepper.focusRow(rv, position.coerceIn(0, count - 1))
            }
        }
    }
}
