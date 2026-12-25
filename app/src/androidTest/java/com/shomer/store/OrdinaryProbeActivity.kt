package com.shomer.store

import android.app.Activity
import android.os.Bundle

/** Synthetic launch target only in the disposable emulator test APK. */
class OrdinaryProbeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); finish() }
}
