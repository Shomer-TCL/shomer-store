package com.shomer.store.dpad

import org.junit.Assert.assertEquals
import org.junit.Test

class HoldScrollTest {
    /** A list of [rows] and a clock moved by hand. */
    private class Phone(val rows: Int, var at: Int = 0) {
        var now = 0L
        private var due: Pair<Long, Runnable>? = null
        val scroll = HoldScroll({ r, ms -> due = now + ms to r }, { due = null }) { delta, _ ->
            val to = at + delta
            if (to in 0 until rows) { at = to; true } else false
        }

        fun pass(ms: Long) {
            val end = now + ms
            while (true) {
                val next = due?.takeIf { it.first <= end } ?: break
                now = next.first
                due = null
                next.second.run()
            }
            now = end
        }
    }

    private fun after(ms: Long) = 1 + if (ms < HoldScroll.START_MS) 0 else 1 + ((ms - HoldScroll.START_MS) / HoldScroll.STEP_MS).toInt()

    @Test fun onePressIsOneRow() = Phone(50).run {
        repeat(3) { scroll.down(1, 0); pass(120); scroll.up(1); pass(1000) }
        assertEquals(3, at)
        scroll.down(-1, 0); pass(120); scroll.up(-1); pass(1000)
        assertEquals(2, at)
    }

    @Test fun heldWithoutSystemRepeats() = Phone(50).run {
        scroll.down(1, 0); pass(2000)
        assertEquals(after(2000), at)
        assertEquals(12, at)
    }

    @Test fun systemRepeatsDoNotAddSpeed() = Phone(50).run {
        scroll.down(1, 0)
        pass(500)
        for (n in 1..30) { scroll.down(1, n); pass(50) }
        assertEquals(after(2000), at)
    }

    @Test fun stopsOnRelease() = Phone(50).run {
        scroll.down(1, 0); pass(1000)
        val there = at
        scroll.up(1); pass(5000)
        assertEquals(there, at)
    }

    @Test fun stopsWhenTheWindowIsLeft() = Phone(50).run {
        scroll.down(1, 0); pass(1000)
        val there = at
        scroll.stop(); pass(1000)
        // The key is still down: its repeats must not start it again.
        for (n in 20..40) { scroll.down(1, n); pass(50) }
        assertEquals(there, at)
    }

    @Test fun stopsAtTheEnds() = Phone(5).run {
        scroll.down(1, 0); pass(10_000)
        assertEquals(4, at)
        scroll.up(1)
        scroll.down(-1, 0); pass(10_000)
        assertEquals(0, at)
    }

    @Test fun theOtherWayTakesOver() = Phone(50, at = 20).run {
        scroll.down(1, 0); pass(HoldScroll.START_MS)
        assertEquals(22, at)
        scroll.down(-1, 0)
        scroll.up(1)
        pass(HoldScroll.START_MS)
        assertEquals(20, at)
    }
}
