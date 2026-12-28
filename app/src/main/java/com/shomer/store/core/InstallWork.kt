package com.shomer.store.core

import android.content.Context
import java.util.concurrent.Executors

/** Process-owned display state, not authority to install. Updater/Installer retain all admission checks. */
internal object InstallWork {
    enum class Phase { QUEUED, STARTING, DOWNLOADING, CHECKING, INSTALLING }
    data class Progress(val phase: Phase, val bytes: Long = 0, val total: Long = 0) {
        val percent: Int get() = if (phase == Phase.DOWNLOADING && total > 0)
            (bytes.toDouble() * 100 / total).toInt().coerceIn(0, 100) else -1
    }
    data class Request(val release: Release, val label: String)
    enum class Start { STARTED, ALREADY_RUNNING, BUSY }
    sealed class Notice {
        data class Single(val request: Request, val result: Result<Installer.Outcome>) : Notice()
        data class Batch(val failed: List<String>, val restart: Boolean) : Notice()
    }
    class Ticket internal constructor(val pkg: String)

    /** A late callback can never change the status of another operation for the same package. */
    internal class Ledger {
        private data class Active(val ticket: Ticket, val progress: Progress)
        private val active = linkedMapOf<String, Active>()
        private val queued = linkedSetOf<String>()
        private val notices = ArrayDeque<Notice>()
        private var manual = false

        @Synchronized fun snapshot(): Map<String, Progress> = buildMap {
            queued.forEach { put(it, Progress(Phase.QUEUED)) }
            active.forEach { (pkg, op) -> put(pkg, op.progress) }
        }
        @Synchronized fun status(pkg: String): Progress? = active[pkg]?.progress
            ?: if (pkg in queued) Progress(Phase.QUEUED) else null
        @Synchronized fun hasAdmitted(pkg: String): Boolean = pkg in active
        @Synchronized fun manualBusy(): Boolean = manual
        @Synchronized fun reserve(requests: List<Request>, batch: Boolean = false): Start {
            val already = requests.any { status(it.release.packageName) != null }
            if (manual) return if (already) Start.ALREADY_RUNNING else Start.BUSY
            if (!batch && already) return Start.ALREADY_RUNNING
            manual = true
            queued.addAll(requests.map { it.release.packageName })
            return Start.STARTED
        }
        @Synchronized fun begin(pkg: String, total: Long): Ticket {
            check(pkg !in active) // Existing per-package InstallTurns has already admitted this caller.
            return Ticket(pkg).also { active[pkg] = Active(it, Progress(Phase.STARTING, total = total)) }
        }
        @Synchronized fun change(ticket: Ticket, phase: Phase, bytes: Long = 0) {
            val op = active[ticket.pkg] ?: return
            if (op.ticket !== ticket) return
            active[ticket.pkg] = op.copy(progress = Progress(phase, bytes, op.progress.total))
        }
        @Synchronized fun end(ticket: Ticket) {
            if (active[ticket.pkg]?.ticket === ticket) active.remove(ticket.pkg)
        }
        @Synchronized fun itemDone(pkg: String) { queued.remove(pkg) }
        @Synchronized fun finish(notice: Notice?) {
            queued.clear()
            manual = false
            if (notice != null) {
                if (notices.size >= 16) notices.removeFirst()
                notices.addLast(notice)
            }
        }
        @Synchronized fun takeNotice(): Notice? = notices.removeFirstOrNull()
    }

    private val ledger = Ledger()
    private val worker = Executors.newSingleThreadExecutor()
    fun snapshot() = ledger.snapshot()
    fun status(pkg: String) = ledger.status(pkg)
    fun manualBusy() = ledger.manualBusy()
    fun takeNotice() = ledger.takeNotice()
    fun begin(pkg: String, total: Long = 0) = ledger.begin(pkg, total)
    fun change(ticket: Ticket, phase: Phase, bytes: Long = 0) = ledger.change(ticket, phase, bytes)
    fun end(ticket: Ticket) = ledger.end(ticket)

    /** Queue one explicit user operation (or Update all), without retaining a screen or its callbacks. */
    fun start(context: Context, requests: List<Request>, batch: Boolean = false): Start {
        val plan = requests.distinctBy { it.release.packageName }
        if (plan.isEmpty()) return Start.BUSY
        val app = context.applicationContext
        val start = ledger.reserve(plan, batch)
        if (start != Start.STARTED) return start
        try {
            worker.execute {
                var notice: Notice? = null
                val failed = mutableListOf<String>()
                var restart = false
                try {
                    for (request in plan) {
                        val result = runCatching { Updater.installRelease(app, request.release) }
                        // A required worker may win admission in the interval between the UI request
                        // and this worker starting. It is still visible, not a second install.
                        val joined = result.getOrNull()?.message == "An install is already in progress" &&
                            ledger.hasAdmitted(request.release.packageName)
                        if (batch) {
                            if (result.getOrNull()?.ok != true) failed += request.label
                            if (result.getOrNull()?.restart == true) restart = true
                        } else if (!joined) notice = Notice.Single(request, result)
                        ledger.itemDone(request.release.packageName)
                    }
                    if (batch) notice = Notice.Batch(failed.toList(), restart)
                } finally {
                    ledger.finish(notice)
                }
            }
        } catch (error: Exception) {
            ledger.finish(Notice.Single(plan.first(), Result.failure(error)))
        }
        return Start.STARTED
    }
}
