package com.shomer.store.core

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.Executors

/** Checks the releases every 3 hours (and once after boot) and applies forced updates. */
class UpdateJobService : JobService() {
    private class Run(val params: JobParameters) {
        @Volatile var stopped = false
    }

    // JobService callbacks and finish ownership are confined to the main thread.
    private val main = Handler(Looper.getMainLooper())
    private val runs = mutableMapOf<Int, Run>()

    override fun onStartJob(params: JobParameters): Boolean {
        val run = Run(params)
        runs.put(params.jobId, run)?.stopped = true
        worker.execute {
            var retry = false
            try {
                if (!run.stopped) {
                    val summary = Updater.runForced(applicationContext) { run.stopped }
                    if (!run.stopped) Log.i("ShomerUpdater", summary)
                }
            } catch (e: Exception) {
                if (!run.stopped) Log.w("ShomerUpdater", "update check failed", e)
                retry = params.jobId == ONCE_ID
            }
            main.post {
                if (runs[params.jobId] === run) {
                    runs.remove(params.jobId)
                    jobFinished(run.params, retry)
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        runs.remove(params.jobId)?.stopped = true
        return true
    }

    override fun onDestroy() {
        runs.values.forEach { it.stopped = true }
        runs.clear()
        super.onDestroy()
    }

    companion object {
        // Serialize forced jobs, including across service recreation. Never interrupt an
        // admitted install: its PackageInstaller session may already have been committed.
        private val worker = Executors.newSingleThreadExecutor()
        private const val PERIODIC_ID = 3001
        private const val ONCE_ID = 3002
        private const val PERIOD_MS = 3 * 60 * 60 * 1000L

        fun schedule(context: Context, now: Boolean) {
            val js = context.getSystemService(JobScheduler::class.java)
            val cn = ComponentName(context, UpdateJobService::class.java)
            if (js.getPendingJob(PERIODIC_ID) == null) {
                js.schedule(
                    JobInfo.Builder(PERIODIC_ID, cn)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setPeriodic(PERIOD_MS)
                        .setPersisted(true)
                        .build(),
                )
            }
            if (now) {
                js.schedule(
                    JobInfo.Builder(ONCE_ID, cn)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setBackoffCriteria(5 * 60 * 1000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                        .build(),
                )
            }
        }
    }
}
