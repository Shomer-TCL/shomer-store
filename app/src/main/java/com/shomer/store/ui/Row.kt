package com.shomer.store.ui

import android.graphics.drawable.Drawable

/** One line in any list of the store (apps, actions, menus, files, permissions). */
data class Row(
    val title: String,
    val subtitle: String? = null,
    val icon: Drawable? = null,
    val badge: String? = null,
    val onHold: (() -> Unit)? = null,
    val onClick: (() -> Unit)? = null,
)
