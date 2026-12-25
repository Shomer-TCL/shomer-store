package com.shomer.store.core

/** One install of an app at a time. The Store's own update ends this process, so it goes alone. */
internal class InstallTurns(private val self: String) {
    private val busy = mutableSetOf<String>()

    /** Null when [pkg] may go now, or why not. */
    @Synchronized
    fun take(pkg: String): String? = when {
        pkg in busy -> "An install is already in progress"
        self in busy -> "The Store is updating itself"
        pkg == self && busy.isNotEmpty() -> "Another app is being installed; the Store goes last"
        else -> { busy += pkg; null }
    }

    @Synchronized
    fun done(pkg: String) { busy -= pkg }
}
