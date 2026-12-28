package com.shomer.store.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogFreshnessTest {
    private val now = 1_800_000_000_000L
    private val day = 24 * 60 * 60 * 1000L
    private val retry = 15 * 60 * 1000L

    @Test fun periodsAreOneDayAndFifteenMinutes() {
        assertEquals(day, CatalogFreshness.DAY_MS)
        assertEquals(retry, CatalogFreshness.RETRY_MS)
    }

    @Test fun neverFetchedIsDueUnlessAShortRetryIsAlreadyPending() {
        assertTrue(CatalogFreshness.shouldRefresh(now, 0, 0))
        assertFalse(CatalogFreshness.shouldRefresh(now, 0, now - retry + 1))
        assertTrue(CatalogFreshness.shouldRefresh(now, 0, now - retry))
    }

    @Test fun successfulCatalogIsFreshUntilTheFullElapsedDay() {
        assertFalse(CatalogFreshness.shouldRefresh(now, now, now))
        assertFalse(CatalogFreshness.shouldRefresh(now, now - day + 1, 0))
        assertTrue(CatalogFreshness.shouldRefresh(now, now - day, now - day))
        assertTrue(CatalogFreshness.shouldRefresh(now, now - day - 1, 0))
    }

    @Test fun failuresDoNotRenewFreshnessForADay() {
        val lastSuccess = now - 2 * day
        assertFalse(CatalogFreshness.shouldRefresh(now, lastSuccess, now - retry + 1))
        assertTrue(CatalogFreshness.shouldRefresh(now, lastSuccess, now - retry))
    }

    @Test fun futureClockTimestampsCannotKeepCatalogFreshIndefinitely() {
        assertTrue(CatalogFreshness.shouldRefresh(now, now + day, now + day))
        assertTrue(CatalogFreshness.shouldRefresh(now, now - day, now + retry))
        assertTrue(CatalogFreshness.shouldRefresh(now, now + day, 0))
    }
}
