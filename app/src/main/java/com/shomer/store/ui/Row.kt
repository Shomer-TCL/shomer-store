package com.shomer.store.ui

import android.graphics.drawable.Drawable

/**
 * One card in any list of the store (apps, actions, menus, files, permissions).
 * [badge] shows as a status chip; its colour follows the word (see [Ui.chipColor]).
 * [progress]: null = no bar, -1 = working (no percent known), 0..100 = percent.
 */
data class Row(
    val title: String,
    val subtitle: String? = null,
    val icon: Drawable? = null,
    val badge: String? = null,
    val onHold: (() -> Unit)? = null,
    val onClick: (() -> Unit)? = null,
    val progress: Int? = null,
    val kind: Kind = Kind.NORMAL,
) {
    /**
     * NORMAL: icon, name, one or two lines, chip. BUTTON: the one main action of a page.
     * TEXT: a small heading over a few lines to read. NOTICE: a centred message for an empty or failed screen.
     */
    enum class Kind { NORMAL, BUTTON, TEXT, NOTICE }
}
