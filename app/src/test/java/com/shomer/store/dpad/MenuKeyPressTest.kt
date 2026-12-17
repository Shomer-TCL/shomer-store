package com.shomer.store.dpad

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MenuKeyPressTest {
    @Test fun canceledReleaseNeverOpensMenu() {
        val p = MenuKeyPress()
        p.down(1, 4, 10, 0)
        assertFalse(p.up(1, 4, 10, true))
        assertFalse(p.up(1, 4, 10, false))
    }

    @Test fun focusOrBusyResetDiscardsPressAndItsRepeat() {
        val p = MenuKeyPress()
        p.down(1, 4, 10, 0)
        p.cancel()
        p.down(1, 4, 10, 1)
        assertFalse(p.up(1, 4, 10, false))
    }

    @Test fun onlyMatchingReleaseOpensOnce() {
        val p = MenuKeyPress()
        p.down(1, 4, 10, 0)
        assertFalse(p.up(2, 4, 10, false))
        assertFalse(p.up(1, 5, 10, false))
        assertFalse(p.up(1, 4, 9, false))
        assertTrue(p.up(1, 4, 10, false))
        assertFalse(p.up(1, 4, 10, false))
    }
}
