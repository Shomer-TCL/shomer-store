package com.shomer.store.core

import org.junit.Assert.*
import org.junit.Test

class OrdinaryParentalTest {
    @Test fun waitsAreBoundedAndClockIndependent() {
        assertEquals(0L, ParentalLock.waitAfter(4))
        assertEquals(30000L, ParentalLock.waitAfter(5))
        assertEquals(900000L, ParentalLock.waitAfter(Int.MAX_VALUE))
        assertEquals(25000L, ParentalLock.waitLeft(30000L, 10000L, true, 15000L))
        assertEquals(30000L, ParentalLock.waitLeft(30000L, 10000L, false, 15000L))
        assertEquals(30000L, ParentalLock.waitLeft(30000L, 10000L, true, 5000L))
    }
    @Test fun saltedPasswordHashesAreDeterministicAndDistinct() {
        fun hash(p: String, s: ByteArray) = ParentalLock.hash(p.toCharArray(), s, 1000, "PBKDF2WithHmacSHA256")
        assertArrayEquals(hash("1234", ByteArray(16)), hash("1234", ByteArray(16)))
        assertFalse(hash("1234", ByteArray(16)).contentEquals(hash("1235", ByteArray(16))))
        assertFalse(hash("1234", ByteArray(16)).contentEquals(hash("1234", ByteArray(16) { 1 })))
    }
    @Test fun holdNeedsOwnedPressAndIsRateLimited() {
        val hold = com.shomer.store.dpad.OrdinaryHoldScroll()
        assertTrue(hold.step(20, 2, 100, 100, 0))
        assertFalse(hold.step(20, 2, 100, 399, 1))
        assertTrue(hold.step(20, 2, 100, 500, 2))
        assertFalse(hold.step(20, 2, 100, 600, 3))
        assertTrue(hold.step(20, 2, 100, 650, 4))
        assertFalse(hold.step(20, 3, 100, 800, 5))
        hold.cancel()
        assertFalse(hold.step(20, 2, 100, 900, 6))
    }
    @Test fun essentialAndMalformedPackagesCannotBeBlocked() {
        for (pkg in listOf("com.shomer.store", "com.shomer.launcher", "com.shomer.settings",
            "com.shomer.phone", "com.shomer.messages", "", "bad space", "bad", "1.test"))
            assertFalse(pkg, OrdinaryParentalState.canBlock(pkg))
        assertTrue(OrdinaryParentalState.canBlock("test.dummy.reader"))
        val selected = OrdinaryParentalState.State(enabled = true, blocked = setOf("test.dummy.reader", "com.shomer.store"))
        assertFalse(OrdinaryParentalState.allowsOpen(selected, "test.dummy.reader"))
        assertTrue(OrdinaryParentalState.allowsOpen(selected.copy(enabled = false), "test.dummy.reader"))
        assertTrue(OrdinaryParentalState.allowsOpen(selected, "com.shomer.store"))
        assertTrue(OrdinaryParentalState.allowsOpen(null, "test.dummy.reader"))
        assertFalse(OrdinaryParentalState.State().enabled)
        assertEquals(0L, OrdinaryParentalState.State().revision)
    }
}
