package com.shomer.store.core

import org.junit.Assert.*
import org.junit.Test

class ParentalStateTest {
    private val radio = "test.dummy.radio"
    private val maps = "test.dummy.maps"

    @Test fun essentialAndMalformedPackagesCannotBeBlocked() {
        val never = listOf("com.shomer.store", "com.shomer.launcher", "com.shomer.settings",
            "com.shomer.phone", "", "bad space", "bad", "1.test", "a." + "b".repeat(254))
        for (pkg in never) assertFalse(pkg, ParentalState.canBlock(pkg))
        assertTrue(ParentalState.canBlock(radio))
        assertEquals(setOf(radio), ParentalState().changed { it.copy(blocked = never.toSet() + radio) }.blocked)
        assertEquals(setOf(radio), ParentalState().changed { it.copy(car = never.toSet() + radio) }.car)
        // Not even from a damaged file.
        val damaged = ParentalState(on = true, blocked = never.toSet())
        for (pkg in never) assertFalse(pkg, damaged.isBlocked(pkg))
    }

    @Test fun messagesCameraAndCarCanBeBlockedButNotOnlyInTheCar() {
        val ours = setOf("com.shomer.messages", "com.shomer.camera", "com.shomer.aare")
        val blocked = ParentalState(on = true).changed { it.copy(blocked = ours) }
        assertEquals(ours, blocked.blocked)
        for (pkg in ours) assertTrue(pkg, blocked.isBlocked(pkg))
        for (pkg in ours) assertFalse(pkg, blocked.changed { it.copy(on = false) }.isBlocked(pkg))
        assertEquals(setOf(maps), ParentalState().changed { it.copy(car = ours + maps) }.car)
        for (pkg in ours) assertFalse(pkg, ParentalState.canBeCarOnly(pkg))
        assertTrue(ParentalState.canBeCarOnly(maps))
    }

    @Test fun aSweepLeavesOutWhatIsBlockedAndNothingElse() {
        val all = Config.protectedPackages
        val ours = setOf("com.shomer.messages", "com.shomer.camera", "com.shomer.aare")
        assertTrue(all.containsAll(ours + setOf("com.shomer.store", "com.shomer.phone", "com.shomer.settings", "com.shomer.launcher")))
        try {
            Config.heldBack = { setOf("com.shomer.camera") }
            assertEquals(all - "com.shomer.camera", Config.protectedPackages)
            // Blocked or not, it stays one of ours: no Uninstall, Disable, Force stop or Clear data.
            for (pkg in all) assertTrue(pkg, Config.isProtected(pkg, "com.shomer.store"))
        } finally { Config.heldBack = { emptySet() } }
        assertEquals(all, Config.protectedPackages)
    }

    @Test fun blockedAndCarOnlyAreKeptOffThePhoneOnlyWhileOn() {
        val on = ParentalState(on = true, blocked = setOf(radio), car = setOf(maps))
        assertTrue(on.isBlocked(radio))
        assertTrue(on.isBlocked(maps))
        assertFalse(on.isBlocked("test.dummy.other"))
        val off = on.changed { it.copy(on = false) }
        assertFalse(off.isBlocked(radio))
        assertFalse(off.isBlocked(maps))
        assertEquals("the choices are kept", on.recorded, off.recorded)
        assertFalse(ParentalState().on)
    }

    @Test fun everyChangeCountsOnceAndNoChangeDoesNot() {
        val one = ParentalState().changed { it.copy(blocked = setOf(radio)) }
        assertEquals(1, one.revision)
        assertSame(one, one.changed { it.copy(blocked = setOf(radio)) })
        assertEquals("nobody sets the number by hand", 2, one.changed { it.copy(on = true, revision = 900) }.revision)
        val last = one.copy(revision = Long.MAX_VALUE)
        assertEquals(Long.MAX_VALUE, last.changed { it.copy(on = true) }.revision)
    }

    @Test fun anAppHasOneChoice() {
        val both = ParentalState().changed { it.copy(blocked = setOf(radio), car = setOf(radio, maps)) }
        assertEquals(setOf(radio), both.blocked)
        assertEquals(setOf(maps), both.car)
    }

    @Test fun whatStore014HadComesOver() {
        // Camera and Contacts could be blocked there, and stay on the list.
        val list = setOf(radio, "com.shomer.camera", "com.shomer.contacts")
        assertEquals(ParentalState(true, list, emptySet(), 7), ParentalState.fromStore014(true, list, 7))
        assertEquals(ParentalState(false, list, emptySet(), 7), ParentalState.fromStore014(false, list, 7))
        assertEquals(setOf(radio), ParentalState.fromStore014(true, setOf(radio, "com.shomer.store", "bad"), 1).blocked)
        assertEquals(0, ParentalState.fromStore014(true, list, -5).revision)
        assertEquals("a Store that never had them", ParentalState(), ParentalState.fromStore014(false, emptySet(), 0))
        assertEquals("and it goes on counting", 8, ParentalState.fromStore014(true, list, 7).changed { it.copy(on = false) }.revision)
    }

    @Test fun theRowHomeReadsKeepsItsShape() = assertArrayEquals(arrayOf("enabled", "blocked_packages", "revision"), ParentalState.columns)
}
