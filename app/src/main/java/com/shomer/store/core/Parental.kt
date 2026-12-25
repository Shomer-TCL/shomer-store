package com.shomer.store.core

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.IBinder
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.net.Uri
import android.util.Log

/**
 * Parental controls. One switch, and one choice for each app: allowed, blocked, or only in the car.
 *
 * While the switch is on, a blocked app is hidden by Android itself (device owner): it is in no launcher and no
 * list, nothing can start it, and its notifications go; its data stays. An only-in-the-car app is blocked the
 * same way and let out for the Car app alone, for as long as that is showing it. Messages is held in another way,
 * so that new texts are kept (see [MessagesBlock]). Installs and updates are off,
 * except required updates. While the switch is off nothing is blocked, and the choices are kept.
 *
 * [applied] remembers which apps were hidden here, so an app hidden by hand (or by the Guard) stays as it was.
 */
object Parental {
    private const val TAG = "ShomerParental"
    private const val FILE = "parental"
    /** Where Store 0.1.4 kept its switch and list. */
    private const val OLD_FILE = "ordinary_parental"
    val STATE: Uri get() = Uri.parse("content://com.shomer.store.parental/state")
    const val INSTALLS_OFF = "Parental controls are on, so installs and updates are off. Required updates still come by themselves."

    enum class Choice(val label: String, val chip: String) {
        ALLOWED("Allowed", "Allowed"), BLOCKED("Blocked", "Blocked"), CAR("Only in the car", "Car only")
    }

    /** Let out for the car right now, and the Car app's own token for it. Never saved: a restart blocks them again. */
    private val lifted = mutableSetOf<String>()
    private var carToken: IBinder? = null
    private var carDeath: IBinder.DeathRecipient? = null

    /** False until this process has looked over every app's uninstall lock once: an uninstall may have been cut off. */
    private var keptChecked = false

    /** Messages is being changed right now, and Android refuses that for an app on the protected list. */
    @Volatile private var moving = false

    /** Only for [bringOver]. A sweep asks for the state while it holds its own lock, so it must not wait for a [reconcile]. */
    private val first = Any()

    /** The car is showing an only-in-the-car app; if the Store went away now, that app would close. */
    @Synchronized
    fun carShowing(): Boolean = lifted.isNotEmpty()

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun set(c: Context, key: String): Set<String> = prefs(c).getStringSet(key, emptySet()).orEmpty().toSet()

    /**
     * The switch and the choices, all from one moment. Never waits for [reconcile], so a screen can ask at any time.
     * The first look after an update from Store 0.1.4 brings over what that one had.
     */
    internal fun state(c: Context): ParentalState = kept(prefs(c).all) ?: bringOver(c)

    private fun kept(all: Map<String, *>): ParentalState? {
        val revision = all["revision"] as? Long ?: return null
        fun names(key: String) = (all[key] as? Set<*>).orEmpty().filterIsInstance<String>().filterTo(HashSet(), ParentalState::canBlock)
        return ParentalState(all["on"] == true, names("blocked"), names("car"), revision.coerceAtLeast(0))
    }

    private fun bringOver(c: Context): ParentalState = synchronized(first) {
        kept(prefs(c).all)?.let { return it }
        val old = c.getSharedPreferences(OLD_FILE, Context.MODE_PRIVATE)
        // A test build of the full controls, never released, kept its choices here without a number.
        val had = prefs(c).all.takeIf { p -> listOf("on", "blocked", "car").any(p::containsKey) }?.let { kept(it + ("revision" to 0L)) }
            ?: ParentalState.fromStore014(old.getBoolean("enabled", false),
                old.getStringSet("blocked", emptySet()).orEmpty(), old.getLong("revision", 0))
        // The old file stays, so when this could not be saved the next start brings it over again.
        if (!write(c, had)) Log.w(TAG, "could not save what Store 0.1.4 had")
        had
    }

    private fun write(c: Context, s: ParentalState): Boolean = prefs(c).edit().putBoolean("on", s.on)
        .putStringSet("blocked", s.blocked).putStringSet("car", s.car).putLong("revision", s.revision).commit()

    /** All of it or nothing; Home and the others are told at once. */
    @Synchronized
    internal fun change(c: Context, update: (ParentalState) -> ParentalState): Boolean {
        val old = state(c)
        val next = old.changed(update)
        if (next == old) return true
        if (!write(c, next)) { write(c, old); return false }
        c.contentResolver.notifyChange(STATE, null)
        return true
    }

    fun isOn(c: Context): Boolean = state(c).on
    fun blocked(c: Context): Set<String> = state(c).blocked
    fun carOnly(c: Context): Set<String> = state(c).car
    fun recorded(c: Context): Set<String> = state(c).recorded

    /** Blocked on the phone right now (only-in-the-car apps too). */
    fun isBlocked(c: Context, pkg: String): Boolean = state(c).isBlocked(pkg)

    fun choice(c: Context, pkg: String): Choice = when (pkg) {
        in blocked(c) -> Choice.BLOCKED
        in carOnly(c) -> Choice.CAR
        else -> Choice.ALLOWED
    }

    /** What a sweep must leave alone: our own apps that are hidden, and Messages while it is being changed. */
    fun heldBack(c: Context): Set<String> {
        val s = state(c)
        val hidden = if (s.on) (ParentalState.ownBlockable - ParentalState.MESSAGES).filterTo(HashSet()) { it in s.recorded } else HashSet()
        if (moving) hidden += ParentalState.MESSAGES
        return hidden
    }

    /** The choices to offer for [pkg]: what it can have, and what it has now. */
    fun offered(c: Context, pkg: String, now: Choice): List<Choice> = Choice.values().filter {
        it == Choice.ALLOWED || it == now || blockable(c, pkg) && (it != Choice.CAR || ParentalState.canBeCarOnly(pkg))
    }

    /** False when Android could not save it or would not hide / show an app. */
    fun setOn(c: Context, on: Boolean): Boolean {
        if (on && !Policy(c).isDeviceOwner) return false
        if (on && ParentalState.CAR_APP in recorded(c)) endCarSession(c)
        return turn(c, on)
    }

    @Synchronized
    private fun turn(c: Context, on: Boolean): Boolean {
        if (!change(c) { it.copy(on = on) }) return false
        // A running developer session ends here: with it on, installs would be open.
        if (on) runCatching { DevMode.reconcile(c) }.onFailure { Log.w(TAG, "developer session", it) }
        return reconcile(c)
    }

    fun choose(c: Context, pkg: String, choice: Choice): Boolean {
        if (choice != Choice.ALLOWED && !blockable(c, pkg)) return false
        if (choice == Choice.CAR && !ParentalState.canBeCarOnly(pkg)) return false
        if (pkg == ParentalState.CAR_APP && choice != Choice.ALLOWED && isOn(c)) endCarSession(c)
        return keep(c, pkg, choice)
    }

    /**
     * The Car app is about to go. Hiding it kills it, and what it changed on the phone (night mode, the place from
     * the car's GPS) would stay so: it is asked to end first. It tells the Store that its screen is gone while it does,
     * so nothing here may hold the lock. An older Car app doesn't know the question, and a stuck one is not waited for.
     */
    private fun endCarSession(c: Context) {
        val ask = Thread {
            runCatching {
                c.contentResolver.acquireUnstableContentProviderClient("com.shomer.aare.carapps")
                    ?.use { it.call("end_session", null, null) }
            }.onSuccess { Log.i(TAG, "the car session: ${it?.getBoolean("ended")}") }.onFailure { Log.w(TAG, "end the car session", it) }
        }
        ask.start()
        ask.join(8_000)
    }

    @Synchronized
    private fun keep(c: Context, pkg: String, choice: Choice): Boolean {
        val saved = change(c) {
            it.copy(blocked = if (choice == Choice.BLOCKED) it.blocked + pkg else it.blocked - pkg,
                car = if (choice == Choice.CAR) it.car + pkg else it.car - pkg)
        }
        if (!saved) return false
        if (choice != Choice.CAR) lifted -= pkg
        // Without the Car app nothing is shown in the car.
        if (isBlocked(c, ParentalState.CAR_APP)) { dropToken(); lifted.clear() }
        return reconcile(c)
    }

    @Synchronized
    fun allowAll(c: Context): Boolean {
        lifted.clear()
        return change(c) { it.copy(blocked = emptySet(), car = emptySet()) } && reconcile(c)
    }

    /** What the phone can't do without, or what Android has to keep running, is never offered for blocking. */
    fun blockable(c: Context, pkg: String): Boolean = ParentalState.canBlock(pkg) &&
        (pkg in ParentalState.ownBlockable || !Config.isProtected(pkg, c.packageName) && pkg !in inUse(c))

    /** The phone app, the messages app (ours can be blocked and still keep the texts, another one can't), the keyboard and the home screen in use now. */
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

    private fun isHeld(c: Context, policy: Policy, pkg: String) =
        if (pkg == ParentalState.MESSAGES) MessagesBlock.isHeld(c) else policy.isHidden(pkg)

    private fun hold(c: Context, policy: Policy, pkg: String): Boolean = when (pkg) {
        ParentalState.MESSAGES -> moveMessages(c) { MessagesBlock.hold(c) }
        in ParentalState.ownBlockable -> {
            // It leaves the list that keeps our own apps in place, but still can't be uninstalled.
            DevMode.reconcile(c)
            runCatching { c.getSystemService(android.app.admin.DevicePolicyManager::class.java).setUninstallBlocked(policy.admin, pkg, true) }
                .onFailure { Log.w(TAG, "keep $pkg", it) }
            policy.setHidden(pkg, true)
        }
        else -> policy.setHidden(pkg, true)
    }

    private fun release(c: Context, policy: Policy, pkg: String): Boolean = when (pkg) {
        ParentalState.MESSAGES -> !MessagesBlock.isTouched(c) || moveMessages(c) { MessagesBlock.release(c) }
        in ParentalState.ownBlockable -> (!policy.isHidden(pkg) || policy.setHidden(pkg, false)).also { DevMode.reconcile(c) }
        else -> !policy.isHidden(pkg) || policy.setHidden(pkg, false)
    }

    /** Off the protected list for a moment, and back on it. Every sweep in between leaves it off too. */
    private fun moveMessages(c: Context, work: () -> Boolean): Boolean {
        moving = true
        try {
            DevMode.reconcile(c)
            return work()
        } finally {
            moving = false
            DevMode.reconcile(c)
        }
    }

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

        val hide = want.filter { present(c, it) && !isHeld(c, policy, it) }
        // Written first: an app is never hidden without a record that it was done here.
        if (hide.isNotEmpty()) ok = prefs(c).edit().putStringSet("applied", applied + hide).commit()
        if (ok) for (pkg in hide) if (!hold(c, policy, pkg)) { ok = false; Log.w(TAG, "could not block $pkg") }

        // Messages is looked at in any case: left half blocked, it would be of no use to anybody.
        val show = (applied + ParentalState.MESSAGES) - want
        val done = show.filter { !present(c, it) || release(c, policy, it) }
        if (done.size < show.size) { ok = false; Log.w(TAG, "could not unblock ${show - done.toSet()}") }
        if (done.any { it in applied }) ok = prefs(c).edit().putStringSet("applied", set(c, "applied") - done.toSet()).commit() && ok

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
        if (now == before && keptChecked) return
        if (!prefs(c).edit().putStringSet("kept", before + now).commit()) return
        for (pkg in if (keptChecked) now - before else now) runCatching { dpm.setUninstallBlocked(admin, pkg, true) }.onFailure { Log.w(TAG, "keep $pkg", it) }
        for (pkg in before - now) if (!Config.isProtected(pkg, c.packageName)) runCatching { dpm.setUninstallBlocked(admin, pkg, false) }
        prefs(c).edit().putStringSet("kept", now).commit()
        keptChecked = true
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
