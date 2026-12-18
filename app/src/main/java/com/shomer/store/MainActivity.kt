package com.shomer.store

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import com.shomer.store.core.Catalog
import com.shomer.store.core.DevMode
import com.shomer.store.core.Entry
import com.shomer.store.core.Guard
import com.shomer.store.core.Policy
import com.shomer.store.dpad.TabKeys
import com.shomer.store.ui.AppActions
import com.shomer.store.ui.Bg
import com.shomer.store.ui.ListDialog
import com.shomer.store.ui.ListScreen
import com.shomer.store.ui.PinDialog
import com.shomer.store.ui.Row
import com.shomer.store.ui.toastShort
import java.text.DateFormat
import java.util.Date

/** Three tabs (All, Updates, Installed), Left/Right to switch, OK to open an app, hold OK for its actions. */
class MainActivity : ListScreen() {

    private companion object {
        const val STATE_TAB = "store.tab"
        const val STATE_FOCUSED_PACKAGE = "store.focusedPackage"
    }

    private val tabs = listOf("All", "Updates", "Installed")
    private var tab = 0
    private var entries: List<Entry> = emptyList()
    private var renderedPackages: List<String> = emptyList()
    private var pendingFocusPackage: String? = null
    private var loading = false
    private var pendingReload: Boolean? = null
    private var catalogBuildFailed = false
    private var devModeCheckPending = false
    private var devModeUiGeneration = 0L
    private var devModeUiResumed = false
    private data class InstallProgress(val value: Int, val line: String?)
    private val progressByPackage = mutableMapOf<String, InstallProgress>()
    private lateinit var actions: AppActions

    private val prefs by lazy { getSharedPreferences("store", Context.MODE_PRIVATE) }
    private var showSystem: Boolean
        get() = prefs.getBoolean("showSystem", false)
        set(v) { prefs.edit().putBoolean("showSystem", v).apply() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tab = (savedInstanceState?.getInt(STATE_TAB) ?: 0).coerceIn(tabs.indices)
        pendingFocusPackage = savedInstanceState?.getString(STATE_FOCUSED_PACKAGE)
        actions = AppActions(this, onProgress = { pkg, p, line -> showProgress(pkg, p, line) }) { reload(network = false) }
        header.text = "Shomer Store"
        footer.text = "Menu"
        footerHint.text = "◀ ▶ tabs · hold OK: more"
        reload(network = true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_TAB, tab)
        outState.putString(STATE_FOCUSED_PACKAGE, renderedPackages.getOrNull(focusedPosition()) ?: pendingFocusPackage)
    }

    override fun onResume() {
        super.onResume()
        devModeUiResumed = true
        if (Catalog.fetchedAt != 0L) reload(network = false)
    }

    override fun onPause() {
        devModeUiResumed = false
        devModeUiGeneration++
        super.onPause()
    }

    private fun reload(network: Boolean) {
        if (loading) {
            // A later filter/refresh request must run against the latest preferences.
            pendingReload = network || pendingReload == true
            return
        }
        loading = true
        drawHeader(if (network) "Checking for apps…" else null)
        val sys = showSystem
        Bg.run(this, {
            if (network || Catalog.fetchedAt == 0L) Catalog.refresh()
            Catalog.build(this, sys)
        }) { res ->
            loading = false
            catalogBuildFailed = res.isFailure
            res.getOrNull()?.let { entries = it }
            drawHeader(null)
            drawList()
            val followUp = pendingReload
            pendingReload = null
            if (followUp != null) reload(network = followUp)
        }
    }

    /** Live install progress on the app's own card; null progress puts the card back. */
    private fun showProgress(pkg: String, progress: Int?, line: String?) {
        if (progress == null) progressByPackage.remove(pkg)
        else progressByPackage[pkg] = InstallProgress(progress, line)
        val shown = visible()
        val i = shown.indexOfFirst { it.packageName == pkg }
        if (i >= 0) adapter.update(i, rowFor(shown[i]))
    }

    private fun drawHeader(status: String?) {
        setTabs(tabs, tab)
        val note = status
            ?: if (catalogBuildFailed) "Could not load apps" else null
            ?: Catalog.releasesError?.let { "Offline: $it" }
            ?: if (!Policy(this).isDeviceOwner) "Not device owner: limited" else null
            ?: if (DevMode.isOn(this)) "Developer mode ON" else null
        setStatus(note)
    }

    private fun visible(): List<Entry> = when (tab) {
        1 -> entries.filter { it.hasUpdate }
        2 -> entries.filter { it.installed }
        else -> entries
    }

    private fun drawList(resetFocus: Boolean = false) {
        val oldPosition = focusedPosition()
        val focusedPackage = if (resetFocus) null else renderedPackages.getOrNull(oldPosition) ?: pendingFocusPackage
        val shown = visible()
        val rows = shown.map { e -> rowFor(e) }
        renderedPackages = shown.map { it.packageName }
        if (rows.isEmpty()) {
            pendingFocusPackage = focusedPackage
            if (!loading && catalogBuildFailed) {
                showRows(listOf(Row("Could not load apps", "OK to retry", onClick = { reload(network = false) })), 0)
                return
            }
            val msg = when {
                loading -> "Loading…"
                tab == 1 -> "No updates"
                else -> "Nothing here"
            }
            showRows(listOf(Row(msg)), 0)
        } else {
            pendingFocusPackage = null
            val exactPosition = if (focusedPackage == null) -1 else renderedPackages.indexOf(focusedPackage)
            showRows(rows, if (exactPosition >= 0) exactPosition else if (resetFocus) 0 else oldPosition)
        }
    }

    private fun rowFor(e: Entry): Row {
            val sub = when {
                e.hasUpdate -> "${e.installedVersion} → ${e.latestVersion}"
                e.installed -> e.installedVersion?.ifEmpty { e.packageName } ?: e.packageName
                else -> "Not installed · ${e.latestVersion}"
            }
            val badge = when {
                e.state?.forced == true -> "Required"
                e.hasUpdate -> "Update"
                !e.installed -> "New"
                else -> "Installed"
            }
            val base = Row(e.label, sub, e.icon, badge,
                onHold = { ListDialog(this, e.label, actions.rows(e)).show() },
                onClick = { open(e) })
        val progress = progressByPackage[e.packageName] ?: return base
        return base.copy(subtitle = progress.line, progress = progress.value, badge = null)
    }

    private fun open(e: Entry) {
        startActivity(Intent(this, AppActivity::class.java).putExtra("pkg", e.packageName))
    }

    override fun onLeftRight(event: KeyEvent): Boolean {
        val next = TabKeys.next(event, currentFocus, tab, tabs.size) ?: return false
        if (next != tab) {
            tab = next
            drawHeader(null)
            drawList(resetFocus = true)
        }
        return true
    }

    override fun onMenu() {
        val rows = mutableListOf(
            Row("Refresh", onClick = { reload(network = true) }),
            Row("Install from file", onClick = { startActivity(Intent(this, FilePickerActivity::class.java)) }),
            Row(if (showSystem) "Hide system apps" else "Show system apps", onClick = {
                showSystem = !showSystem
                reload(network = false)
            }),
            Row(if (DevMode.isOn(this)) "Developer mode: turn off" else "Developer mode", onClick = { devMode() }),
            Row("About", onClick = { about() }),
        )
        ListDialog(this, "Menu", rows).show()
    }

    private fun devMode() {
        when {
            DevMode.isOn(this) -> {
                DevMode.setOn(this, false)
                Guard.sweepAsync(this)
                toastShort("Developer mode off")
                drawHeader(null)
            }
            !DevMode.hasPin(this) -> PinDialog(this, "Set a developer PIN") { first ->
                PinDialog(this, "Enter it again") { second ->
                    if (first == second) {
                        DevMode.setPin(this, first)
                        toastShort("PIN set")
                    } else toastShort("PINs differ")
                }.show()
            }.show()
            else -> {
                val app = applicationContext
                runDevModeCheck({ DevMode.lockedSeconds(app) }) { wait ->
                    if (wait > 0) {
                        toastShort("Try again in $wait s")
                    } else {
                        PinDialog(this, "Developer PIN") { pin ->
                            runDevModeCheck({ DevMode.checkPin(app, pin) }) { ok ->
                                if (ok) {
                                    DevMode.setOn(this, true)
                                    toastShort("Developer mode on until reboot")
                                    drawHeader(null)
                                } else toastShort("Wrong PIN")
                            }
                        }.show()
                    }
                }
            }
        }
    }

    private fun <T> runDevModeCheck(work: () -> T, done: (T) -> Unit) {
        if (!devModeUiResumed || devModeCheckPending) return
        devModeCheckPending = true
        val generation = devModeUiGeneration
        Bg.run(this, work) { result ->
            devModeCheckPending = false
            if (!devModeUiResumed || generation != devModeUiGeneration) return@run
            result.fold(done) { toastShort("Could not check the developer PIN. Try again.") }
        }
    }

    private fun about() {
        val p = prefs
        val last = p.getLong("lastCheck", 0)
        val lines = listOf(
            Row("Shomer Store ${BuildConfig.VERSION_NAME}", "Build ${BuildConfig.VERSION_CODE}"),
            Row("Releases", BuildConfig.RELEASES_REPO + if (BuildConfig.INDEX_PUBKEY.isNotEmpty()) " (signed index)" else ""),
            Row("Device owner", if (Policy(this).isDeviceOwner) "Yes" else "No"),
            Row("Last update check", if (last == 0L) "Not yet" else DateFormat.getDateTimeInstance().format(Date(last))),
            Row("Last required updates", p.getString("lastForced", "")?.ifEmpty { "None" }),
        )
        ListDialog(this, "About", lines).show()
    }
}
