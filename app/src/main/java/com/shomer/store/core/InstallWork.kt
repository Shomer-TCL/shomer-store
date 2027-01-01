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
        private var manual = 0

        @Synchronized fun snapshot(): Map<String, Progress> = buildMap {
            queued.forEach { put(it, Progress(Phase.QUEUED)) }
            active.forEach { (pkg, op) -> put(pkg, op.progress) }
        }
        @Synchronized fun status(pkg: String): Progress? = active[pkg]?.progress
            ?: if (pkg in queued) Progress(Phase.QUEUED) else null
        @Synchronized fun hasAdmitted(pkg: String): Boolean = pkg in active
        @Synchronized fun manualBusy(): Boolean = manual != 0
        @Synchronized fun reserve(requests: List<Request>, batch: Boolean = false): Start {
            val already = requests.any { status(it.release.packageName) != null }
            if (already) return Start.ALREADY_RUNNING
            if (queued.size + requests.size > 64) return Start.BUSY
            manual++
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
            check(manual > 0)
            manual--
            if (notice != null) {
                if (notices.size >= 16) notices.removeFirst()
                notices.addLast(notice)
            }
        }
        @Synchronized fun takeNotice(): Notice? = notices.removeFirstOrNull()
    }

    private val ledger = Ledger()
    // Two downloading workers plus a third that can be waiting for the serial commit boundary.
    private val worker = Executors.newFixedThreadPool(3)
    fun snapshot() = ledger.snapshot()
    fun status(pkg: String) = ledger.status(pkg)
    fun manualBusy() = ledger.manualBusy()
    fun takeNotice() = ledger.takeNotice()
    fun begin(pkg: String, total: Long = 0) = ledger.begin(pkg, total)
    fun change(ticket: Ticket, phase: Phase, bytes: Long = 0) = ledger.change(ticket, phase, bytes)
    fun end(ticket: Ticket) = ledger.end(ticket)

    private const val JOURNAL = "install_queue_v1"
    private fun prefs(c: Context) = c.getSharedPreferences(JOURNAL, Context.MODE_PRIVATE)
    private fun encode(r: Request): String = org.json.JSONObject().apply {
        val a = r.release
        put("pkg", a.packageName); put("name", a.versionName); put("code", a.versionCode ?: org.json.JSONObject.NULL)
        put("force", a.force); put("apk", a.apkUrl); put("sha", a.sha256 ?: org.json.JSONObject.NULL)
        put("size", a.size); put("tag", a.tag); put("title", a.title); put("label", r.label)
        put("removable", a.removable)
    }.toString()
    private fun decode(raw: String): Request? = runCatching {
        val o = org.json.JSONObject(raw)
        val pkg = o.getString("pkg"); val ver = o.getString("name")
        require(Releases.parseTag(o.getString("tag")) == (pkg to ver))
        Request(Release(pkg, ver, if (o.isNull("code")) null else o.getLong("code"), o.getBoolean("force"),
            o.getString("apk"), if (o.isNull("sha")) null else o.getString("sha"), o.getLong("size"),
            o.getString("tag"), o.getString("title"), removable = o.optBoolean("removable")), o.getString("label"))
    }.getOrNull()

    /** Recovery never trusts an old APK; fresh catalog and package checks run again. */
    fun resume(c: Context) {
        val app = c.applicationContext
        val p = prefs(app)
        for ((key, value) in p.all.entries.take(64)) {
            val req = (value as? String)?.let(::decode)
            if (req == null || req.release.packageName != key) { p.edit().remove(key).commit(); continue }
            // A self-update or process death may have occurred after Android committed the target.
            val installed = Verifier.installedInfo(app, key)
            val waiting = SystemUpdate.waiting(app,key)
            if (installed?.versionName == req.release.versionName || waiting?.name == req.release.versionName) {
                p.edit().remove(key).commit(); continue
            }
            start(app, listOf(req))
        }
    }

    /** Queue multiple independent downloads; the actual install boundary is serialized by Updater.
     * Reserve and persist the user's exact choices before any worker can begin.
     */
    @Synchronized fun start(context: Context, requests: List<Request>, batch: Boolean = false): Start {
        val plan = requests.distinctBy { it.release.packageName }.filter { ledger.status(it.release.packageName) == null }
        if (plan.isEmpty()) return if (requests.isEmpty()) Start.BUSY else Start.ALREADY_RUNNING
        val app = context.applicationContext
        val start = ledger.reserve(plan, batch)
        if (start != Start.STARTED) return start
        val p = prefs(app)
        val save = p.edit()
        plan.forEach { save.putString(it.release.packageName, encode(it)) }
        if (!save.commit()) {
            plan.forEach { ledger.itemDone(it.release.packageName) }
            ledger.finish(Notice.Single(plan.first(), Result.failure(java.io.IOException("Could not save install queue"))))
            return Start.BUSY
        }
        val lock = Any()
        var remaining = plan.size
        val failed = mutableListOf<String>()
        var restart = false
        fun done(request: Request, result: Result<Installer.Outcome>) {
            synchronized(lock) {
                if (result.getOrNull()?.ok != true) failed += request.label
                if (result.getOrNull()?.restart == true) restart = true
                p.edit().remove(request.release.packageName).commit()
                ledger.itemDone(request.release.packageName)
                remaining--
                if (remaining == 0) ledger.finish(if (batch) Notice.Batch(failed.toList(), restart) else Notice.Single(request, result))
            }
        }
        for (request in plan) {
            try {
                worker.execute {
                    val result = runCatching { Updater.installRelease(app, request.release) }
                    done(request, result)
                }
            } catch (error: Exception) {
                done(request, Result.failure(error))
            }
        }
        return Start.STARTED
    }
}
