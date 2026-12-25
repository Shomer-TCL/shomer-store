package com.shomer.store.dpad

/**
 * A held Up or Down: one row at once, then one row at a time at a calm speed until the key is let go.
 * The clock is ours, and the system's own key repeats are ignored, so the speed is the same on a keypad
 * that repeats and on one that doesn't.
 *
 * [step] moves one row and says whether holding on may go further; false at the first and last row.
 */
internal class HoldScroll(
    private val later: (Runnable, Long) -> Unit,
    private val drop: (Runnable) -> Unit,
    private val step: (delta: Int, held: Boolean) -> Boolean,
) {
    companion object {
        /** How long a key is held before the list starts to move by itself, and the time for each row after that. */
        const val START_MS = 400L
        const val STEP_MS = 150L
    }

    private var direction = 0
    private val tick = object : Runnable {
        override fun run() {
            if (direction == 0) return
            if (step(direction, true)) later(this, STEP_MS) else direction = 0
        }
    }

    fun down(delta: Int, repeatCount: Int) {
        if (repeatCount != 0) return
        stop()
        if (!step(delta, false)) return
        direction = delta
        later(tick, START_MS)
    }

    fun up(delta: Int) {
        if (direction == delta) stop()
    }

    fun stop() {
        direction = 0
        drop(tick)
    }
}
