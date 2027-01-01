package com.shomer.store.core

import org.junit.Assert.*
import org.junit.Test

class VersionPolicyTest {
    private val pkg = "com.example.app"
    private fun release(n: Int, force: Boolean = false, removable: Boolean = false) =
        Release(pkg,"$n.0",n.toLong(),force,"https://example.invalid/$n.apk",null,1,"$pkg-$n.0","App",removable=removable)
    @Test fun newestRequiredHidesEverythingEarlierEvenForNewInstall() {
        val apps = AppReleases(pkg,listOf(release(6),release(5),release(4,force=true),release(3),release(2,force=true),release(1)))
        assertEquals(listOf("6.0","5.0","4.0"),VersionPolicy.eligible(apps,null,null).map { it.versionName })
        assertEquals(listOf("6.0"),VersionPolicy.eligible(apps,"5.0",5).map { it.versionName })
        assertEquals(listOf("6.0","5.0","4.0"),VersionPolicy.eligible(apps,"1.0",1).map { it.versionName })
        assertFalse(VersionPolicy.allowed(apps,apps.releases.last()))
    }
    @Test fun rollbackOnlyWhenEveryCrossedVersionPermitsRemoval() {
        val top = release(6,removable=true)
        val yes = AppReleases(pkg,listOf(top,release(5,removable=true),release(4)))
        assertTrue(VersionPolicy.factoryRollbackAllowed(yes,"6.0",6,"4.0",4))
        assertFalse(VersionPolicy.factoryRollbackAllowed(yes,"6.0",6,"3.0",3))
        val required = AppReleases(pkg,listOf(top,release(5,force=true,removable=true),release(4)))
        assertFalse(VersionPolicy.factoryRollbackAllowed(required,"6.0",6,"4.0",4))
        assertFalse(VersionPolicy.factoryRollbackAllowed(yes,"7.0",7,"4.0",4))
        assertFalse(VersionPolicy.factoryRollbackAllowed(yes,"6.0",6,"6.0",6))
    }
}
