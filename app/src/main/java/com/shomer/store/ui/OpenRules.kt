package com.shomer.store.ui

/**
 * Which apps may be started from the Store. The stock Settings app stays on the phone because Android
 * uses some of its screens, but it must not be a way around Shomer Settings, so the Store never opens it.
 */
object OpenRules {
    private const val STOCK_SETTINGS = "com.android.settings"

    /** [screenPackage] and [screenClass] are where the app's start intent really lands, when known. */
    fun mayOpen(pkg: String, screenPackage: String?, screenClass: String?, self: String): Boolean =
        pkg != self && !isStockSettings(pkg) && !isStockSettings(screenPackage) && !isStockSettings(screenClass)

    private fun isStockSettings(name: String?): Boolean =
        name != null && (name == STOCK_SETTINGS || name.startsWith("$STOCK_SETTINGS."))
}
