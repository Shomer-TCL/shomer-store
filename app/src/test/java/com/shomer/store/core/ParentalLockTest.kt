package com.shomer.store.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ParentalLockTest {
    private fun hash(password: String, salt: Byte) =
        ParentalLock.hash(password.toCharArray(), ByteArray(16) { salt }, 1000, "PBKDF2WithHmacSHA256")

    @Test fun samePasswordAndSaltGiveTheSameHash() = assertArrayEquals(hash("4829", 1), hash("4829", 1))

    @Test fun anotherPasswordOrSaltGivesAnotherHash() {
        assertFalse(hash("4829", 1).contentEquals(hash("4820", 1)))
        assertFalse(hash("4829", 1).contentEquals(hash("4829", 2)))
    }

    @Test fun waitsStartAtTheFifthWrongTryAndGrow() {
        assertEquals(0, ParentalLock.waitAfter(4))
        assertEquals(30_000, ParentalLock.waitAfter(5))
        assertEquals(60_000, ParentalLock.waitAfter(6))
        assertEquals(900_000, ParentalLock.waitAfter(500))
    }

    @Test fun aRestartRunsTheWaitAgainInFull() {
        assertEquals(20_000, ParentalLock.waitLeft(30_000, 1_000, true, 11_000))
        assertEquals(0, ParentalLock.waitLeft(30_000, 1_000, true, 99_000))
        assertEquals(30_000, ParentalLock.waitLeft(30_000, 50_000, false, 99_000))
        assertEquals(30_000, ParentalLock.waitLeft(30_000, 50_000, true, 2_000))
    }
}
