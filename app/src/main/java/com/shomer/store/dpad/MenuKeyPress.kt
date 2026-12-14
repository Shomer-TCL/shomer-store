package com.shomer.store.dpad

/** Only a completed press owned by this window may open its menu. */
internal class MenuKeyPress {
    private var key: Int? = null
    private var startedAt = 0L

    fun down(code: Int, downTime: Long, repeatCount: Int) {
        if (repeatCount != 0) return
        key = code
        startedAt = downTime
    }

    fun up(code: Int, downTime: Long, canceled: Boolean): Boolean {
        if (key != code || startedAt != downTime) return false
        cancel()
        return !canceled
    }

    fun cancel() {
        key = null
    }
}
