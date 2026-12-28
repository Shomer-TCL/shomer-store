package com.shomer.store.ui

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.text.format.Formatter
import com.shomer.store.core.InstallWork

/** Screens subscribe only while resumed; the install itself and its outcome belong to the process. */
internal class InstallWatch(
    private val activity: Activity,
    private val changed: (Map<String, InstallWork.Progress>) -> Unit,
    private val completed: (InstallWork.Notice) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var live = false
    private var last: Map<String, InstallWork.Progress>? = null
    private val tick = object : Runnable {
        override fun run() {
            if (!live || activity.isFinishing || activity.isDestroyed) return
            val now = InstallWork.snapshot()
            if (now != last) { last = now; changed(now) }
            if (activity.hasWindowFocus()) InstallWork.takeNotice()?.let(completed)
            if (live) main.postDelayed(this, 250L)
        }
    }
    fun start() { if (live) return; live = true; last = null; tick.run() }
    fun stop() { live = false; main.removeCallbacks(tick) }
}

internal fun InstallWork.Progress.line(activity: Activity): String = when (phase) {
    InstallWork.Phase.QUEUED -> "Starting…"
    InstallWork.Phase.STARTING -> "Starting…"
    InstallWork.Phase.CHECKING -> "Checking…"
    InstallWork.Phase.INSTALLING -> "Installing…"
    InstallWork.Phase.DOWNLOADING -> {
        val size = Formatter.formatShortFileSize(activity, bytes)
        if (percent >= 0) "Downloading $percent% · $size" else "Downloading $size"
    }
}
