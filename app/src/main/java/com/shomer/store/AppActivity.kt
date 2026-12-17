package com.shomer.store

import android.app.usage.StorageStatsManager
import android.os.Bundle
import android.os.Process
import android.os.storage.StorageManager
import android.text.format.Formatter
import com.shomer.store.core.Catalog
import com.shomer.store.core.Config
import com.shomer.store.core.Entry
import com.shomer.store.core.Policy
import com.shomer.store.core.Verifier
import com.shomer.store.ui.AppActions
import com.shomer.store.ui.AppDetailLoad
import com.shomer.store.ui.classifyAppDetail
import com.shomer.store.ui.Bg
import com.shomer.store.ui.ListScreen
import com.shomer.store.ui.Row
import java.io.File

/** One app: its details first, then every action it allows. */
class AppActivity : ListScreen() {

    private lateinit var pkg: String
    private lateinit var actions: AppActions
    private var loadGeneration = 0L
    private var installProgress: Pair<Int, String?>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pkg = intent.getStringExtra("pkg") ?: run { finish(); return }
        actions = AppActions(this, onProgress = { _, p, line -> showProgress(p, line) }) { load() }
        footer.text = "Back"
        footerHint.text = "OK: do it"
    }

    override fun onResume() {
        super.onResume()
        if (::pkg.isInitialized && !isFinishing) load()
    }

    private fun load() {
        val generation = ++loadGeneration
        Bg.run(this, { Catalog.entry(this, pkg)?.let { it to info(it) } }) { res ->
            if (generation != loadGeneration) return@run
            when (val details = classifyAppDetail(res)) {
                AppDetailLoad.Missing -> {
                    header.text = pkg
                    showRows(listOf(Row("Not installed and not in the releases")), 0)
                }
                AppDetailLoad.Failed -> {
                    header.text = pkg
                    showRows(
                        listOf(Row("Could not load app details", "OK to retry", onClick = ::retryLoad)),
                        0,
                    )
                }
                is AppDetailLoad.Found -> {
                    val (e, infoRows) = details.value
                    header.text = e.label
                    showRows(infoRows.mapIndexed { index, row ->
                        if (index == 0) withInstallProgress(row) else row
                    } + actions.rows(e))
                }
            }
        }
    }

    private fun retryLoad() {
        showRows(listOf(Row("Loading app details…")), 0)
        load()
    }

    /** Install progress on the app's card at the top. */
    private fun showProgress(progress: Int?, line: String?) {
        installProgress = progress?.let { it to line }
        val top = adapter.rowAt(0) ?: return
        if (top.subtitle != pkg && top.progress == null) return
        adapter.update(0, withInstallProgress(top))
    }

    private fun withInstallProgress(row: Row): Row {
        val active = installProgress
        return if (active == null) row.copy(subtitle = pkg, progress = null)
        else row.copy(subtitle = active.second, progress = active.first)
    }

    /** Detail lines (run off the main thread: sizes take a moment). */
    private fun info(e: Entry): List<Row> {
        val rows = mutableListOf<Row>()
        rows += Row(e.label, e.packageName, e.icon)
        if (e.installed) {
            val pi = Verifier.installedInfo(this, pkg)
            rows += Row("Installed", "${e.installedVersion} (${pi?.longVersionCode ?: "?"})")
            sizeOf(pkg)?.let { rows += Row("Size", it) }
            val policy = Policy(this)
            val flags = mutableListOf<String>()
            if (e.system) flags += "System app"
            if (Config.isProtected(pkg, packageName)) flags += "Protected"
            if (policy.isHidden(pkg)) flags += "Hidden"
            if (!policy.isEnabled(pkg)) flags += "Disabled"
            if (!e.system && !Verifier.installedAllowed(this, pkg)) flags += "Wrong key"
            if (flags.isNotEmpty()) rows += Row("Status", flags.joinToString(", "))
        }
        e.releases?.let { r ->
            val newest = r.latest
            rows += Row("Latest release", newest.versionName + if (newest.force) " (required)" else "")
        }
        return rows
    }

    private fun sizeOf(pkg: String): String? {
        try {
            val ssm = getSystemService(StorageStatsManager::class.java)
            val s = ssm.queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, Process.myUserHandle())
            // Android already includes cache in dataBytes. Show three disjoint components.
            val cache = s.cacheBytes.coerceIn(0L, s.dataBytes)
            val data = s.dataBytes - cache
            val total = s.appBytes + s.dataBytes
            return "${fmt(total)} (app ${fmt(s.appBytes)}, data ${fmt(data)}, cache ${fmt(cache)})"
        } catch (e: Exception) {
            // Without PACKAGE_USAGE_STATS only the APK size is known.
            val path = Verifier.installedInfo(this, pkg)?.applicationInfo?.sourceDir ?: return null
            return "${fmt(File(path).length())} (APK)"
        }
    }

    private fun fmt(n: Long) = Formatter.formatShortFileSize(this, n)
}
