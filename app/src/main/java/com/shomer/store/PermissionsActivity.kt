package com.shomer.store

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.Bundle
import com.shomer.store.core.Policy
import com.shomer.store.ui.Bg
import com.shomer.store.ui.ListScreen
import com.shomer.store.ui.Row
import com.shomer.store.ui.toastShort

/** Every permission the app asks for; OK grants or revokes the runtime ones. */
class PermissionsActivity : ListScreen() {

    private lateinit var pkg: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pkg = intent.getStringExtra("pkg") ?: run { finish(); return }
        footer.text = "Back"; footerHint.text = "OK: grant / revoke"
        load()
    }

    private fun load() {
        Bg.run(this, { build() }) { res ->
            val rows = res.getOrDefault(emptyList())
            showRows(rows.ifEmpty { listOf(Row("No permissions")) })
        }
    }

    private fun build(): List<Row> {
        val pm = packageManager
        val pi: PackageInfo = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS or PackageManager.MATCH_UNINSTALLED_PACKAGES)
        runOnUiThread { header.text = "Permissions: ${pi.applicationInfo?.loadLabel(pm) ?: pkg}" }
        val names = pi.requestedPermissions ?: return emptyList()
        val flags = pi.requestedPermissionsFlags ?: IntArray(names.size)
        val rows = names.indices.map { i ->
            val name = names[i]
            val granted = flags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
            val info = runCatching { pm.getPermissionInfo(name, 0) }.getOrNull()
            val runtime = info != null && info.protection == PermissionInfo.PROTECTION_DANGEROUS
            val label = info?.loadLabel(pm)?.toString()?.takeIf { it != name } ?: name.substringAfterLast('.')
            val state = (if (granted) "Allowed" else "Not allowed") + if (runtime) "" else " (fixed)"
            Triple(runtime, label, Row(label, "$state · $name", badge = if (runtime) (if (granted) "On" else "Off") else null,
                onClick = if (runtime) ({ toggle(name, !granted) }) else null))
        }
        // Runtime permissions (the ones you can change) first.
        return rows.sortedWith(compareBy({ !it.first }, { it.second.lowercase() })).map { it.third }
    }

    private fun toggle(perm: String, grant: Boolean) {
        Bg.run(this, { Policy(this).setPermission(pkg, perm, grant) }) { res ->
            toastShort(if (res.getOrDefault(false)) (if (grant) "Allowed" else "Revoked") else "The phone refused this")
            load()
        }
    }
}
