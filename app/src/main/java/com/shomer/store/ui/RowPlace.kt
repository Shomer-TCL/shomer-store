package com.shomer.store.ui

/**
 * Where the ring goes when an app's page is made again with [rows] while it was on [was], at [at].
 * From a text row it stays on that text, wherever it is now. When that text is gone it stays near its old
 * place, but never on the button: Install, Update or Open must not come under OK by itself.
 */
fun placeAfter(was: Row?, at: Int, rows: List<Row>): Int {
    if (was?.kind != Row.Kind.TEXT) return at
    val same = rows.indexOfFirst { it.kind == Row.Kind.TEXT && it.title == was.title }
    if (same >= 0) return same
    val texts = rows.indices.filter { rows[it].kind != Row.Kind.BUTTON }
    return texts.lastOrNull { it <= at } ?: texts.firstOrNull() ?: at
}
