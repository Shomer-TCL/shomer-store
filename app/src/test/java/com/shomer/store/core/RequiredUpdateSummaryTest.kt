package com.shomer.store.core

import org.junit.Assert.assertEquals
import org.junit.Test

class RequiredUpdateSummaryTest {
    @Test fun noRequiredAttemptRemainsBlank() {
        assertEquals("", RequiredUpdateSummary().display())
    }

    @Test fun preservesExistingSuccessSummary() {
        val summary = RequiredUpdateSummary()
        summary.installed("example.one 2")
        summary.installed("example.two 3")
        assertEquals("example.one 2, example.two 3", summary.display())
    }

    @Test fun failedAttemptsAreNotDisplayedAsNone() {
        val summary = RequiredUpdateSummary()
        summary.failed()
        assertEquals("1 required update failed", summary.display())
        summary.failed()
        assertEquals("2 required updates failed", summary.display())
    }

    @Test fun mixedResultsKeepBothOutcomesVisible() {
        val summary = RequiredUpdateSummary()
        summary.installed("example.one 2")
        summary.failed()
        assertEquals("example.one 2; 1 required update failed", summary.display())
    }
}
