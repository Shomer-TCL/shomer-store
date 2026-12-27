package com.shomer.store.core

import org.junit.Assert.*
import org.junit.Test

class InstallAdmissionTest {
    private fun release(v: Long, force: Boolean = false, pkg: String = "test.dummy.reader") =
        Release(pkg, v.toString(), v, force, "https://example.invalid/a.apk", null, 0, "v$v", "Test")
    private fun state(apps: AppReleases, installed: Long?, held: Boolean = false) =
        Updater.State(apps, installed?.toString(), installed,
            if (installed == null) emptyList() else apps.releases.filter { it.versionCode!! > installed }, held = held)

    @Test fun manualReadsLivePolicyAtStagingAndBeforeNewInstall() {
        var on: Boolean? = false
        val allowed = { InstallAdmission.manualAllowed(on) }
        var staging = 0
        var installs = 0
        fun fake(change: () -> Unit) = InstallAdmission.ifAllowed(allowed, { "denied" }) {
            staging++
            change()
            InstallAdmission.ifAllowed(allowed, { "denied" }) { installs++; "allowed" }
        }
        assertEquals("allowed", fake {})
        assertEquals(1, installs)
        on = true
        assertEquals("denied", fake {})
        assertEquals(1, staging)
        on = false
        assertEquals("denied", fake { on = true })
        assertEquals(2, staging)
        assertEquals(1, installs)
        on = null
        assertEquals("denied", fake {})
        assertEquals(2, staging)
    }

    @Test fun requiredWorkerMustUseLatestForActuallyInstalledAppWithNewerForcedRelease() {
        val latest = release(4)
        val required = release(3, true)
        val apps = AppReleases(latest.packageName, listOf(latest, required, release(2)))
        val live = state(apps, 2)
        assertTrue(InstallAdmission.requiredLatest(live, latest))
        // Required predecessor is not a license to install its older APK.
        assertFalse(InstallAdmission.requiredLatest(live, required))
        assertFalse(InstallAdmission.requiredLatest(live, release(9, true)))
        assertFalse(InstallAdmission.requiredLatest(live, release(4, true, "test.dummy.other")))
        assertFalse(InstallAdmission.requiredLatest(state(apps, 3), latest))
        assertFalse(InstallAdmission.requiredLatest(state(apps, null), latest))
        assertFalse(InstallAdmission.requiredLatest(state(apps, 2, held = true), latest))
        val noForce = AppReleases(latest.packageName, listOf(latest, release(3), release(2)))
        assertFalse(InstallAdmission.requiredLatest(state(noForce, 2), latest))
        var current = live
        var installs = 0
        val allow = { InstallAdmission.requiredLatest(current, latest) }
        assertEquals("installed", InstallAdmission.ifAllowed(allow, { "stale" }) { installs++; "installed" })
        assertEquals("stale", InstallAdmission.ifAllowed(allow, { "stale" }) {
            current = state(apps, 4)
            InstallAdmission.ifAllowed(allow, { "stale" }) { installs++; "installed" }
        })
        assertEquals(1, installs)
    }
}
