package com.shomer.store.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterStateTest {
    private fun rel(v: String, force: Boolean = false, code: Long? = null) =
        Release("com.example.app", v, code, force, "https://example.invalid/$v.apk", null, 1, "com.example.app-$v", "App")

    private fun waits(name: String, code: Long) = SystemUpdate.Waiting("com.example.app", "App", code, name, 7, false)

    private fun state(vararg releases: Release, waiting: SystemUpdate.Waiting? = null, held: SystemUpdate.Held? = null) =
        Updater.state(AppReleases("com.example.app", releases.toList()), "0.1.0", 1, waiting, held)

    @Test fun newerReleaseIsAnUpdate() {
        val s = state(rel("0.1.1"), rel("0.1.0"))
        assertTrue(s.hasUpdate)
        assertFalse(s.forced)
        assertNull(s.waiting)
        assertFalse(state(rel("0.1.0")).hasUpdate)
        assertTrue(state(rel("0.1.2"), rel("0.1.1", force = true)).forced)
    }

    @Test fun preparedVersionIsNotOfferedOrForcedAgain() {
        for (r in listOf(rel("0.1.1", force = true), rel("0.1.1", force = true, code = 2))) {
            val s = state(r, rel("0.1.0"), waiting = waits("0.1.1", 2))
            assertFalse(s.hasUpdate)
            assertFalse(s.forced)
            assertEquals("0.1.1", s.waiting)
        }
    }

    @Test fun aNewerOneThanThePreparedIsOffered() {
        val s = state(rel("0.1.2"), rel("0.1.1", force = true), waiting = waits("0.1.1", 2))
        assertTrue(s.hasUpdate)
        assertFalse("the required one is prepared already", s.forced)
    }

    @Test fun aVersionThatFailedIsOfferedButNotForced() {
        val held = SystemUpdate.Held(2, "0.1.1", hide = false)
        val s = state(rel("0.1.1", force = true), held = held)
        assertTrue(s.hasUpdate)
        assertFalse(s.forced)
        assertTrue(state(rel("0.1.2", force = true), rel("0.1.1"), held = held).forced)
    }

    @Test fun aVersionThatWasTakenOffIsNotOffered() {
        val held = SystemUpdate.Held(2, "0.1.1", hide = true)
        assertFalse(state(rel("0.1.1", force = true), held = held).hasUpdate)
        assertTrue(state(rel("0.1.2"), rel("0.1.1"), held = held).hasUpdate)
    }
}
