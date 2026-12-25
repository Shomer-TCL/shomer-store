package com.shomer.store.core

import android.os.UserManager
import org.junit.Assert.assertEquals
import org.junit.Test

class InstallLockOrderTest {
    private val restrictions = listOf(
        UserManager.DISALLOW_INSTALL_APPS,
        UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
        UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY,
    )

    @Test fun lockingBlocksEveryInstallFirst() {
        val order = Policy.writeOrder(restrictions, true)
        assertEquals(restrictions, order)
        assertEquals("no_install_apps", order.first())
    }

    @Test fun unlockingAllowsInstallsLastAndLeavesNothingOut() {
        val order = Policy.writeOrder(restrictions, false)
        assertEquals(restrictions.toSet(), order.toSet())
        assertEquals(3, order.size)
        assertEquals("no_install_apps", order.last())
    }
}
