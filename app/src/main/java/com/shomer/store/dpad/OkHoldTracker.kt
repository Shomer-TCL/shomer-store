package com.shomer.store.dpad

import android.view.KeyEvent

/**
 * Splits the OK key into a click (short press, fired on key-up) and a hold
 * (fired once, on the first auto-repeat of the key-down).
 *
 * One tracker per view. Feed it every OK key event the view receives; it consumes them all.
 * A key-up without a matching key-down (e.g. focus arrived while OK was already held on
 * another view) is swallowed, so a screen change never triggers a second, stray click.
 */
class OkHoldTracker {

    private var press: KeyEvent? = null

    fun cancel() {
        press = null
        okHeld = false
        holdHandled = false
    }

    private fun matches(event: KeyEvent): Boolean = press?.let {
        it.keyCode == event.keyCode && it.deviceId == event.deviceId && it.downTime == event.downTime
    } == true
    private var okHeld = false
    private var holdHandled = false

    /**
     * @param onClick runs on key-up after a short press.
     * @param onHold runs once when the key starts repeating; return true if it did something.
     *               If it returns false, the release still counts as a click.
     */
    fun onOkKey(event: KeyEvent, onClick: () -> Unit, onHold: (() -> Boolean)?): Boolean {
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    press = KeyEvent(event)
                    okHeld = false
                    holdHandled = false
                } else if (matches(event) && !okHeld) {
                    okHeld = true
                    holdHandled = onHold?.invoke() ?: false
                }
                return true
            }
            KeyEvent.ACTION_UP -> {
                if (!matches(event)) return true
                val swallow = okHeld && holdHandled
                cancel()
                if (!swallow && !event.isCanceled) onClick()
                return true
            }
            else -> return false
        }
    }
}
