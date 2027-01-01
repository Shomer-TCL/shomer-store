package com.shomer.store.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import com.shomer.store.ui.Ui
import java.util.concurrent.ConcurrentHashMap

/** What the lists show: every app from the releases, plus every installed app. */
class Entry(
    val packageName: String,
    val label: String,
    val icon: Drawable,
    val installedVersion: String?,
    val system: Boolean,
    val releases: AppReleases?,
    val state: Updater.State?,
    val storeUpdateHidden: Boolean = false,
) {
    val installed: Boolean get() = installedVersion != null
    val hasUpdate: Boolean get() = state?.hasUpdate == true
    val latestVersion: String? get() = releases?.latest?.versionName
}

object Catalog {
    private data class Snapshot(val releases: List<AppReleases> = emptyList(), val at: Long = 0)
    @Volatile private var snapshot = Snapshot()
    val releases: List<AppReleases> get() = snapshot.releases
    val fetchedAt: Long get() = snapshot.at
    @Volatile var releasesError: String? = null
        private set
    @Volatile private var lastAttempt: Long = 0
    @Volatile private var initialized = false

    enum class Refresh { SKIPPED, UPDATED, FAILED }

    /** An installed app's label and icon, kept until the app is updated or the language changes. */
    private class Look(val updated: Long, val locales: String, val label: String, val icon: Bitmap)
    private val looks = ConcurrentHashMap<String, Look>()

    /** Read the disposable offline catalog once per process, off the UI thread. */
    fun initialize(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            CatalogDiskCache.read(context)?.let { snapshot = Snapshot(it.releases, it.at) }
            initialized = true
        }
    }

    fun shouldRefresh(now: Long = System.currentTimeMillis()): Boolean =
        !initialized || CatalogFreshness.shouldRefresh(now, fetchedAt, lastAttempt)

    /**
     * Fetch a whole catalog before replacing anything. Automatic callers may skip a fresh
     * snapshot; manual callers always fetch even if an automatic request just finished.
     */
    @Synchronized fun refresh(context: Context, force: Boolean): Refresh {
        initialize(context)
        if (!force && !shouldRefresh()) return Refresh.SKIPPED
        lastAttempt = System.currentTimeMillis()
        return try {
            val all = Releases.fetch(fresh = true)
            VersionPolicy.remember(context, all)
            val at = System.currentTimeMillis()
            snapshot = Snapshot(all, at)
            // Only authoritative successful refreshes expire version-specific hides.
            runCatching { StoreVisibility.reconcileFresh(context, all) }
            releasesError = null
            // Cache I/O is best-effort; successful network data remains live if disk is full.
            runCatching { CatalogDiskCache.write(context, CatalogDiskCache.Saved(all, at)) }
            Refresh.UPDATED
        } catch (e: Exception) {
            releasesError = e.message ?: e.javaClass.simpleName
            Refresh.FAILED
        } finally {
            // Throttle repeated automatic failures from completion, never manual attempts.
            lastAttempt = System.currentTimeMillis()
        }
    }

    /** An app's icon drawn once, small, so a list never loads or scales one while scrolling. */
    private fun small(context: Context, icon: Drawable): Bitmap {
        val px = Ui.dp(context, 48f)
        val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, px, px)
        icon.draw(Canvas(bitmap))
        return bitmap
    }

    private val tiles = ConcurrentHashMap<String, Bitmap>()
    // The Launcher's own colours for the Shomer apps, so a new app looks like it will on the phone.
    private val brand = mapOf(
        "phone" to 0x239A5B, "messages" to 0x2F74E0, "contacts" to 0xC7782B, "clock" to 0x4C5BD4, "email" to 0x3577C8,
        "calendar" to 0xC2453D, "calculator" to 0x4A5668, "camera" to 0x3A4452, "gallery" to 0xA8457C, "music" to 0xD0553A,
        "recorder" to 0xB23B4F, "files" to 0x2E8FA6, "authenticator" to 0x5B4FC9, "store" to 0x1E8C7E, "settings" to 0x5E6B7E,
    )
    private val others = intArrayOf(0x3577C8, 0x1E8C7E, 0xC7782B, 0xA8457C, 0x5B4FC9, 0x239A5B, 0xD0553A, 0x2E8FA6)

    /** An app that is not on the phone has no icon to load: its first letter on a coloured tile, no download. */
    private fun tile(context: Context, pkg: String, label: String): Drawable =
        BitmapDrawable(context.resources, tiles.getOrPut("$pkg $label") {
            val px = Ui.dp(context, 48f)
            val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.color = 0xFF000000.toInt() or (brand[pkg.substringAfterLast('.')] ?: others[(pkg.hashCode() and 0x7fffffff) % others.size])
            val round = px * 0.24f
            canvas.drawRoundRect(0f, 0f, px.toFloat(), px.toFloat(), round, round, paint)
            paint.color = 0xFFFFFFFF.toInt()
            paint.textSize = px * 0.52f
            paint.textAlign = Paint.Align.CENTER
            paint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            canvas.drawText(label.take(1).uppercase(), px / 2f, px / 2f - (paint.ascent() + paint.descent()) / 2, paint)
            bitmap
        })

    fun build(context: Context, showSystem: Boolean): List<Entry> {
        val pm = context.packageManager
        val releaseSnapshot = releases
        val byPkg = releaseSnapshot.associateBy { it.packageName }
        val out = linkedMapOf<String, Entry>()
        for (pi in pm.getInstalledPackages(PackageManager.MATCH_UNINSTALLED_PACKAGES)) {
            val rel = byPkg[pi.packageName]
            val entry = installedEntry(context, pi, rel, showSystem) ?: continue
            out[entry.packageName] = entry
        }
        for (rel in releaseSnapshot) {
            if (rel.packageName !in out) out[rel.packageName] = availableEntry(context, rel)
        }
        return out.values.sortedBy { it.label.lowercase() }
    }

    fun entry(context: Context, pkg: String): Entry? {
        val release = releases.firstOrNull { it.packageName == pkg }
        val info = try {
            context.packageManager.getPackageInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        return info?.let { installedEntry(context, it, release, showSystem = true) }
            ?: release?.let { availableEntry(context, it) }
    }

    private fun installedEntry(context: Context, pi: PackageInfo, rel: AppReleases?, showSystem: Boolean): Entry? {
        val ai = pi.applicationInfo ?: return null
        if (ai.flags and ApplicationInfo.FLAG_INSTALLED == 0) return null
        val system = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0
        if (system && !showSystem && rel == null) return null
        val pm = context.packageManager
        val locales = context.resources.configuration.locales.toLanguageTags()
        val look = looks[pi.packageName]?.takeIf { it.updated == pi.lastUpdateTime && it.locales == locales }
            ?: Look(
                pi.lastUpdateTime,
                locales,
                ai.loadLabel(pm).toString(),
                small(context, runCatching { ai.loadIcon(pm) }.getOrNull() ?: context.getDrawable(android.R.drawable.sym_def_app_icon)!!),
            ).also { looks[pi.packageName] = it }
        return Entry(
            packageName = pi.packageName,
            label = look.label,
            // Each list gets its own copy: one Drawable must not sit in two views at once.
            icon = BitmapDrawable(context.resources, look.icon),
            installedVersion = pi.versionName ?: "",
            system = system,
            releases = rel,
            state = rel?.let { Updater.state(context, it) },
        )
    }

    private fun availableEntry(context: Context, rel: AppReleases): Entry = Entry(
        packageName = rel.packageName,
        label = rel.displayName,
        icon = tile(context, rel.packageName, rel.displayName),
        installedVersion = null,
        system = false,
        releases = rel,
        state = Updater.state(context, rel),
    )
}
