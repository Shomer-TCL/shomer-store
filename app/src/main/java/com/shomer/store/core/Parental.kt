package com.shomer.store.core

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.IBinder
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.util.Log

/**
 * Parental controls. One switch, and one choice for each app: allowed, blocked, or only in the car.
 *
 * While the switch is on, a blocked app is hidden by Android itself (device owner): it is in no launcher and no
 * list, nothing can start it, and its notifications go; its data stays. An only-in-the-car app is blocked the
 * same way and let out for the Car app alone, for as long as that is showing it. Installs and updates are off,
 * except required updates. While the switch is off nothing is blocked, and the choices are kept.
 *
 * [applied] remembers which apps were hidden here, so an app hidden by hand (or by the Guard) stays as it was.
 */
object Parental {
    private const val TAG = "ShomerParental"
    private const val FILE = "parental"
    const val INSTALLS_OFF = "Parental controls are on, so installs and updates are off. Required updates still come by themselves."

    enum class Choice(val label: String, val chip: String) {
        ALLOWED("Allowed", "Allowed"), BLOCKED("Blocked", "Blocked"), CAR("Only in the car", "Car only")
    }

    /** Let out for the car right now, and the Car app's own token for it. Never saved: a restart blocks them again. */
    private val lifted = mutableSetOf<String>()
    private var carToken: IBinder? = null
    private var carDeath: IBinder.DeathRecipient? = null

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun set(c: Context, key: String): Set<String> = prefs(c).getStringSet(key, emptySet()).orEmpty().toSet()

    fun isOn(c: Context): Boolean = prefs(c).getBoolean("on", false)
    fun blocked(c: Context): Set<String> = set(c, "blocked")
    fun carOnly(c: Context): Set<String> = set(c, "car")
    fun recorded(c: Context): Set<String> = blocked(c) + carOnly(c)

    /** Blocked on the phone right now (only-in-the-car apps too). */
    fun isBlocked(c: Context, pkg: String): Boolean = isOn(c) && pkg in recorded(c)

    fun choice(c: Context, pkg: String): Choice = when (pkg) {
        in blocked(c) -> Choice.BLOCKED
        in carOnly(c) -> Choice.CAR
        else -> Choice.ALLOWED
    }

    /** False when Android could not save it or would not hide / show an app. */
    @Synchronized
    fun setOn(c: Context, on: Boolean): Boolean {
        if (on && !Policy(c).isDeviceOwner) return false
        if (!prefs(c).edit().putBoolean("on", on).commit()) return false
        // A running developer session ends here: with it on, installs would be open.
        if (on) runCatching { DevMode.reconcile(c) }.onFailure { Log.w(TAG, "developer session", it) }
        return reconcile(c)
    }

    @Synchronized
    fun choose(c: Context, pkg: String, choice: Choice): Boolean {
        if (choice != Choice.ALLOWED && !blockable(c, pkg)) return false
        val saved = prefs(c).edit()
            .putStringSet("blocked", if (choice == Choice.BLOCKED) blocked(c) + pkg else blocked(c) - pkg)
            .putStringSet("car", if (choice == Choice.CAR) carOnly(c) + pkg else carOnly(c) - pkg)
            .commit()
        if (choice != Choice.CAR) lifted -= pkg
        return saved && reconcile(c)
    }

    @Synchronized
    fun allowAll(c: Context): Boolean {
        lifted.clear()
        return prefs(c).edit().remove("blocked").remove("car").commit() && reconcile(c)
    }

    /** What the phone can't do without, or what Android has to keep running, is never offered for blocking. */
    fun blockable(c: Context, pkg: String): Boolean = !Config.isProtected(pkg, c.packageName) && pkg !in inUse(c)

    /** The phone app, the messages app, the keyboard and the home screen in use now. */
    private fun inUse(c: Context): Set<String> = setOfNotNull(
        runCatching { c.getSystemService(TelecomManager::class.java)?.defaultDialerPackage }.getOrNull(),
        runCatching { Telephony.Sms.getDefaultSmsPackage(c) }.getOrNull(),
        Settings.Secure.getString(c.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/'),
        c.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName,
    )

    /** Every package with a place in the launcher, hidden and switched-off ones too. */
    fun launchable(c: Context): Set<String> = c.packageManager.queryIntentActivities(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
        PackageManager.MATCH_UNINSTALLED_PACKAGES or PackageManager.MATCH_DISABLED_COMPONENTS,
    ).mapTo(HashSet()) { it.activityInfo.packageName }

    /** Android's own hidden mark says yes for an app that is not there at all, so look first. */
    private fun present(c: Context, pkg: String): Boolean =
        (Verifier.installedInfo(c, pkg)?.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_INSTALLED != 0

    /**
     * Puts the phone in the state the choices ask for. Runs at every start, on boot, every sweep, after every
     * package change and after every install; doing it again changes nothing.
     */
    @Synchronized
    fun reconcile(c: Context): Boolean {
        val policy = Policy(c)
        if (!policy.isDeviceOwner) return false
        val on = isOn(c)
        val applied = set(c, "applied")
        val want = if (on) recorded(c).filterTo(HashSet()) { it !in lifted && blockable(c, it) } else emptySet()
        var ok = true

        val hide = want.filter { present(c, it) && !policy.isHidden(it) }
        // Written first: an app is never hidden without a record that it was done here.
        if (hide.isNotEmpty()) ok = prefs(c).edit().putStringSet("applied", applied + hide).commit()
        if (ok) for (pkg in hide) if (!policy.setHidden(pkg, true)) { ok = false; Log.w(TAG, "could not block $pkg") }

        val show = applied - want
        val done = show.filter { !present(c, it) || !policy.isHidden(it) || policy.setHidden(it, false) }
        if (done.size < show.size) { ok = false; Log.w(TAG, "could not unblock ${show - done.toSet()}") }
        if (done.isNotEmpty()) ok = prefs(c).edit().putStringSet("applied", set(c, "applied") - done.toSet()).commit() && ok

        keepInstalled(c, on)
        return ok
    }

    /** While on, apps can't be uninstalled around the password (from Settings, or anything else). */
    private fun keepInstalled(c: Context, on: Boolean) {
        val dpm = c.getSystemService(android.app.admin.DevicePolicyManager::class.java)
        val admin = Policy(c).admin
        val before = set(c, "kept")
        val now = if (!on) emptySet() else c.packageManager.getInstalledPackages(PackageManager.MATCH_UNINSTALLED_PACKAGES).filter {
            val flags = it.applicationInfo?.flags ?: 0
            flags and ApplicationInfo.FLAG_INSTALLED != 0 && flags and ApplicationInfo.FLAG_SYSTEM == 0 &&
                !Config.isProtected(it.packageName, c.packageName) && Verifier.installedAllowed(c, it.packageName)
        }.mapTo(HashSet()) { it.packageName }
        if (now == before) return
        if (!prefs(c).edit().putStringSet("kept", before + now).commit()) return
        for (pkg in now - before) runCatching { dpm.setUninstallBlocked(admin, pkg, true) }.onFailure { Log.w(TAG, "keep $pkg", it) }
        for (pkg in before - now) if (!Config.isProtected(pkg, c.packageName)) runCatching { dpm.setUninstallBlocked(admin, pkg, false) }
        prefs(c).edit().putStringSet("kept", now).commit()
    }

    /** Uninstall from the Store; with controls on, the screen has asked the password first. */
    fun uninstall(c: Context, pkg: String): Installer.Outcome {
        if (isBlocked(c, pkg)) return Installer.Outcome(false, "Blocked by parental controls")
        val kept = pkg in set(c, "kept")
        val dpm = c.getSystemService(android.app.admin.DevicePolicyManager::class.java)
        if (kept) runCatching { dpm.setUninstallBlocked(Policy(c).admin, pkg, false) }
        return try { Installer.uninstall(c, pkg) } finally {
            if (kept) synchronized(this) {
                // Forget the old mark, so the next look puts it back if the app is still there.
                prefs(c).edit().putStringSet("kept", set(c, "kept") - pkg).commit()
                reconcile(c)
            }
        }
    }

    /** The Car app is about to show [pkg]. Only an only-in-the-car app is let out, and only while [token] lives. */
    @Synchronized
    fun carOpen(c: Context, pkg: String, token: IBinder): Boolean {
        if (!isOn(c)) return true
        if (pkg !in carOnly(c)) return pkg !in blocked(c)
        if (carToken !== token) {
            dropToken()
            val app = c.applicationContext
            val death = IBinder.DeathRecipient { carClosed(app, token) }
            try { token.linkToDeath(death, 0) } catch (_: android.os.RemoteException) { return false }
            carToken = token
            carDeath = death
        }
        lifted += pkg
        reconcile(c)
        return !Policy(c).isHidden(pkg)
    }

    /** The car's screen is gone, or the Car app is ([only] = the token that died). */
    @Synchronized
    fun carClosed(c: Context, only: IBinder? = null) {
        if (only != null && only !== carToken) return
        dropToken()
        if (lifted.isEmpty()) return
        lifted.clear()
        reconcile(c)
    }

    private fun dropToken() {
        carDeath?.let { d -> runCatching { carToken?.unlinkToDeath(d, 0) } }
        carToken = null
        carDeath = null
    }
}
