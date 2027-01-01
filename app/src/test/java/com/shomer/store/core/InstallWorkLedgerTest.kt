package com.shomer.store.core

import org.junit.Assert.*
import org.junit.Test

class InstallWorkLedgerTest {
    private fun request(pkg: String) = InstallWork.Request(
        Release(pkg, "2.0", null, false, "https://example.invalid/app.apk", null, 100, "$pkg-2.0", pkg), pkg)

    @Test fun processManualQueueDeduplicatesAndAcceptsAnotherManualOperation() {
        val state = InstallWork.Ledger()
        val a = request("com.example.a")
        val b = request("com.example.b")
        assertEquals(InstallWork.Start.STARTED, state.reserve(listOf(a)))
        assertEquals(InstallWork.Start.ALREADY_RUNNING, state.reserve(listOf(a)))
        assertEquals(InstallWork.Start.STARTED, state.reserve(listOf(b)))
        assertEquals(InstallWork.Phase.QUEUED, state.status(a.release.packageName)?.phase)
        assertFalse(state.hasAdmitted(a.release.packageName))
        state.itemDone(a.release.packageName)
        state.finish(null)
        assertEquals(InstallWork.Start.ALREADY_RUNNING, state.reserve(listOf(b)))
        state.itemDone(b.release.packageName); state.finish(null)
    }

    @Test fun admittedProgressSurvivesIndependentSnapshotsAndIgnoresOldTicket() {
        val state = InstallWork.Ledger()
        val pkg = "com.example.a"
        val first = state.begin(pkg, 100)
        state.change(first, InstallWork.Phase.DOWNLOADING, 37)
        assertEquals(37, state.snapshot()[pkg]?.percent)
        assertEquals(state.snapshot(), state.snapshot())
        state.end(first)
        assertNull(state.status(pkg))
        val next = state.begin(pkg, 200)
        state.change(first, InstallWork.Phase.INSTALLING)
        state.end(first)
        assertEquals(InstallWork.Phase.STARTING, state.status(pkg)?.phase)
        state.change(next, InstallWork.Phase.DOWNLOADING, 100)
        assertEquals(50, state.status(pkg)?.percent)
        state.end(next)
        assertNull(state.status(pkg))
    }

    @Test fun backgroundAdmissionIsVisibleAndManualCannotDuplicateIt() {
        val state = InstallWork.Ledger()
        val r = request("com.example.a")
        val background = state.begin(r.release.packageName, 100)
        assertEquals(InstallWork.Start.ALREADY_RUNNING, state.reserve(listOf(r)))
        assertTrue(state.hasAdmitted(r.release.packageName))
        state.end(background)
        assertFalse(state.hasAdmitted(r.release.packageName))
        assertEquals(InstallWork.Start.STARTED, state.reserve(listOf(r)))
    }

    @Test fun batchKeepsQueuedPackagesAndTerminalNoticeHasOneOwner() {
        val state = InstallWork.Ledger()
        val a = request("com.example.a")
        val b = request("com.example.b")
        assertEquals(InstallWork.Start.STARTED, state.reserve(listOf(a, b)))
        val active = state.begin(a.release.packageName, 100)
        state.change(active, InstallWork.Phase.INSTALLING)
        assertEquals(InstallWork.Phase.INSTALLING, state.status(a.release.packageName)?.phase)
        assertEquals(InstallWork.Phase.QUEUED, state.status(b.release.packageName)?.phase)
        state.end(active)
        state.itemDone(a.release.packageName)
        assertNull(state.status(a.release.packageName))
        assertTrue(state.manualBusy())
        val notice = InstallWork.Notice.Batch(listOf("A"), true)
        state.itemDone(b.release.packageName)
        state.finish(notice)
        assertTrue(state.snapshot().isEmpty())
        assertFalse(state.manualBusy())
        assertEquals(notice, state.takeNotice())
        assertNull(state.takeNotice())
    }
}
