package com.shomer.store.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ReleaseNotesTest {
    @Test fun keepsWhatIsNewAndDropsTheTechnicalLines() {
        val notes = ReleaseNotes.parse(
            "Store 0.1.3 (versionCode 4).\n\nSource: https://github.com/Shomer-TCL/shomer-store/releases/tag/v0.1.3\n\n" +
                "SHA-256 of shomer-store-0.1.3.apk: a4aace9b\n\nWhat's new\n\n- The Store no longer opens the stock Settings app.\n- Second.\n")
        assertEquals(listOf("The Store no longer opens the stock Settings app.", "Second."), notes.changes)
        assertEquals("", notes.about)
    }

    @Test fun takesTheDescriptionWithoutItsLinks() {
        val notes = ReleaseNotes.parse(
            "Weather 0.1.0 (versionCode 1).\n\nWeather forecast. Based on wave_packages by thooton: https://github.com/thooton/wave_packages\n" +
                "License: GNU GPL version 2.\nSource: https://example.org\n")
        assertEquals("Weather forecast. Based on wave_packages by thooton", notes.about)
        assertEquals(emptyList<String>(), notes.changes)
    }

    @Test fun anEmptyTextIsFine() = assertEquals(ReleaseNotes(emptyList(), ""), ReleaseNotes.parse(""))
}
