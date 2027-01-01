package com.shomer.store.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CatalogDiskCacheTest {
    private val digest = "a".repeat(64)
    private val release = Release("com.example.app","2.0",null,false,"https://example.invalid/app.apk",digest,300,
        "com.example.app-2.0","Example","Description",removable=true)
    @Test fun githubDigestAndRemovalMarkerSurviveCacheRestart() {
        val encoded = CatalogDiskCache.encodeRecord(release).toString()
        assertEquals(release, CatalogDiskCache.decodeRecord(JSONObject(encoded)))
    }
    @Test fun legacyCacheCannotInventAHashButCanBindFreshGithubHashOnly() {
        val encoded = CatalogDiskCache.encodeRecord(release)
        encoded.remove("sha256")
        val old = CatalogDiskCache.decodeRecord(encoded)
        assertNull(old.sha256)
        assertTrue(VersionPolicy.sameReleaseDigest(old.sha256,digest,true))
        assertFalse(VersionPolicy.sameReleaseDigest(old.sha256,digest,false))
        assertFalse(VersionPolicy.sameReleaseDigest(digest,"b".repeat(64),true))
        assertFalse(VersionPolicy.sameReleaseDigest(digest,null,true))
        assertFalse(VersionPolicy.sameReleaseDigest(null,"bogus",true))
        assertTrue(VersionPolicy.sameReleaseDigest(digest,digest,false))
        assertEquals(null, CatalogDiskCache.decodeRecord(CatalogDiskCache.encodeRecord(release.copy(sha256=null))).sha256)
    }
}
