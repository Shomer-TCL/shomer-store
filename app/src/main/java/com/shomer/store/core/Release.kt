package com.shomer.store.core

/** One published release of one app (tag = <package>-<versionName>, one APK). */
data class Release(
    val packageName: String,
    val versionName: String,
    val versionCode: Long?,   // known only from the signed index
    val force: Boolean,
    val apkUrl: String,
    val sha256: String?,      // signed index or GitHub asset digest
    val size: Long,
    val tag: String,
    val title: String,
    val body: String = "",
    val removable: Boolean = false,
)

/** All releases of one package, newest first. */
data class AppReleases(val packageName: String, val releases: List<Release>) {
    val latest: Release get() = releases.first()
    val displayName: String get() = latest.title.replace(Regex("(?i)\\[(?:force|removable)]"), "").trim()
        .ifEmpty { packageName }
}
