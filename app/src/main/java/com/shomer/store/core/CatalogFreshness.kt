package com.shomer.store.core

/** A failed request never counts as a successful refresh; a short retry window avoids repeated traffic. */
object CatalogFreshness {
    const val DAY_MS = 24L * 60 * 60 * 1000
    const val RETRY_MS = 15L * 60 * 1000

    fun shouldRefresh(now: Long, lastSuccess: Long, lastAttempt: Long): Boolean {
        val fresh = lastSuccess > 0 && now >= lastSuccess && now - lastSuccess < DAY_MS
        if (fresh) return false
        return lastAttempt <= 0 || now < lastAttempt || now - lastAttempt >= RETRY_MS
    }
}
