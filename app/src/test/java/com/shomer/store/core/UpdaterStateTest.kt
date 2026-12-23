package com.shomer.store.core

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterStateTest {
    private fun rel(v: String, force: Boolean = false) =
        Release("com.example.app", v, null, force, "https://example.invalid/$v.apk", null, 1, "com.example.app-$v", "App")

    private fun state(romOnly: Boolean, vararg newer: Release) =
        Updater.State(AppReleases("com.example.app", newer.toList() + rel("0.1.0")), "0.1.0", 1, newer.toList(), romOnly)

    @Test fun normalAppWithNewerReleaseHasUpdate() {
        val s = state(false, rel("0.1.1"))
        assertTrue(s.hasUpdate)
        assertFalse(s.romUpdate)
    }

    @Test fun persistentSystemAppIsNotOfferedAnUpdate() {
        val s = state(true, rel("0.1.1"))
        assertFalse(s.hasUpdate)
        assertTrue(s.romUpdate)
    }

    @Test fun forcedReleaseIsNotForcedOnPersistentSystemApp() {
        assertTrue(state(false, rel("0.1.1", force = true)).forced)
        assertFalse(state(true, rel("0.1.1", force = true)).forced)
    }

    @Test fun nothingNewerMeansNoRomUpdateEither() {
        assertFalse(state(true).romUpdate)
        assertFalse(state(true).hasUpdate)
    }

    @Test fun onlyPersistentSystemAppsAreRomOnly() {
        assertTrue(Updater.isRomOnly(ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_PERSISTENT))
        assertFalse(Updater.isRomOnly(ApplicationInfo.FLAG_SYSTEM))
        assertFalse(Updater.isRomOnly(ApplicationInfo.FLAG_PERSISTENT))
        assertFalse(Updater.isRomOnly(0))
    }
}
