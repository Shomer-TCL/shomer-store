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
    private var permissionActionPending = false
    private var loadingPermissions = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pkg = intent.getStringExtra("pkg") ?: run { finish(); return }
        soft.set("Back", "", "")
        load()
    }

    override fun onMenu() = finish()

    override fun onRowFocused(position: Int) {
        val row = adapter.rowAt(position)
        soft.set("Back", "", if (row?.onClick == null) "" else if (row.badge == "On") "Revoke" else if (row.badge == "Off") "Allow" else "Try again")
    }

    private fun load() {
        if (loadingPermissions || isFinishing || isDestroyed) return
        loadingPermissions = true
        keysBlocked = true
        Bg.run(this, { build() }) { res ->
            loadingPermissions = false
            permissionActionPending = false
            keysBlocked = false
            res.fold(onSuccess = { (label, rows) ->
                header.text = "Permissions: $label"
                showRows(rows.ifEmpty { listOf(Row("No permissions")) })
            }, onFailure = {
                header.text = "Permissions: $pkg"
                showRows(listOf(Row("Could not load permissions", "OK to retry", onClick = ::load)), 0)
            })
        }
    }

    private fun build(): Pair<String, List<Row>> {
        val pm = packageManager
        val pi: PackageInfo = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS or PackageManager.MATCH_UNINSTALLED_PACKAGES)
        val appLabel = pi.applicationInfo?.loadLabel(pm)?.toString() ?: pkg
        val names = pi.requestedPermissions ?: return appLabel to emptyList()
        val flags = pi.requestedPermissionsFlags
        val rows = names.indices.map { i ->
            val name = names[i]
            val granted = (flags?.getOrNull(i) ?: 0) and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
            val info = runCatching { pm.getPermissionInfo(name, 0) }.getOrNull()
            val runtime = info != null && info.protection == PermissionInfo.PROTECTION_DANGEROUS
            val label = info?.loadLabel(pm)?.toString()?.takeIf { it != name } ?: name.substringAfterLast('.')
            val state = (if (granted) "Allowed" else "Not allowed") + if (runtime) "" else " (fixed)"
            Triple(runtime, label, Row(label, "$state · $name", badge = if (runtime) (if (granted) "On" else "Off") else null,
                onClick = if (runtime) ({ toggle(name, !granted) }) else null))
        }
        // Runtime permissions (the ones you can change) first.
        return appLabel to rows.sortedWith(compareBy({ !it.first }, { it.second.lowercase() })).map { it.third }
    }

    private fun toggle(perm: String, grant: Boolean) {
        if (permissionActionPending || loadingPermissions || isFinishing || isDestroyed) return
        permissionActionPending = true
        keysBlocked = true
        Bg.run(this, { Policy(this).setPermission(pkg, perm, grant) }) { res ->
            toastShort(if (res.getOrDefault(false)) (if (grant) "Allowed" else "Revoked") else "The phone refused this")
            load()
        }
    }
}
