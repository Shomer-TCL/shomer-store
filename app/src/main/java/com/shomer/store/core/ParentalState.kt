package com.shomer.store.core

/**
 * The switch and the choices, as kept in private preferences and as handed to our other apps. Nothing here
 * needs Android, so all of it is tested on the build machine.
 *
 * [revision] goes up by one with every change and never back. It carries on from the number Store 0.1.4 had.
 */
internal data class ParentalState(
    val on: Boolean = false, val blocked: Set<String> = emptySet(), val car: Set<String> = emptySet(), val revision: Long = 0,
) {
    /** Every app kept off the phone while the switch is on: blocked, and only in the car. */
    val recorded: Set<String> get() = blocked + car

    fun isBlocked(pkg: String): Boolean = on && canBlock(pkg) && pkg in recorded

    /** The state after [update], or this very one when nothing changed. Names that can't be blocked are dropped. */
    fun changed(update: (ParentalState) -> ParentalState): ParentalState {
        val asked = update(this)
        val clean = asked.copy(blocked = asked.blocked.filterTo(HashSet(), ::canBlock),
            car = asked.car.filterTo(HashSet(), ::canBeCarOnly) - asked.blocked, revision = revision)
        return if (clean == this) this else clean.copy(revision = if (revision == Long.MAX_VALUE) revision else revision + 1)
    }

    companion object {
        /** The row Home 0.1.6 reads at content://com.shomer.store.parental/state. Its names and order are fixed. */
        val columns get() = arrayOf("enabled", "blocked_packages", "revision")

        const val MESSAGES = "com.shomer.messages"
        const val CAMERA = "com.shomer.camera"
        const val CAR_APP = "com.shomer.aare"

        /** Our own apps that can be blocked all the same. They have two choices, allowed and blocked. */
        val ownBlockable = setOf(MESSAGES, CAMERA, CAR_APP)

        private val essential = setOf("com.shomer.store", "com.shomer.launcher", "com.shomer.settings", "com.shomer.phone")
        private val name = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

        /** Home refuses the whole row for one name it can't read, so no other name is ever kept. */
        fun canBlock(pkg: String): Boolean = pkg.length <= 255 && pkg.matches(name) && pkg !in essential

        fun canBeCarOnly(pkg: String): Boolean = canBlock(pkg) && pkg !in ownBlockable

        /** What Store 0.1.4 had (its preferences "ordinary_parental"): the same switch, list and number. */
        fun fromStore014(enabled: Boolean, blocked: Set<String>, revision: Long) =
            ParentalState(enabled, blocked.filterTo(HashSet(), ::canBlock), emptySet(), revision.coerceAtLeast(0))
    }
}
