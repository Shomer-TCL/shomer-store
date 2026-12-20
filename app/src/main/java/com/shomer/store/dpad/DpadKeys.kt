package com.shomer.store.dpad

import android.view.KeyEvent
import android.view.View
import android.widget.EditText

/**
 * Key groups used by the D-pad layer (TCL Flip 2 style keypad).
 *
 * OK      = centre key, Enter, or numpad Enter.
 * Menu    = left soft key or the Menu key.
 * Numbers are deliberately not mapped here: this layer adds no number shortcuts.
 */
object DpadKeys {

    fun isOk(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
            keyCode == KeyEvent.KEYCODE_ENTER ||
            keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER

    fun isMenu(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_SOFT_LEFT || keyCode == KeyEvent.KEYCODE_MENU

    /** True when [view] is a text field that should keep its own keys (cursor, soft keys). */
    fun isTextField(view: View?): Boolean = view is EditText

    /**
     * True when a text field holds focus and the cursor can still move in [keyCode]'s
     * direction, so Left/Right belong to the field rather than to tab switching.
     */
    fun cursorOwns(view: View?, keyCode: Int): Boolean {
        val field = view as? EditText ?: return false
        val text = field.text ?: return false
        if (text.isEmpty()) return false
        val start = field.selectionStart
        val end = field.selectionEnd
        if (start !in 0..text.length || end !in 0..text.length) return false
        if (start != end) return keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> minOf(start, end) > 0
            KeyEvent.KEYCODE_DPAD_RIGHT -> maxOf(start, end) < text.length
            else -> false
        }
    }
}
