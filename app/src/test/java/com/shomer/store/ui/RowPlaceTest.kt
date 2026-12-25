package com.shomer.store.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RowPlaceTest {
    private fun button(title: String) = Row(title, kind = Row.Kind.BUTTON, onClick = {})
    private fun text(title: String) = Row(title, "words", kind = Row.Kind.TEXT)
    private val space = text("Space used")
    private val about = text("About")
    private val pack = text("Package")

    @Test fun theButtonThatComesDoesNotTakeTheRing() {
        assertEquals(1, placeAfter(space, 0, listOf(button("Update"), space, pack)))
        assertEquals(2, placeAfter(space, 0, listOf(button("Install"), about, space, pack)))
    }

    @Test fun theRingFollowsItsTextWhenTheButtonGoes() {
        assertEquals(1, placeAfter(pack, 2, listOf(space, pack)))
    }

    @Test fun aTextThatIsGoneLeavesTheRingNearbyButNotOnTheButton() {
        assertEquals(1, placeAfter(text("Update is off"), 0, listOf(button("Update"), space, pack)))
        assertEquals(1, placeAfter(text("Status"), 1, listOf(button("Update"), space, pack)))
        assertEquals(2, placeAfter(text("Status"), 7, listOf(button("Update"), space, pack)))
    }

    @Test fun theButtonAndTheFirstLoadAreAsBefore() {
        assertEquals(0, placeAfter(button("Install"), 0, listOf(button("Open"), space, pack)))
        assertEquals(0, placeAfter(Row("One moment…", kind = Row.Kind.NOTICE), 0, listOf(button("Install"), pack)))
        assertEquals(-1, placeAfter(null, -1, listOf(button("Install"), pack)))
    }
}
