package com.shomer.store.core

/** Pure admission decisions. A parental state that can't be read refuses. */
internal object InstallAdmission {
    fun manualAllowed(parentalOn: Boolean?) = parentalOn == false

    fun requiredLatest(state: Updater.State, release: Release): Boolean =
        state.forced && state.apps.packageName == release.packageName &&
            state.apps.latest == release && release in state.newer

    /** Read the live decision at each boundary; staging itself does not authorize an install. */
    fun <T> ifAllowed(allowed: () -> Boolean, denied: () -> T, operation: () -> T): T =
        if (allowed()) operation() else denied()
}
