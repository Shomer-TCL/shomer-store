package com.shomer.store.dpad

/** Only a completed press owned by this window may open its menu. */
internal class MenuKeyPress {
    private var key: Int? = null
    private var device = 0
    private var startedAt = 0L

    fun down(code: Int, deviceId: Int, downTime: Long, repeatCount: Int) {
        if (repeatCount != 0) return
        key = code
        device = deviceId
        startedAt = downTime
    }

    fun up(code: Int, deviceId: Int, downTime: Long, canceled: Boolean): Boolean {
        if (key != code || device != deviceId || startedAt != downTime) return false
        cancel()
        return !canceled
    }

    fun cancel() {
        key = null
    }
}
