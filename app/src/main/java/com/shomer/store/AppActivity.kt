package com.shomer.store

import android.app.usage.StorageStatsManager
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.os.storage.StorageManager
import android.text.TextUtils
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.shomer.store.core.Catalog
import com.shomer.store.core.StoreVisibility
import com.shomer.store.core.Config
import com.shomer.store.core.Entry
import com.shomer.store.core.InstallWork
import com.shomer.store.core.Parental
import com.shomer.store.core.Policy
import com.shomer.store.core.ReleaseNotes
import com.shomer.store.core.Verifier
import com.shomer.store.ui.AppActions
import com.shomer.store.ui.AppDetailLoad
import com.shomer.store.ui.Bg
import com.shomer.store.ui.ListDialog
import com.shomer.store.ui.ListScreen
import com.shomer.store.ui.InstallWatch
import com.shomer.store.ui.line
import com.shomer.store.ui.Row
import com.shomer.store.ui.Ui
import com.shomer.store.ui.classifyAppDetail
import com.shomer.store.ui.placeAfter
import java.io.File

/** One app: icon and name on top, one main action, what's new, then the facts. Everything else is under Options. */
class AppActivity : ListScreen() {

    private lateinit var pkg: String
    private lateinit var actions: AppActions
    private lateinit var icon: ImageView
    private lateinit var line: TextView
    private lateinit var chip: TextView
    private lateinit var bar: ProgressBar
    private var loadGeneration = 0L
    private var entry: Entry? = null
    private var facts: List<Row> = emptyList()
    private var version = ""
    private var activeProgress: InstallWork.Progress? = null
    private var settling = false
    private lateinit var installWatch: InstallWatch

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pkg = intent.getStringExtra("pkg") ?: run { finish(); return }
        actions = AppActions(this) { load() }
        installWatch = InstallWatch(this, ::onProgressChanged, actions::reportInstallNotice)
        buildTop()
        soft.set("", "", "")
        showRows(listOf(Row("One moment…", kind = Row.Kind.NOTICE)), 0)
    }

    /** Asked for again while it is in front (Settings, or a second press): the same page, not one more on top. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val asked = intent.getStringExtra("pkg") ?: return
        if (!::pkg.isInitialized || asked == pkg) return
        setIntent(intent)
        pkg = asked
        activeProgress = null
        settling = false
        showProgress(null, null)
        icon.setImageDrawable(null)
        nothing(Row("One moment…", kind = Row.Kind.NOTICE))  // onResume, which follows, loads it
    }

    private fun buildTop() {
        val d = { v: Float -> Ui.dp(this, v) }
        val hero = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(12f), d(8f), d(12f), d(5f))
        }
        icon = ImageView(this)
        hero.addView(icon, LinearLayout.LayoutParams(d(44f), d(44f)).apply { marginEnd = d(10f) })
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        header.setPadding(0, 0, 0, d(2f))
        (header.parent as ViewGroup).removeView(header)
        line = Ui.text(this, 12f, R.color.dim).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        texts.addView(header)
        texts.addView(line)
        hero.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        chip = Ui.text(this, 11f, R.color.fg, bold = true).apply { setPadding(d(7f), d(2f), d(7f), d(3f)); visibility = View.GONE }
        hero.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { marginStart = d(6f) })
        bar = Ui.bar(this).apply { id = R.id.row_progress; visibility = View.INVISIBLE }
        top.addView(hero)
        top.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(4f))
            .apply { marginStart = d(12f); marginEnd = d(12f) })
        top.visibility = View.VISIBLE
    }

    override fun onResume() {
        super.onResume()
        if (::pkg.isInitialized && !isFinishing) {
            load()
            installWatch.start()
        }
    }

    override fun onPause() {
        if (::installWatch.isInitialized) installWatch.stop()
        super.onPause()
    }

    private fun load() {
        val generation = ++loadGeneration
        Bg.run(this, {
            Catalog.initialize(applicationContext)
            if (Parental.isBlocked(this, pkg)) null else Catalog.entry(this, pkg)?.let { StoreVisibility.display(this,it) }?.let { it to info(it) }
        }) { res ->
            if (generation != loadGeneration) return@run
            when (val details = classifyAppDetail(res)) {
                AppDetailLoad.Missing -> nothing(
                    if (Parental.isBlocked(this, pkg)) Row("Blocked by parental controls", kind = Row.Kind.NOTICE)
                    else Row("This app isn't here", "It is not on the phone and not in the Store.", kind = Row.Kind.NOTICE))
                AppDetailLoad.Failed -> nothing(
                    Row("Could not load this app", "Something went wrong on the phone.", kind = Row.Kind.NOTICE, onClick = ::load))
                is AppDetailLoad.Found -> show(details.value.first, details.value.second)
            }
        }
    }

    private fun nothing(row: Row) {
        entry = null
        facts = emptyList()
        activeProgress = null
        settling = false
        showProgress(null, null)
        header.text = "Store"
        line.text = ""
        chip.visibility = View.GONE
        showRows(listOf(row), 0)
        soft.set("", "", if (row.onClick != null) "Try again" else "")
    }

    private fun show(e: Entry, facts: List<Row>) {
        entry = e
        this.facts = facts
        header.text = e.label
        icon.setImageDrawable(e.icon)
        version = when {
            e.hasUpdate -> "${e.installedVersion} → ${e.latestVersion}"
            e.installed -> e.installedVersion.orEmpty()
            else -> e.latestVersion.orEmpty()
        }
        val download = e.releases?.latest?.takeIf { e.hasUpdate || !e.installed }?.let { actions.sizeLine(it) }
        if (download != null) version += "\n$download to download"
        val progress = InstallWork.status(e.packageName)
        activeProgress = progress
        settling = false
        showProgress(progress?.percent, progress?.line(this))
        Ui.styleChip(chip, actions.badge(e))
        chip.visibility = if (progress == null) View.VISIBLE else View.GONE
        renderRows(e)
    }

    private fun renderRows(e: Entry) {
        val rows = mutableListOf<Row>()
        if (!settling) actions.primary(e)?.let { rows += Row(it.label, kind = Row.Kind.BUTTON, onClick = it.run) }
        if (!settling && InstallWork.status(e.packageName) == null && e.state?.newer.orEmpty().size > 1)
            actions.rows(e).firstOrNull { it.title == "Choose version…" }?.let { rows += it }
        actions.whyOff(e)?.let { rows += Row(if (e.installed) "Update is off" else "Install is off", it, kind = Row.Kind.TEXT) }
        val at = focusedPosition()
        val all = rows + facts
        showRows(all, placeAfter(adapter.rowAt(at), at, all))
    }

    private fun onProgressChanged(now: Map<String, InstallWork.Progress>) {
        val e = entry ?: return
        val previous = activeProgress
        val current = now[e.packageName]
        activeProgress = current
        if (previous != null && current == null) {
            settling = true
            showProgress(-1, "Finishing…")
            chip.visibility = View.GONE
            renderRows(e)
            load()  // refresh installed version/actions before re-enabling the same operation
        } else if (!settling || current != null) {
            if (current != null) settling = false
            showProgress(current?.percent, current?.line(this))
            chip.visibility = if (current == null) View.VISIBLE else View.GONE
            if (previous == null && current != null) renderRows(e)
        }
    }

    /** Install progress under the app's name. */
    private fun showProgress(progress: Int?, text: String?) {
        bar.visibility = if (progress == null) View.INVISIBLE else View.VISIBLE
        bar.isIndeterminate = progress == -1
        if (progress != null && progress >= 0) bar.progress = progress
        line.text = text ?: version
    }

    override fun onRowFocused(position: Int) {
        val e = entry ?: return
        val row = adapter.rowAt(position)
        soft.set("Options", when {
            row?.onClick == null -> ""
            row.kind == Row.Kind.TEXT -> "Read"
            else -> "Select"
        }, if (settling) "" else actions.primary(e)?.label ?: "")
    }

    override fun onMain() {
        val e = entry ?: return super.onMain()
        if (!settling) actions.primary(e)?.run?.invoke()
    }

    override fun onMenu() {
        val e = entry ?: return
        ListDialog(this, "Options", if (settling) listOf(Row("Finishing…")) else actions.rows(e)).show()
    }

    /** What's new and the facts (run off the main thread: sizes take a moment). */
    private fun info(e: Entry): List<Row> {
        val rows = mutableListOf<Row>()
        e.releases?.let { r ->
            val changes = ReleaseNotes.parse(r.latest.body).changes
            if (!e.storeUpdateHidden && changes.isNotEmpty()) rows += reading("What's new in ${r.latest.versionName}", changes)
            val about = r.releases.firstNotNullOfOrNull { ReleaseNotes.parse(it.body).about.ifEmpty { null } }
            if (about != null) rows += reading("About", listOf(about))
        }
        e.state?.waiting?.let { rows += Row("Waits for a restart", "$it is ready. Choose Restart on this page to put it in.", kind = Row.Kind.TEXT) }
        if (e.installed) {
            sizeOf(pkg)?.let { rows += Row("Space used", it, kind = Row.Kind.TEXT) }
            val policy = Policy(this)
            val flags = mutableListOf<String>()
            if (e.system) flags += "Built into the phone"
            if (Config.isProtected(pkg, packageName)) flags += "Protected"
            if (policy.isHidden(pkg)) flags += "Hidden from app menu"
            if (e.storeUpdateHidden) flags += "Updates hidden in Store"
            if (!policy.isEnabled(pkg)) flags += "Turned off"
            if (!e.system && !Verifier.installedAllowed(this, pkg)) flags += "Wrong key"
            if (flags.isNotEmpty()) rows += Row("Status", flags.joinToString(", "), kind = Row.Kind.TEXT)
        }
        rows += Row("Package", pkg, kind = Row.Kind.TEXT)
        return rows
    }

    /** A few lines on the page; OK opens all of it. */
    private fun reading(title: String, parts: List<String>): Row {
        val text = if (parts.size == 1) parts[0] else parts.joinToString("\n") { "• $it" }
        return Row(title, text, kind = Row.Kind.TEXT, onClick = {
            ListDialog(this, title, parts.map { Row("", it, kind = Row.Kind.TEXT) }).show()
        })
    }

    private fun sizeOf(pkg: String): String? {
        try {
            val ssm = getSystemService(StorageStatsManager::class.java)
            val s = ssm.queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, Process.myUserHandle())
            // Android already includes cache in dataBytes. Show three disjoint components.
            val cache = s.cacheBytes.coerceIn(0L, s.dataBytes)
            val data = s.dataBytes - cache
            return "${fmt(s.appBytes + s.dataBytes)} (app ${fmt(s.appBytes)}, data ${fmt(data)}, cache ${fmt(cache)})"
        } catch (e: Exception) {
            // Without PACKAGE_USAGE_STATS only the APK size is known.
            val path = Verifier.installedInfo(this, pkg)?.applicationInfo?.sourceDir ?: return null
            return "${fmt(File(path).length())} (app only)"
        }
    }

    private fun fmt(n: Long) = Formatter.formatShortFileSize(this, n)
}
