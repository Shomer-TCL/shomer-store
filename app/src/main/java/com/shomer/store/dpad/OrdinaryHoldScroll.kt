package com.shomer.store.dpad

/** A physical hold starts after 400ms; repeat steps are at least 150ms apart. */
class OrdinaryHoldScroll {
    private var key = 0
    private var device = 0
    private var down = -1L
    private var last = -1L
    fun cancel() { down = -1L; last = -1L }
    fun step(code: Int, deviceId: Int, downTime: Long, eventTime: Long, repeat: Int): Boolean {
        if (repeat == 0) {
            key = code; device = deviceId; down = downTime; last = eventTime
            return true
        }
        if (down != downTime || key != code || device != deviceId || eventTime < last ||
            eventTime - down < 400L || eventTime - last < 150L) return false
        last = eventTime
        return true
    }
}
