package com.shomer.store.dpad

import android.view.KeyEvent
import android.view.View
import androidx.recyclerview.widget.RecyclerView

/**
 * Up/Down for a vertical list: exactly one row per press, clamped at the ends (pattern 5).
 * Call from dispatchKeyEvent of the activity or dialog that owns [rv].
 */
object ListKeys {

    /** Returns true when the key was a list step and has been handled. */
    fun step(rv: RecyclerView, focused: View?, event: KeyEvent, hold: OrdinaryHoldScroll? = null): Boolean {
        val delta = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> -1
            KeyEvent.KEYCODE_DPAD_DOWN -> 1
            else -> return false
        }
        if (DpadKeys.isTextField(focused)) return false
        val count = rv.adapter?.itemCount ?: 0
        if (count == 0) return false
        if (event.action == KeyEvent.ACTION_UP) { hold?.cancel(); return true }
        if (event.action != KeyEvent.ACTION_DOWN) return false
        if (event.isCanceled) { hold?.cancel(); return true }
        if (hold != null) {
            if (!hold.step(event.keyCode, event.deviceId, event.downTime, event.eventTime, event.repeatCount)) return true
        } else if (event.repeatCount != 0) return true

        val row = focused?.let { rv.findContainingItemView(it) }
        val current = if (row != null) rv.getChildAdapterPosition(row) else RecyclerView.NO_POSITION
        val target = if (current == RecyclerView.NO_POSITION) 0 else (current + delta).coerceIn(0, count - 1)
        if (target != current) RowStepper.focusRow(rv, target)
        return true
    }

    /** Focus the first row (or [position]) once the list has rows. */
    fun focusFirst(rv: RecyclerView, position: Int = 0) {
        rv.post {
            val count = rv.adapter?.itemCount ?: 0
            if (count > 0) RowStepper.focusRow(rv, position.coerceIn(0, count - 1))
        }
    }
}
