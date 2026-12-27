package com.shomer.store.ui

import android.app.Activity
import com.shomer.store.core.SystemUpdate

/** "Restart now" or "Later". The phone never restarts by itself. [lead]: in place of what waits; [failed]: apps that were not updated. */
internal fun askRestart(activity: Activity, lead: String? = null, failed: String? = null) {
    if (activity.isFinishing || activity.isDestroyed) return
    val app = activity.applicationContext
    SystemUpdate.asked(app)
    val waiting = SystemUpdate.all(app)
    val text = lead ?: when (waiting.size) {
        0 -> "Restart the phone?"
        1 -> "${waiting[0].label} ${waiting[0].name} is ready. It needs a restart to go in."
        else -> "${waiting.size} system updates are ready. They need a restart to go in."
    }
    val rows = mutableListOf(
        Row("Restart now", onClick = {
            val busy = BusyDialog(activity, "Restarting the phone…").also { it.show() }
            Bg.run(activity, { SystemUpdate.restartNow(app) }) { res ->
                val why = if (res.isFailure) "Something went wrong on the phone." else res.getOrNull()
                if (why != null) {
                    busy.dismiss()
                    ListDialog(activity, why, listOf(Row("OK", onClick = {}))).show()
                }
            }
        }),
        Row("Later", if (waiting.isEmpty()) null else "It waits in the Store.", onClick = {}),
    )
    if (failed != null) rows += Row("Not updated", failed)
    ListDialog(activity, text, rows).show()
}

/** What happened to a system app while the Store was closed, once. */
internal fun showSystemNotice(activity: Activity) {
    val n = SystemUpdate.takeNotice(activity.applicationContext) ?: return
    if (n.restart) askRestart(activity, n.text) else ListDialog(activity, n.text, listOf(Row("OK", onClick = {}))).show()
}
