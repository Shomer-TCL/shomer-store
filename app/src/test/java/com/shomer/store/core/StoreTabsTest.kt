package com.shomer.store.core

import org.junit.Assert.assertEquals
import org.junit.Test

class StoreTabsTest {
    @Test fun controlsHideBothCatalogTabsAndKeepInstalledSelected() {
        assertEquals(listOf(StoreTabs.INSTALLED), StoreTabs.visible(true))
        for (selected in listOf(StoreTabs.UPDATES, StoreTabs.INSTALLED, StoreTabs.NEW, -1, 999)) {
            assertEquals(StoreTabs.INSTALLED, StoreTabs.normalize(selected, true))
            assertEquals(StoreTabs.INSTALLED, StoreTabs.initial(selected, true, true, true))
        }
    }

    @Test fun offRestoresStableTabOrderAndAutomaticUpdatesSelection() {
        val all = listOf(StoreTabs.UPDATES, StoreTabs.INSTALLED, StoreTabs.NEW)
        assertEquals(all, StoreTabs.visible(false))
        for (selected in all) assertEquals(selected, StoreTabs.normalize(selected, false))
        assertEquals(StoreTabs.INSTALLED, StoreTabs.normalize(-1, false))
        assertEquals(StoreTabs.UPDATES, StoreTabs.initial(StoreTabs.INSTALLED, false, true, true))
        assertEquals(StoreTabs.INSTALLED, StoreTabs.initial(StoreTabs.INSTALLED, false, false, true))
        assertEquals(StoreTabs.INSTALLED, StoreTabs.initial(StoreTabs.INSTALLED, false, true, false))
        assertEquals(StoreTabs.NEW, StoreTabs.initial(StoreTabs.NEW, false, true, true))
    }
}
