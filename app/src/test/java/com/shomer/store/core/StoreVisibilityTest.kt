package com.shomer.store.core

import org.junit.Assert.*
import org.junit.Test

class StoreVisibilityTest {
    private fun release(name:String, code:Long?=null, force:Boolean=false) =
        Release("com.test.app",name,code,force,"https://example.invalid/test.apk",null,1,"com.test.app-$name","Test")
    @Test fun hiddenUntilNewerUsesCodeOrNumericVersion() {
        val marker=StoreVisibility.Version("1.9",19).encode()
        assertTrue(StoreVisibility.hiddenUpdate(marker,release("1.9",19)))
        assertTrue(StoreVisibility.hiddenUpdate(marker,release("1.8",18)))
        assertFalse(StoreVisibility.hiddenUpdate(marker,release("1.10",20)))
        assertFalse(StoreVisibility.hiddenUpdate(marker,release("1.10")))
        assertTrue(StoreVisibility.hiddenUpdate(marker,release("99.0",18)))
        assertTrue(StoreVisibility.hiddenUpdate(marker,null))
        assertFalse(StoreVisibility.hiddenUpdate(null,release("1.9")))
    }
    @Test fun successfulFreshNewerClearsOneTimeChoice() {
        val old=StoreVisibility.Version("1.9",19).encode()
        assertTrue(StoreVisibility.clearsOnFresh(old,release("1.10",20)))
        assertFalse(StoreVisibility.clearsOnFresh(old,release("1.9",19)))
        assertFalse(StoreVisibility.clearsOnFresh(old,null))
        assertFalse(StoreVisibility.clearsOnFresh("forever",release("1.10",20)))
    }
    @Test fun permanentHideDoesNotChangeRequiredDecision() {
        val required=release("1.10",20,true)
        val state=Updater.state(AppReleases(required.packageName,listOf(required)),"1.0",1,null,null)
        assertTrue(StoreVisibility.hiddenUpdate("forever",required))
        assertTrue(InstallAdmission.requiredLatest(state,required))
        assertTrue(StoreVisibility.hiddenUpdate("forever",release("9.0",99)))
        assertFalse(StoreVisibility.hiddenUpdate("invalid",required))
    }
}
