package com.shomer.store.core

/** Stable saved tab identifiers; the visible positions can change when parental controls change. */
object StoreTabs {
    const val UPDATES = 0
    const val INSTALLED = 1
    const val NEW = 2

    fun visible(parentalOn: Boolean): List<Int> =
        if (parentalOn) listOf(INSTALLED) else listOf(UPDATES, INSTALLED, NEW)

    fun normalize(selected: Int, parentalOn: Boolean): Int =
        selected.takeIf { it in visible(parentalOn) } ?: INSTALLED

    fun initial(selected: Int, parentalOn: Boolean, untouched: Boolean, hasUpdate: Boolean): Int {
        val valid = normalize(selected, parentalOn)
        return if (!parentalOn && untouched && valid == INSTALLED && hasUpdate) UPDATES else valid
    }
}
