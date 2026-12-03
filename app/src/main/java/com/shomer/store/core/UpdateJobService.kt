package com.shomer.store.core

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log

/** Checks the releases every 3 hours (and once after boot) and applies forced updates. */
class UpdateJobService : JobService() {
    @Volatile private var thread: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        thread = Thread {
            var retry = false
            try {
                Log.i("ShomerUpdater", Updater.runForced(applicationContext))
            } catch (e: Exception) {
                Log.w("ShomerUpdater", "update check failed", e)
                retry = params.jobId == ONCE_ID
            }
            jobFinished(params, retry)
        }.also { it.start() }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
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
