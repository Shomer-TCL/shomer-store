package com.shomer.store

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Bundle
import android.view.KeyEvent
import com.shomer.store.core.Catalog
import com.shomer.store.core.Entry
import com.shomer.store.core.InstallWork
import com.shomer.store.core.Parental
import com.shomer.store.core.ParentalState
import com.shomer.store.core.Policy
import com.shomer.store.core.Updater
import com.shomer.store.core.StoreTabs
import com.shomer.store.core.StoreVisibility
import com.shomer.store.core.StoreTabs.UPDATES
import com.shomer.store.core.StoreTabs.INSTALLED
import com.shomer.store.core.StoreTabs.NEW
import com.shomer.store.dpad.TabKeys
import com.shomer.store.ui.AppActions
import com.shomer.store.ui.Bg
import com.shomer.store.ui.ListDialog
import com.shomer.store.ui.ListScreen
import com.shomer.store.ui.InstallWatch
import com.shomer.store.ui.line
import com.shomer.store.ui.Look
import com.shomer.store.ui.Row
import com.shomer.store.ui.showSystemNotice
import com.shomer.store.ui.toastShort
import java.text.DateFormat
import java.util.Date

/**
 * Updates, Installed and New tabs with their counts; only Installed while parental controls are on. Left/Right switches visible tabs.
 * OK opens an app's page, the right soft key does its main action at once, the left one opens the menu,
 * holding OK shows everything the app allows.
 */
class MainActivity : ListScreen() {

    private companion object {
        const val STATE_TAB = "store.tab"
        const val STATE_FOCUSED_PACKAGE = "store.focusedPackage"
    }

    private var tab = INSTALLED
    /** Nothing pressed since the Store was opened: it may still start on Updates when there are some. */
    private var untouched = true
    private var entries: List<Entry>? = null
    private var shown: List<Entry> = emptyList()
    private var pendingFocusPackage: String? = null
    private var loading = false
    private var checking = false
    private enum class Reload { LOCAL, DAILY, MANUAL }
    private var pendingReload: Reload? = null
    private var refreshResult: Catalog.Refresh? = null
    private data class Loaded(val entries: List<Entry>, val refresh: Catalog.Refresh)
    private var catalogBuildFailed = false
    private var progressByPackage = emptyMap<String, InstallWork.Progress>()
    private val settlingPackages = mutableSetOf<String>()
    private val failedSettlingPackages = mutableSetOf<String>()
    private lateinit var installWatch: InstallWatch
    private lateinit var actions: AppActions

    private val prefs by lazy { getSharedPreferences("store", Context.MODE_PRIVATE) }
    private var showSystem: Boolean
        get() = prefs.getBoolean("showSystem", false)
        set(v) { prefs.edit().putBoolean("showSystem", v).apply() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.let {
            tab = StoreTabs.normalize(it.getInt(STATE_TAB, INSTALLED), Parental.isOn(this))
            untouched = false
            pendingFocusPackage = it.getString(STATE_FOCUSED_PACKAGE)
        }
        actions = AppActions(this) { reload(Reload.LOCAL) }
        installWatch = InstallWatch(this, ::showProgress, actions::reportInstallNotice)
        header.text = "Store"
        soft.set("Menu", "", "")
        drawHeader()
        // Show installed apps and the last complete saved catalog before any daily refresh.
        reload(Reload.LOCAL)
        reload(Reload.DAILY)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_TAB, StoreTabs.normalize(tab, Parental.isOn(this)))
        outState.putString(STATE_FOCUSED_PACKAGE, shown.getOrNull(focusedPosition())?.packageName ?: pendingFocusPackage)
    }

    override fun onResume() {
        super.onResume()
        // Parental controls can have changed while their page was in front, even
        // while the first catalog load was pending. Never wait for the network to
        // remove a tab (and its old rows) that is no longer available.
        drawHeader()
        drawList()
        if (entries != null) {
            reload(Reload.LOCAL)
            if (Catalog.shouldRefresh()) reload(Reload.DAILY)
        }
        installWatch.start()
        showSystemNotice(this)
    }

    override fun onPause() {
        if (::installWatch.isInitialized) installWatch.stop()
        super.onPause()
    }

    private fun reload(request: Reload) {
        if (loading) {
            // In particular, a manual check requested during an automatic fetch must run
            // a second, real fetch after that one; a local rebuild never cancels it.
            val pending = pendingReload
            if (pending == null || request.ordinal > pending.ordinal) pendingReload = request
            if (request == Reload.MANUAL) {
                drawHeader()
            }
            return
        }
        loading = true
        checking = request == Reload.MANUAL || (request == Reload.DAILY && Catalog.shouldRefresh())
        if (checking) refreshResult = null
        drawHeader()
        val sys = showSystem
        val settlingAtStart = settlingPackages.toSet()
        Bg.run(this, {
            Catalog.initialize(applicationContext)
            val result = if (request == Reload.LOCAL) Catalog.Refresh.SKIPPED
                else Catalog.refresh(applicationContext, force = request == Reload.MANUAL)
            // An app behind parental controls shows nowhere but there.
            Loaded(Catalog.build(this, sys).filter { !Parental.isBlocked(this, it.packageName) }, result)
        }) { res ->
            loading = false
            checking = false
            catalogBuildFailed = res.isFailure
            res.getOrNull()?.let {
                entries = it.entries
                settlingPackages.removeAll(settlingAtStart)
                failedSettlingPackages.removeAll(settlingAtStart)
                if (it.refresh != Catalog.Refresh.SKIPPED) refreshResult = it.refresh
            }
            if (res.isFailure) failedSettlingPackages += settlingAtStart
            if (request != Reload.LOCAL && res.isFailure) refreshResult = Catalog.Refresh.FAILED
            if (request == Reload.MANUAL) {
                toastShort(when (refreshResult) {
                    Catalog.Refresh.UPDATED -> "App list updated."
                    else -> "Could not check for updates."
                })
            }
            val followUp = pendingReload
            pendingReload = null
            tab = StoreTabs.initial(tab, Parental.isOn(this), untouched, inTab(UPDATES).any { it.hasUpdate })
            drawHeader()
            drawList()
            if (followUp != null) reload(followUp)
        }
    }

    /** A foreground screen redraws only changed cards; pending and active work lives outside it. */
    private fun showProgress(now: Map<String, InstallWork.Progress>) {
        val old = progressByPackage
        progressByPackage = now
        settlingPackages += old.keys - now.keys
        failedSettlingPackages.removeAll(now.keys)
        for (i in shown.indices) {
            val e = shown[i]
            if (old[e.packageName] != now[e.packageName]) adapter.updateProgress(i, rowFor(e))
        }
        val focused = focusedPosition()
        if (focused >= 0) onRowFocused(focused)
        if ((old.keys - now.keys).isNotEmpty()) reload(Reload.LOCAL)
    }

    private fun inTab(which: Int, parental: ParentalState = Parental.state(this)): List<Entry> {
        if (which !in StoreTabs.visible(parental.on)) return emptyList()
        return entries.orEmpty().mapNotNull { StoreVisibility.display(this,it) }.filter {
            // A previous background build may predate a parental change.
            !parental.isBlocked(it.packageName) && when (which) {
                UPDATES -> !it.storeUpdateHidden && (it.hasUpdate || it.state?.waiting != null)
                INSTALLED -> it.installed
                NEW -> !it.installed
                else -> false
            }
        }
    }

    private fun online(): Boolean = getSystemService(ConnectivityManager::class.java)?.activeNetwork != null

    private fun drawHeader() {
        val parental = Parental.state(this)
        val parentalOn = parental.on
        val visible = StoreTabs.visible(parentalOn)
        tab = StoreTabs.normalize(tab, parentalOn)
        setTabs(visible.map { which ->
            val name = when (which) {
                UPDATES -> "Updates"
                NEW -> "New"
                else -> "Installed"
            }
            val n = inTab(which, parental).size
            if (n == 0) name else "$name $n"
        }, visible.indexOf(tab))
        val failed = Catalog.releasesError != null || refreshResult == Catalog.Refresh.FAILED
        val policyStatus = when {
            Parental.isOn(this) -> "Parental controls are on: installs and updates are off."
            !Policy(this).isDeviceOwner -> "The Store has limited rights on this phone."
            else -> null
        }
        val refreshStatus = when {
            checking || pendingReload == Reload.MANUAL -> "Checking for updates…"
            failed && Catalog.fetchedAt > 0L -> "Check failed. Saved list kept."
            failed && !online() -> "Offline. App list unavailable."
            failed -> "Could not check for updates."
            refreshResult == Catalog.Refresh.UPDATED -> "App list updated."
            else -> null
        }
        // The 240x320 screen has two status lines. Keep the policy visible alongside
        // a short refresh result; the full explanation is shown when no refresh is active.
        val shortPolicy = if (refreshStatus == null) policyStatus else when {
            Parental.isOn(this) -> "Parental controls are on."
            !Policy(this).isDeviceOwner -> "Limited Store rights."
            else -> null
        }
        setStatus(listOfNotNull(refreshStatus, shortPolicy).joinToString("\n").ifEmpty { null })
    }

    private fun drawList(resetFocus: Boolean = false) {
        val parental = Parental.state(this)
        tab = StoreTabs.normalize(tab, parental.on)
        val oldPosition = focusedPosition()
        val focusedPackage = if (resetFocus) null else shown.getOrNull(oldPosition)?.packageName ?: pendingFocusPackage
        shown = inTab(tab, parental)
        if (shown.isEmpty()) {
            pendingFocusPackage = focusedPackage
            showRows(listOf(emptyRow()), 0)
            soft.set("Menu", "", if (emptyRow().onClick != null) "Try again" else "")
            return
        }
        pendingFocusPackage = null
        val exact = if (focusedPackage == null) -1 else shown.indexOfFirst { it.packageName == focusedPackage }
        showRows(shown.map(::rowFor), if (exact >= 0) exact else if (resetFocus) 0 else oldPosition)
    }

    private fun notice(title: String, text: String?, retry: Boolean = false) =
        Row(title, text, kind = Row.Kind.NOTICE, onClick = if (retry) ({ reload(Reload.MANUAL) }) else null)

    private fun emptyRow(): Row = when {
        catalogBuildFailed -> notice("Could not list the apps", "Something went wrong on the phone.", retry = true)
        entries == null || checking && Catalog.fetchedAt == 0L -> notice("One moment…", "Looking for apps")
        tab != INSTALLED && Catalog.fetchedAt == 0L && !online() ->
            notice("You're offline", "Connect to the internet to see updates and new apps.", retry = true)
        tab != INSTALLED && Catalog.fetchedAt == 0L ->
            notice("Can't reach the app list", "The internet works, but the list did not load. Try again in a little while.", retry = true)
        tab == UPDATES && Catalog.releasesError != null -> notice("No known updates", "Saved list may be out of date.", retry = true)
        tab == UPDATES -> notice("Everything is up to date", null)
        tab == NEW && Catalog.releasesError != null -> notice("No known new apps", "Saved list may be out of date.", retry = true)
        tab == NEW -> notice("Nothing new", "Every app we have is already on this phone.")
        else -> notice("No apps to show", null)
    }

    private fun rowFor(e: Entry): Row {
        val latest = e.releases?.latest
        val size = latest?.let { actions.sizeLine(it) }?.let { " · $it" } ?: ""
        val sub = when {
            e.hasUpdate -> "${e.installedVersion} → ${e.latestVersion}$size"
            e.state?.waiting != null -> "${e.state.waiting} is ready, needs a restart"
            e.installed -> e.installedVersion?.ifEmpty { e.packageName } ?: e.packageName
            else -> "${e.latestVersion}$size"
        }
        val base = Row(e.label, sub, e.icon, actions.badge(e),
            onHold = { ListDialog(this, e.label, if (e.packageName in settlingPackages) listOf(Row("Finishing…")) else actions.rows(e)).show() },
            onClick = { startActivity(Intent(this, AppActivity::class.java).putExtra("pkg", e.packageName)) })
        val progress = InstallWork.status(e.packageName)
            ?: if (e.packageName in failedSettlingPackages) {
                // The old entry is not authoritative after an install. Keep potentially stale
                // install/uninstall actions unavailable, but stop the spinner and offer an exact retry.
                return base.copy(subtitle = "Couldn't refresh. OK to retry.", badge = null,
                    onHold = null, onClick = { reload(Reload.LOCAL) })
            } else if (e.packageName in settlingPackages) {
                return base.copy(subtitle = "Finishing…", progress = -1, badge = null)
            } else return base
        return base.copy(subtitle = progress.line(this), progress = progress.percent, badge = null)
    }

    override fun onRowFocused(position: Int) {
        val e = shown.getOrNull(position) ?: return
        val retry = e.packageName in failedSettlingPackages && InstallWork.status(e.packageName) == null
        soft.set("Menu", if (retry) "Retry" else "Details",
            if (e.packageName in settlingPackages) "" else actions.primary(e)?.label ?: "")
    }

    override fun onMain() {
        val e = shown.getOrNull(focusedPosition()) ?: return super.onMain()
        if (e.packageName !in settlingPackages) actions.primary(e)?.run?.invoke()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        untouched = false
        return super.dispatchKeyEvent(event)
    }

    override fun onLeftRight(event: KeyEvent): Boolean {
        val parentalOn = Parental.isOn(this)
        val visible = StoreTabs.visible(parentalOn)
        if (parentalOn) {
            if (tab != INSTALLED) {
                drawHeader()
                drawList()
            }
            // Left/right never navigate to a hidden tab, including on hold or release.
            return true
        }
        val current = visible.indexOf(StoreTabs.normalize(tab, false))
        val next = TabKeys.next(event, currentFocus, current, visible.size) ?: return false
        if (visible[next] != tab) {
            tab = visible[next]
            drawHeader()
            drawList(resetFocus = true)
        }
        return true
    }

    override fun onMenu() {
        val updates = inTab(UPDATES).filter { it.hasUpdate && InstallWork.status(it.packageName) == null && it.packageName !in settlingPackages }
        val rows = mutableListOf<Row>()
        if (updates.size > 1 && !Parental.isOn(this) && !InstallWork.manualBusy()) rows += Row("Update all", "${updates.size} apps, one after another", onClick = {
            if (Parental.isOn(this)) {
                // A dialog queued before controls turned on cannot restore a hidden tab.
                drawHeader()
                drawList()
            } else {
                tab = UPDATES
                drawHeader()
                drawList(resetFocus = true)
                actions.installAll(updates.sortedBy { Updater.turn(this, it.packageName) })
            }
        })
        rows += Row("Check for updates", onClick = { reload(Reload.MANUAL) })
        rows += Row("Parental controls", if (Parental.isOn(this)) "On" else null,
            onClick = { startActivity(Intent(this, ParentalActivity::class.java)) })
        rows += Row("Install from file", if (Parental.isOn(this)) "Off: parental controls are on" else null,
            onClick = { startActivity(Intent(this, FilePickerActivity::class.java)) })
        rows += Row(if (showSystem) "Hide system apps" else "Show system apps", onClick = {
            showSystem = !showSystem
            reload(Reload.LOCAL)
        })
        if (!Parental.isOn(this)) rows += Row("Hidden apps and updates", onClick = ::hiddenApps)
        rows += Row("Theme", Look.choice(this).label, onClick = ::chooseTheme)
        rows += Row("About", onClick = { about() })
        ListDialog(this, "Menu", rows).show()
    }

    private fun hiddenApps() {
        if (Parental.isOn(this)) return
        val records = StoreVisibility.records(this).filter { !Parental.isBlocked(this,it.pkg) }
        val rows = records.map { record ->
            Row(entries.orEmpty().firstOrNull { it.packageName == record.pkg }?.label ?: record.pkg, record.setting, onClick = {
                if (!Parental.isOn(this) && !Parental.isBlocked(this,record.pkg)) {
                    StoreVisibility.show(this,record)
                    drawHeader()
                    drawList()
                    toastShort("Shown again")
                }
            })
        }
        ListDialog(this,"Unhide apps or updates",rows.ifEmpty { listOf(Row("Nothing hidden",kind = Row.Kind.NOTICE)) }).show()
    }

    private fun chooseTheme() {
        val now = Look.choice(this)
        ListDialog(this, "Theme", Look.Choice.values().map { c ->
            Row(c.label, if (c == Look.Choice.SYSTEM) "Light or dark, as the phone is" else null, badge = if (c == now) "Now" else null, onClick = {
                Look.choose(this, c)
                repaint()
            })
        }).show()
    }

    private fun about() {
        val last = prefs.getLong("lastCheck", 0)
        val lines = mutableListOf(
            Row("Store ${BuildConfig.VERSION_NAME}", "Build ${BuildConfig.VERSION_CODE}"),
            Row("Releases", BuildConfig.RELEASES_REPO + if (BuildConfig.INDEX_PUBKEY.isNotEmpty()) " (signed index)" else ""),
            Row("Device owner", if (Policy(this).isDeviceOwner) "Yes" else "No"),
            Row("Last app list refresh", if (Catalog.fetchedAt == 0L) "Not yet" else DateFormat.getDateTimeInstance().format(Date(Catalog.fetchedAt))),
            Row("Last required update check", if (last == 0L) "Not yet" else DateFormat.getDateTimeInstance().format(Date(last))),
            Row("Last required updates", prefs.getString("lastForced", "")?.ifEmpty { "None" }),
        )
        Catalog.releasesError?.let { lines += Row("Last problem", it) }
        ListDialog(this, "About", lines).show()
    }
}
