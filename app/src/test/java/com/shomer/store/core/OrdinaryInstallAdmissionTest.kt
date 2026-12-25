package com.shomer.store.core

import org.junit.Assert.*
import org.junit.Test

class OrdinaryInstallAdmissionTest {
    private fun release(v: Long, force: Boolean = false, pkg: String = "test.dummy.reader") =
        Release(pkg, v.toString(), v, force, "https://example.invalid/a.apk", null, 0, "v$v", "Test")
    private fun state(apps: AppReleases, installed: Long?, romOnly: Boolean = false) =
        Updater.State(apps, installed?.toString(), installed,
            if (installed == null) emptyList() else apps.releases.filter { it.versionCode!! > installed }, romOnly)

    @Test fun manualReadsLivePolicyAtStagingAndBeforeNewInstall() {
        var policy: OrdinaryParentalState.State? = OrdinaryParentalState.State()
        val allowed = { OrdinaryInstallAdmission.manualAllowed(policy) }
        var staging = 0
        var installs = 0
        fun fake(change: () -> Unit) = OrdinaryInstallAdmission.ifAllowed(allowed, { "denied" }) {
            staging++
            change()
            OrdinaryInstallAdmission.ifAllowed(allowed, { "denied" }) { installs++; "allowed" }
        }
        assertEquals("allowed", fake {})
        assertEquals(1, installs)
        policy = OrdinaryParentalState.State(enabled = true)
        assertEquals("denied", fake {})
        assertEquals(1, staging)
        policy = OrdinaryParentalState.State()
        assertEquals("denied", fake { policy = OrdinaryParentalState.State(enabled = true) })
        assertEquals(2, staging)
        assertEquals(1, installs)
        policy = null
        assertEquals("denied", fake {})
        assertEquals(2, staging)
    }

    @Test fun requiredWorkerMustUseLatestForActuallyInstalledAppWithNewerForcedRelease() {
        val latest = release(4)
        val required = release(3, true)
        val apps = AppReleases(latest.packageName, listOf(latest, required, release(2)))
        val live = state(apps, 2)
        assertTrue(OrdinaryInstallAdmission.requiredLatest(live, latest))
        // Required predecessor is not a license to install its older APK.
        assertFalse(OrdinaryInstallAdmission.requiredLatest(live, required))
        assertFalse(OrdinaryInstallAdmission.requiredLatest(live, release(9, true)))
        assertFalse(OrdinaryInstallAdmission.requiredLatest(live, release(4, true, "test.dummy.other")))
        assertFalse(OrdinaryInstallAdmission.requiredLatest(state(apps, 3), latest))
        assertFalse(OrdinaryInstallAdmission.requiredLatest(state(apps, null), latest))
        assertFalse(OrdinaryInstallAdmission.requiredLatest(state(apps, 2, true), latest))
        val noForce = AppReleases(latest.packageName, listOf(latest, release(3), release(2)))
        assertFalse(OrdinaryInstallAdmission.requiredLatest(state(noForce, 2), latest))
        var current = live
        var installs = 0
        val allow = { OrdinaryInstallAdmission.requiredLatest(current, latest) }
        assertEquals("installed", OrdinaryInstallAdmission.ifAllowed(allow, { "stale" }) { installs++; "installed" })
        assertEquals("stale", OrdinaryInstallAdmission.ifAllowed(allow, { "stale" }) {
            current = state(apps, 4)
            OrdinaryInstallAdmission.ifAllowed(allow, { "stale" }) { installs++; "installed" }
        })
        assertEquals(1, installs)
    }
}
