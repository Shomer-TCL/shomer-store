package com.shomer.store.core

import android.util.Base64
import com.shomer.store.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/**
 * Reads the releases repo. Tag = <package>-<versionName>, one APK per release, a release is
 * forced when its title contains [force]. By default the GitHub releases list is read directly;
 * when an index public key is built in, the signed index.json (made from those releases by
 * tools/make_index.py in the releases repo) is read and its signature checked instead.
 */
object Releases {

    private val FORCE = Regex("(?i)\\[force]")
    private val REMOVABLE = Regex("(?i)\\[removable]")

    fun fetch(fresh: Boolean = false): List<AppReleases> {
        val all = if (Config.useIndex) fromIndex(fresh) else fromGitHub(fresh)
        return group(all)
    }

    fun group(all: List<Release>): List<AppReleases> =
        all.groupBy { it.packageName }
            .map { (pkg, list) ->
                AppReleases(pkg, list.sortedWith { a, b -> compareReleases(b, a) })
            }
            .sortedBy { it.displayName.lowercase() }

    internal fun compareReleases(a: Release, b: Release): Int {
        if (a.versionCode != null && b.versionCode != null) return a.versionCode.compareTo(b.versionCode)
        return Versions.compare(a.versionName, b.versionName)
    }

    /** Splits a tag into package and versionName; null when it doesn't fit the format. */
    fun parseTag(tag: String): Pair<String, String>? {
        val dash = tag.indexOf('-')
        if (dash <= 0 || dash == tag.length - 1) return null
        val pkg = tag.substring(0, dash)
        val ver = tag.substring(dash + 1)
        if (!pkg.matches(Regex("[A-Za-z0-9_.]+"))) return null
        return pkg to ver
    }

    private fun fromGitHub(fresh: Boolean): List<Release> {
        val out = mutableListOf<Release>()
        var page = 1
        while (page <= 20) {
            val url = "${BuildConfig.API_BASE}/repos/${Config.releasesRepo}/releases?per_page=100&page=$page"
            val arr = JSONArray(Http.text(url, "application/vnd.github+json", fresh = fresh))
            if (arr.length() == 0) break
            for (i in 0 until arr.length()) {
                val r = arr.getJSONObject(i)
                if (r.optBoolean("draft")) continue
                val tag = r.optString("tag_name")
                val (pkg, ver) = parseTag(tag) ?: continue
                val title = r.optString("name").ifEmpty { tag }
                val assets = r.optJSONArray("assets") ?: JSONArray()
                var apk: JSONObject? = null
                for (j in 0 until assets.length()) {
                    val a = assets.getJSONObject(j)
                    if (a.optString("name").endsWith(".apk", ignoreCase = true)) { apk = a; break }
                }
                apk ?: continue
                out += Release(
                    packageName = pkg,
                    versionName = ver,
                    versionCode = null,
                    force = FORCE.containsMatchIn(title),
                    apkUrl = apk.getString("browser_download_url"),
                    sha256 = apk.optString("digest").lowercase().takeIf { it.matches(Regex("sha256:[0-9a-f]{64}")) }?.removePrefix("sha256:"),
                    size = apk.optLong("size"),
                    tag = tag,
                    title = title,
                    body = if (r.isNull("body")) "" else r.optString("body"),
                    removable = REMOVABLE.containsMatchIn(title),
                )
            }
            if (arr.length() < 100) break
            page++
        }
        if (page > 20) throw IOException("Release listing exceeded the page limit")
        if (out.map { it.tag }.distinct().size != out.size) throw IOException("Release listing changed during refresh")
        return out
    }

    private fun fromIndex(fresh: Boolean): List<Release> {
        val base = "https://raw.githubusercontent.com/${Config.releasesRepo}/main"
        val body = Http.bytes("$base/index.json", fresh = fresh)
        val sig = Http.bytes("$base/index.json.sig", fresh = fresh)
        if (!verify(body, sig)) throw IOException("index.json signature does not match the built-in key")
        val root = JSONObject(String(body, Charsets.UTF_8))
        if (root.optInt("format") != 1) throw IOException("Unknown index format ${root.optInt("format")}")
        val apps = root.getJSONArray("apps")
        val out = mutableListOf<Release>()
        for (i in 0 until apps.length()) {
            val a = apps.getJSONObject(i)
            val pkg = a.getString("package")
            val tag = a.getString("tag")
            // The tag must agree with the entry, so a renamed entry can't ride on another app's tag.
            val parsed = parseTag(tag) ?: continue
            if (parsed.first != pkg) continue
            out += Release(
                packageName = pkg,
                versionName = a.getString("versionName"),
                versionCode = a.getLong("versionCode"),
                force = a.optBoolean("force"),
                apkUrl = a.getString("apk"),
                sha256 = a.getString("sha256").lowercase(),
                size = a.optLong("size"),
                tag = tag,
                title = a.optString("title").ifEmpty { tag },
                body = a.optString("body"),
                removable = a.optBoolean("removable", false),
            )
        }
        return out
    }

    private fun verify(body: ByteArray, sig: ByteArray): Boolean = try {
        val key = KeyFactory.getInstance("EC")
            .generatePublic(X509EncodedKeySpec(Base64.decode(Config.indexPubKey, Base64.DEFAULT)))
        Signature.getInstance("SHA256withECDSA").run {
            initVerify(key)
            update(body)
            verify(sig)
        }
    } catch (e: Exception) {
        false
    }
}
