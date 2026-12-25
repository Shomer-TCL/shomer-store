package com.shomer.store.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SelfUpdateTest {
    private val pending = SelfUpdate.Pending(to = 7, name = "0.1.6", required = true, at = 1_000_000)

    @Test fun theNewVersionsFirstStartSaysItIsDone() {
        assertEquals(SelfUpdate.End.DONE, SelfUpdate.end(pending, 7, 1_005_000))
        assertEquals(SelfUpdate.End.DONE, SelfUpdate.end(pending, 8, 99_000_000))
    }

    @Test fun aStartOfTheOldVersionWaitsAndThenCallsItFailed() {
        assertEquals(SelfUpdate.End.WAITING, SelfUpdate.end(pending, 6, 1_005_000))
        assertEquals(SelfUpdate.End.FAILED, SelfUpdate.end(pending, 6, 1_000_000 + 10 * 60 * 1000L))
        assertEquals(SelfUpdate.End.FAILED, SelfUpdate.end(pending, 6, 0)) // the clock was set back
    }

    @Test fun theOthersUpdatedInTheSameRunStayInTheLine() {
        assertEquals("com.example.a 2.0, Store 0.1.6", SelfUpdate.line("com.example.a 2.0", "0.1.6", SelfUpdate.End.DONE))
        assertEquals("Store 0.1.6 was not installed", SelfUpdate.line("", "0.1.6", SelfUpdate.End.FAILED))
    }

    @Test fun theStoreGoesAloneAndOthersOneTimeEach() {
        val turns = InstallTurns("store")
        assertNull(turns.take("a"))
        assertNotNull(turns.take("a"))
        assertNull(turns.take("b"))
        assertNotNull(turns.take("store"))
        turns.done("a")
        turns.done("b")
        assertNull(turns.take("store"))
        assertNotNull(turns.take("a"))
        turns.done("store")
        assertNull(turns.take("a"))
    }
}
