package com.shomer.store

import android.os.Bundle
import android.os.Environment
import android.text.format.Formatter
import com.shomer.store.core.Updater
import com.shomer.store.core.Verifier
import com.shomer.store.ui.Bg
import com.shomer.store.ui.BusyDialog
import com.shomer.store.ui.ListDialog
import com.shomer.store.ui.ListScreen
import com.shomer.store.ui.Row
import com.shomer.store.ui.toastShort
import java.io.File

/**
 * Local APK install: browse folders on the phone and SD card, pick an .apk. The same checks as
 * for downloaded releases apply (the allowed key, no downgrades).
 */
class FilePickerActivity : ListScreen() {

    private var dir: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        footer.text = "Back: up"; footerHint.text = "OK: open / install"
        val download = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        show(if (download.isDirectory) download else Environment.getExternalStorageDirectory())
    }

    private fun roots(): List<File> {
        val list = mutableListOf(Environment.getExternalStorageDirectory())
        File("/storage").listFiles()?.filter { it.isDirectory && it.name != "emulated" && it.name != "self" && it.canRead() }
            ?.let { list += it }
        return list
    }

    private fun show(d: File?) {
        dir = d
        if (d == null) {
            header.text = "Storage"
            showRows(roots().map { r -> Row(r.path, onClick = { show(r) }) }, 0)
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
        showRows(rows, 0)
    }

    private fun up() {
        val d = dir ?: return finish()
        val isRoot = roots().any { it.path == d.path }
        show(if (isRoot) null else d.parentFile)
    }

    private fun pick(f: File) {
        ListDialog.confirm(this, "Install ${f.name}?", "Install") {
            val busy = BusyDialog(this, "Checking ${f.name}…").also { it.show() }
            Bg.run(this, { Updater.installLocal(this, f) }) { res ->
                busy.dismiss()
                val err = res.exceptionOrNull()
                val text = when {
                    err is Verifier.Rejected -> "Not installed: ${err.message}"
                    err != null -> "Failed: ${err.message}"
                    res.getOrNull()?.ok == true -> null
                    else -> "Failed: ${res.getOrNull()?.message}"
                }
                if (text == null) toastShort("Installed") else ListDialog(this, text, listOf(Row("OK", onClick = {}))).show()
            }
        }
    }

    @Deprecated("Back goes up one folder")
    override fun onBackPressed() {
        if (dir == null) super.onBackPressed() else up()
    }
}
