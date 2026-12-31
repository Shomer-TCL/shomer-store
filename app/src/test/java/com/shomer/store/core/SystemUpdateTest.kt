package com.shomer.store.core

import android.content.pm.ApplicationInfo
import com.shomer.store.core.SystemUpdate.End
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemUpdateTest {
    private val prepared = SystemUpdate.Waiting("com.android.systemui", "System UI", 31, "12", 7, required = false)
    private val started = prepared.copy(boot = 4)

    @Test fun onlySystemAppsThatAlwaysRunTakeThisRoad() {
        assertTrue(SystemUpdate.isSystemApp(ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_PERSISTENT))
        assertFalse(SystemUpdate.isSystemApp(ApplicationInfo.FLAG_SYSTEM))
        assertFalse(SystemUpdate.isSystemApp(ApplicationInfo.FLAG_PERSISTENT))
        assertFalse(SystemUpdate.isSystemApp(0))
    }

    @Test fun rollbackOnlyExactInstalledUpdatedSystemTargets() {
        val flags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP or ApplicationInfo.FLAG_INSTALLED
        for (pkg in listOf("com.android.phone", "com.android.webview")) {
            assertTrue(SystemUpdate.rollbackTarget(pkg, flags))
            assertFalse(SystemUpdate.rollbackTarget(pkg, flags and ApplicationInfo.FLAG_SYSTEM.inv()))
            assertFalse(SystemUpdate.rollbackTarget(pkg, flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP.inv()))
            assertFalse(SystemUpdate.rollbackTarget(pkg, flags and ApplicationInfo.FLAG_INSTALLED.inv()))
        }
        for (pkg in listOf("com.shomer.phone", "com.shomer.store", "com.android.systemui", "com.android.webview.test"))
            assertFalse(SystemUpdate.rollbackTarget(pkg, flags))
    }

    @Test fun waitsUntilTheRestart() {
        assertEquals(End.WAITING, SystemUpdate.end(prepared, 30, 4, ready = true))
        // The Store was started again between putting it in and the restart.
        assertEquals(End.WAITING, SystemUpdate.end(started, 31, 4, ready = false))
        // The battery was taken out: nothing was put in, it goes on waiting.
        assertEquals(End.WAITING, SystemUpdate.end(prepared, 30, 5, ready = true))
    }

    @Test fun afterTheRestart() {
        assertEquals(End.DONE, SystemUpdate.end(started, 31, 5, ready = false))
        assertEquals(End.DONE, SystemUpdate.end(started, 32, 5, ready = false))
        assertEquals(End.FAILED, SystemUpdate.end(started, 30, 5, ready = false))
        assertEquals(End.FAILED, SystemUpdate.end(prepared.copy(error = "No space"), 30, 5, ready = false))
        assertEquals(End.GONE, SystemUpdate.end(prepared, 30, 9, ready = false))
    }

    @Test fun saysHowItWent() {
        assertEquals("System UI 12 is installed", SystemUpdate.line("System UI", "12", End.DONE))
        assertEquals("System UI 12 was not installed", SystemUpdate.line("System UI", "12", End.FAILED))
        assertEquals("System UI 12 was not installed: No space", SystemUpdate.line("System UI", "12", End.FAILED, "No space"))
    }

    @Test fun threeNewProcessesInAMinuteAreTooMany() {
        val r = SystemUpdate.Restarts()
        assertFalse(r.seen(100, 0))
        assertFalse(r.seen(100, 400))
        assertFalse(r.seen(101, 800))
        assertFalse(r.seen(0, 1200))
        assertFalse(r.seen(102, 1600))
        assertTrue(r.seen(103, 2400))
    }

    @Test fun nowAndThenIsFine() {
        val r = SystemUpdate.Restarts()
        for (i in 0..9) assertFalse(r.seen(100 + i, i * 40_000L))
    }
}
