package com.shomer.store

import android.os.Bundle
import com.shomer.store.core.OrdinaryParentalState
import com.shomer.store.ui.ListScreen
import com.shomer.store.ui.OrdinaryPasswordDialog
import com.shomer.store.ui.Row
import com.shomer.store.ui.ListDialog
import com.shomer.store.ui.Bg

/** Owner policy screen; authentication ends when this activity leaves the foreground. */
class OrdinaryParentalActivity : ListScreen() {
    private var authorized = false
    private var password: OrdinaryPasswordDialog? = null
    private var packages: List<Pair<String,String>> = emptyList()
    private var loaded = false
    private var saving = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        header.text = "Parental controls"
        footer.text = "Menu"
        showRows(listOf(Row("Password required")))
        authorize()
    }
    private fun authorize(change: Boolean = false) {
        password = OrdinaryPasswordDialog(this, change) {
            if (!isFinishing && !isDestroyed) {
                authorized = true
                refresh()
            }
        }.also { dialog ->
            dialog.setOnCancelListener { if (!authorized) finish() }
            dialog.show()
        }
    }
    override fun onStop() {
        super.onStop()
        authorized = false
        password?.dismiss()
        finish()
    }
    private fun refresh() {
        if (!authorized) return
        render()
        Bg.run(this, {
            val pm = packageManager
            pm.getInstalledApplications(0).filter { app ->
                OrdinaryParentalState.canBlock(app.packageName) && pm.getLaunchIntentForPackage(app.packageName) != null
            }.map { it.packageName to it.loadLabel(pm).toString() }.sortedBy { it.second.lowercase() }
        }) { result ->
            if (!authorized) return@run
            result.getOrNull()?.let { packages = it; loaded = true }
            render()
        }
    }
    private fun render() {
        if (!authorized) return
        val state = OrdinaryParentalState.read(this)
        setStatus("Policy preferences; app enforcement depends on compatible apps.")
        val rows = mutableListOf(Row(if (state.enabled) "Controls on" else "Controls off",
            "OK to change", onClick = { update(state.revision) { it.copy(enabled = !it.enabled) } }))
        if (!loaded) rows.add(Row("Loading apps…"))
        for ((pkg,label) in packages) {
            val blocked = pkg in state.blocked
            rows.add(Row(label, pkg, badge = if (blocked) "Blocked" else "Allowed",
                onClick = { update(state.revision) { it.copy(blocked = if (blocked) it.blocked - pkg else it.blocked + pkg) } }))
        }
        showRows(rows)
    }
    private fun update(revision: Long, change: (OrdinaryParentalState.State) -> OrdinaryParentalState.State) {
        if (!authorized || saving) return
        saving = true
        Bg.run(this, { OrdinaryParentalState.change(this, revision, change) }) { result ->
            saving = false
            if (!authorized) return@run
            if (!result.getOrDefault(false)) toast("Could not save; review the current settings and try again.")
            render()
        }
    }
    override fun onMenu() {
        if (!authorized || saving) return
        ListDialog(this, "Parental controls", listOf(
            Row("Change password", onClick = { authorize(true) }),
            Row("Refresh", onClick = { refresh() })
        )).show()
    }
}
