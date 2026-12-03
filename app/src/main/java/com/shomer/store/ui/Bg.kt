package com.shomer.store.ui

import android.app.Activity
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/** Runs work off the main thread and hands the result back to the screen if it is still open. */
object Bg {
    private val pool = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    fun <T> run(activity: Activity, work: () -> T, done: (Result<T>) -> Unit) {
        pool.execute {
            val r = runCatching(work)
            main.post { if (!activity.isFinishing && !activity.isDestroyed) done(r) }
        }
    }
}
