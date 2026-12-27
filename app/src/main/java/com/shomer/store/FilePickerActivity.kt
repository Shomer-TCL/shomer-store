package com.shomer.store

import android.os.Bundle
import android.os.Environment
import android.text.format.Formatter
import com.shomer.store.core.Parental
import com.shomer.store.core.Updater
import com.shomer.store.core.Verifier
import com.shomer.store.ui.Bg
import com.shomer.store.ui.BusyDialog
import com.shomer.store.ui.ListDialog
import com.shomer.store.ui.ListScreen
import com.shomer.store.ui.Row
import com.shomer.store.ui.askRestart
import com.shomer.store.ui.toastShort
import java.io.File

/**
 * Local APK install: browse folders on the phone and SD card, pick an .apk. The same checks as
 * for downloaded releases apply (the allowed key, no downgrades).
 */
class FilePickerActivity : ListScreen() {

    private companion object {
        const val STATE_FOLDER = "picker.folder"
        const val STATE_FOCUSED_PATH = "picker.focusedPath"
    }

    private var dir: File? = null
    private var displayedPaths: List<String?> = emptyList()
    private var installing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        soft.set("Cancel", "", "")
        val download = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val initial = if (download.isDirectory) download else Environment.getExternalStorageDirectory()
        val restored = if (savedInstanceState?.containsKey(STATE_FOLDER) == true) {
            savedInstanceState.getString(STATE_FOLDER)?.let { File(it) }
        } else initial
        show(restored, savedInstanceState?.getString(STATE_FOCUSED_PATH))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_FOLDER, dir?.path)
        outState.putString(STATE_FOCUSED_PATH, displayedPaths.getOrNull(focusedPosition()))
    }

    private fun roots(): List<File> {
        val list = mutableListOf(Environment.getExternalStorageDirectory())
        File("/storage").listFiles()?.filter { it.isDirectory && it.name != "emulated" && it.name != "self" && it.canRead() }
            ?.let { list += it }
        return list
    }

    override fun onMenu() = finish()

    override fun onRowFocused(position: Int) {
        val path = displayedPaths.getOrNull(position)
        val apk = path != null && path.endsWith(".apk", true) && !File(path).isDirectory
        soft.set("Cancel", if (adapter.rowAt(position)?.onClick == null) "" else "Select", when {
            adapter.rowAt(position)?.onClick == null -> ""
            apk -> "Install"
            else -> "Open"
        })
    }

    private fun show(d: File?, focusedPath: String? = null) {
        dir = d
        if (Parental.isOn(this)) {
            header.text = "Install from file"
            displayedPaths = emptyList()
            dir = null
            showRows(listOf(Row("Installing is off", Parental.INSTALLS_OFF, kind = Row.Kind.NOTICE)), 0)
            return
        }
        if (d == null) {
            header.text = "Storage"
            val available = roots()
            displayedPaths = available.map { it.path }
            showRows(available.map { r -> Row(r.path, onClick = { show(r) }) }, restorePosition(focusedPath))
            return
        }
        header.text = d.path
        val listed = d.listFiles()
        val items = (listed ?: emptyArray())
            .filter { !it.name.startsWith(".") && (it.isDirectory || it.name.endsWith(".apk", true)) }
            .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
        val rows = mutableListOf(Row("..", "Up", onClick = { up() }))
        rows += items.map { f ->
            if (f.isDirectory) Row("${f.name}/", onClick = { show(f) })
            else Row(f.name, Formatter.formatShortFileSize(this, f.length()), onClick = { pick(f) })
        }
        if (items.isEmpty()) rows += Row(if (listed == null) "Can't read this folder" else "No APK files here")
        displayedPaths = listOf(null) + items.map { it.path }
        showRows(rows, restorePosition(focusedPath))
    }

    private fun restorePosition(path: String?): Int =
        if (path == null) 0 else displayedPaths.indexOf(path).coerceAtLeast(0)

    private fun up() {
        val d = dir ?: return finish()
        val isRoot = roots().any { it.path == d.path }
        show(if (isRoot) null else d.parentFile, focusedPath = d.path)
    }

    private fun pick(f: File) {
        if (installing || isFinishing || isDestroyed) return
        if (!Updater.manualInstallsAllowed(this)) {
            toastShort("Installs are disabled by parental controls")
            return
        }
        ListDialog.confirm(this, "Install ${f.name}?", "Install") {
            if (installing || isFinishing || isDestroyed) return@confirm
            if (!Updater.manualInstallsAllowed(this)) {
                toastShort("Installs are disabled by parental controls")
                return@confirm
            }
            installing = true
            val busy = BusyDialog(this, "Checking ${f.name}…").also { it.show() }
            Bg.run(this, { Updater.installLocal(this, f) }) { res ->
                installing = false
                busy.dismiss()
                val err = res.exceptionOrNull()
                val text = when {
                    err is Verifier.Rejected -> "Not installed: ${err.message}"
                    err != null -> "Failed: ${err.message}"
                    res.getOrNull()?.ok == true -> null
                    else -> "Failed: ${res.getOrNull()?.message}"
                }
                if (res.getOrNull()?.restart == true) askRestart(this)
                else if (text == null) toastShort("Installed") else ListDialog(this, text, listOf(Row("OK", onClick = {}))).show()
            }
        }
    }

    @Deprecated("Back goes up one folder")
    override fun onBackPressed() {
        if (dir == null) super.onBackPressed() else up()
    }
}
