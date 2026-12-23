package com.shomer.store.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenRulesTest {
    private val self = "com.shomer.store"

    @Test fun stockSettingsNeverOpens() {
        assertFalse(OpenRules.mayOpen("com.android.settings", "com.android.settings", "com.android.settings.Settings", self))
        assertFalse(OpenRules.mayOpen("com.android.settings", null, null, self))
        assertFalse(OpenRules.mayOpen("com.android.settings.intelligence", null, null, self))
    }

    @Test fun anAppWhoseStartScreenIsAStockSettingsScreenDoesNotOpenEither() {
        assertFalse(OpenRules.mayOpen("com.example.shortcut", "com.android.settings", "com.android.settings.Settings", self))
        assertFalse(OpenRules.mayOpen("com.example.shortcut", "com.example.shortcut", "com.android.settings.SubSettings", self))
    }

    @Test fun duraSpeedAndTheLocationTestAppNeverOpen() {
        for (pkg in listOf("com.mediatek.duraspeed", "com.mediatek.gnss.nonframeworklbs")) {
            assertFalse(OpenRules.mayOpen(pkg, pkg, "$pkg.MainActivity", self))
            assertFalse(OpenRules.mayOpen(pkg, null, null, self))
            assertFalse(OpenRules.mayOpen("com.example.shortcut", pkg, "$pkg.MainActivity", self))
        }
    }

    @Test fun wirelessEmergencyAlertsStillOpens() {
        val pkg = "com.android.cellbroadcastreceiver"
        assertTrue(OpenRules.mayOpen(pkg, pkg, "$pkg.CellBroadcastSettings", self))
        assertTrue(OpenRules.mayOpen(pkg, null, null, self))
    }

    @Test fun otherAppsStillOpen() {
        assertTrue(OpenRules.mayOpen("com.shomer.settings", "com.shomer.settings", "com.shomer.settings.MainActivity", self))
        assertTrue(OpenRules.mayOpen("com.example.app", null, null, self))
        assertTrue(OpenRules.mayOpen("com.android.settingsfoo", "com.android.settingsfoo", "com.android.settingsfoo.Main", self))
    }

    @Test fun theStoreDoesNotOfferToOpenItself() {
        assertFalse(OpenRules.mayOpen(self, self, "$self.MainActivity", self))
    }
}
