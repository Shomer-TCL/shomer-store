package com.shomer.store.dpad

import android.view.KeyEvent
import android.view.View

/**
 * Left/Right switch tabs (pattern 3): first press only (no racing on a held key), wrapping
 * around, and never while a text field's cursor can still move that way.
 */
object TabKeys {

    /** Returns the new tab index, or null when the key is not a tab switch. */
    fun next(event: KeyEvent, focused: View?, current: Int, tabCount: Int): Int? {
        if (tabCount < 2) return null
        val delta = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            else -> return null
        }
        if (DpadKeys.cursorOwns(focused, event.keyCode)) return null
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) return current
        return (current + delta + tabCount) % tabCount
    }
}
