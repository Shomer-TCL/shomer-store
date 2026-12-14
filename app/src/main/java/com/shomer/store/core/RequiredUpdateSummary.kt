package com.shomer.store.core

/** A blank result means no required update was attempted, not a failed check. */
internal class RequiredUpdateSummary {
    private val updated = mutableListOf<String>()
    private var failures = 0

    fun installed(label: String) {
        updated += label
    }

    fun failed() {
        failures++
    }

    fun display(): String {
        val succeeded = updated.joinToString(", ")
        if (failures == 0) return succeeded
        val failed = if (failures == 1) "1 required update failed" else "$failures required updates failed"
        return if (succeeded.isEmpty()) failed else "$succeeded; $failed"
    }
}
