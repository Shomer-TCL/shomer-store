package com.shomer.store.core

import android.content.Context
import android.util.AtomicFile
import com.shomer.store.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Only the public GitHub listing is cached on disk. Signed-index mode still verifies its live
 * index every time it is fetched; it must not load unsigned reconstructed records from disk.
 * This is disposable, app-private cache data, not settings or installation state.
 */
internal object CatalogDiskCache {
    private const val MAX_BYTES = 8 * 1024 * 1024
    private fun file(context: Context) = AtomicFile(File(context.cacheDir, "catalog-v1.json"))

    data class Saved(val releases: List<AppReleases>, val at: Long)

    fun read(context: Context): Saved? {
        if (Config.useIndex) return null
        return runCatching {
            val bytes = file(context).openRead().use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    require(n > 0 && output.size() <= MAX_BYTES - n)
                    output.write(buffer, 0, n)
                }
                output.toByteArray()
            }
            val root = JSONObject(String(bytes, Charsets.UTF_8))
            require(root.getInt("format") == 1 && root.getString("repo") == Config.releasesRepo && root.getString("api") == BuildConfig.API_BASE)
            val at = root.getLong("at")
            require(at > 0)
            val list = root.getJSONArray("releases")
            val records = (0 until list.length()).map { i ->
                decodeRecord(list.getJSONObject(i))
            }
            require(records.map { it.tag }.distinct().size == records.size)
            Saved(Releases.group(records), at)
        }.getOrNull()
    }

    // Public GitHub listing records only. Never reconstruct a signed-index record from this cache.
    internal fun decodeRecord(item: JSONObject): Release {
        val tag = item.getString("tag")
        val (pkg, ver) = Releases.parseTag(tag) ?: error("Invalid cached tag")
        return Release(pkg, ver, null, item.getBoolean("force"), item.getString("apkUrl"),
            item.optString("sha256").takeIf { it.matches(Regex("[0-9a-f]{64}")) }, item.getLong("size"),
            tag, item.getString("title"), item.getString("body"), item.optBoolean("removable", false))
    }
    internal fun encodeRecord(r: Release): JSONObject =
        JSONObject().put("tag", r.tag).put("force", r.force).put("apkUrl", r.apkUrl)
            .put("size", r.size).put("title", r.title).put("body", r.body).put("removable", r.removable)
            .put("sha256", r.sha256 ?: JSONObject.NULL)

    fun write(context: Context, snapshot: Saved) {
        if (Config.useIndex) return
        val list = JSONArray()
        snapshot.releases.flatMap { it.releases }.forEach { r ->
            list.put(encodeRecord(r))
        }
        val bytes = JSONObject().put("format", 1).put("repo", Config.releasesRepo)
            .put("api", BuildConfig.API_BASE).put("at", snapshot.at).put("releases", list).toString().toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BYTES) return
        val target = file(context)
        val output = target.startWrite()
        try {
            output.write(bytes)
            target.finishWrite(output)
        } catch (e: Exception) {
            target.failWrite(output)
            throw e
        }
    }
}
