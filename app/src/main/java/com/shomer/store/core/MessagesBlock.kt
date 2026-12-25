package com.shomer.store.core

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PersistableBundle
import android.util.Log

/**
 * How Messages is blocked. Every other blocked app is hidden, and Android then treats it as gone. The app that
 * receives the texts can't be treated so: while it is gone nobody saves them. So Messages is suspended instead.
 * Android doesn't open a suspended app and shows none of its notifications, but still hands it the texts.
 *
 * Suspending leaves two gaps, and both are closed by switching off its screens, one by one, for as long as it is
 * blocked: a screen of Messages that is open inside another app (a text begun in Contacts) would stay open, and
 * the app would stay in the launcher's list. The screen that takes "send a text to" stays on, for without it Android
 * takes away the right to receive texts; it can't open, being suspended.
 *
 * Android refuses all of this for an app on the Store's own protected list, so [Parental] takes Messages off that
 * list around [hold] and [release].
 */
internal object MessagesBlock {
    private const val TAG = "ShomerParental"
    private const val PKG = ParentalState.MESSAGES
    private const val SAYS = "Messages is blocked by parental controls. New texts are kept."

    private fun maySwitch(c: Context) =
        c.checkSelfPermission(android.Manifest.permission.CHANGE_COMPONENT_ENABLED_STATE) == PackageManager.PERMISSION_GRANTED

    private fun suspended(c: Context) = runCatching { c.packageManager.isPackageSuspended(PKG) }.getOrDefault(false)

    /** Its screens, without the one Android needs. An update may bring new ones, so they are looked up each time. */
    private fun screens(c: Context): List<ComponentName> {
        val pm = c.packageManager
        val needed = pm.queryIntentActivities(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")).setPackage(PKG),
            PackageManager.MATCH_DISABLED_COMPONENTS or PackageManager.MATCH_ALL).mapTo(HashSet()) { it.activityInfo.name }
        return runCatching { pm.getPackageInfo(PKG, PackageManager.GET_ACTIVITIES or PackageManager.MATCH_DISABLED_COMPONENTS) }
            .getOrNull()?.activities.orEmpty().filter { it.name !in needed }.map { ComponentName(PKG, it.name) }
    }

    private fun off(c: Context, screen: ComponentName) =
        c.packageManager.getComponentEnabledSetting(screen) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED

    fun isHeld(c: Context): Boolean = suspended(c) && (!maySwitch(c) || screens(c).all { off(c, it) })

    /** Anything of the block still there. */
    fun isTouched(c: Context): Boolean = suspended(c) || maySwitch(c) && screens(c).any { off(c, it) }

    fun hold(c: Context): Boolean {
        if (!suspended(c) && !bySystem(c, true)) byOwner(c, true)
        // One look for all, and Messages keeps running: it may be saving a text this moment.
        if (maySwitch(c)) for (s in screens(c)) if (!off(c, s)) switch(c, s, PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
        return isHeld(c)
    }

    fun release(c: Context): Boolean {
        if (maySwitch(c)) for (s in screens(c)) if (off(c, s)) switch(c, s, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        // Android counts the two ways apart, so both are taken back.
        if (suspended(c)) bySystem(c, false)
        if (suspended(c)) byOwner(c, false)
        return !isTouched(c)
    }

    private fun switch(c: Context, screen: ComponentName, state: Int) = runCatching {
        c.packageManager.setComponentEnabledSetting(screen, state, PackageManager.DONT_KILL_APP)
    }.onFailure { Log.w(TAG, "screen ${screen.shortClassName}", it) }

    /** With our own words on the screen that comes up instead. For apps with the phone's own key; others use [byOwner]. */
    private fun bySystem(c: Context, on: Boolean): Boolean = runCatching {
        val info = Class.forName("android.content.pm.SuspendDialogInfo")
        val builder = Class.forName("android.content.pm.SuspendDialogInfo\$Builder")
        val says = if (!on) null else builder.getConstructor().newInstance().let {
            builder.getMethod("setMessage", String::class.java).invoke(it, SAYS)
            builder.getMethod("build").invoke(it)
        }
        val left = PackageManager::class.java.getMethod("setPackagesSuspended", Array<String>::class.java, Boolean::class.javaPrimitiveType,
            PersistableBundle::class.java, PersistableBundle::class.java, info)
            .invoke(c.packageManager, arrayOf(PKG), on, null, null, says) as Array<*>
        left.isEmpty()
    }.getOrElse { Log.i(TAG, "suspend=$on without our own words: ${it.cause ?: it}"); false }

    private fun byOwner(c: Context, on: Boolean): Boolean = runCatching {
        c.getSystemService(DevicePolicyManager::class.java).setPackagesSuspended(Policy(c).admin, arrayOf(PKG), on).isEmpty()
    }.getOrElse { Log.w(TAG, "suspend=$on", it); false }
}
