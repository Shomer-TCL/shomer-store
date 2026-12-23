package com.shomer.store.ui

/**
 * Which apps may be started from the Store. The apps named here stay on the phone, but the Store never
 * opens them:
 * - the stock Settings app: Android uses some of its screens, but it must not be a way around Shomer Settings;
 * - DuraSpeed: MediaTek's switch for limiting apps in the background;
 * - MTK Non-Framework LBS: MediaTek's location test app.
 */
object OpenRules {
    private val KEPT_CLOSED = listOf(
        "com.android.settings",
        "com.mediatek.duraspeed",
        "com.mediatek.gnss.nonframeworklbs",
    )

    /** [screenPackage] and [screenClass] are where the app's start intent really lands, when known. */
    fun mayOpen(pkg: String, screenPackage: String?, screenClass: String?, self: String): Boolean =
        pkg != self && listOf(pkg, screenPackage, screenClass).none(::keptClosed)

    private fun keptClosed(name: String?): Boolean =
        name != null && KEPT_CLOSED.any { name == it || name.startsWith("$it.") }
}
