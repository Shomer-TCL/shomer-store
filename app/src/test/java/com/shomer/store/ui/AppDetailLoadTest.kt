package com.shomer.store.ui

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

class AppDetailLoadTest {
    @Test fun failureIsNotMistakenForAnAbsentApp() {
        val failed = Result.failure<String?>(IOException("synthetic read failure"))
        assertEquals(AppDetailLoad.Failed, classifyAppDetail(failed))
    }

    @Test fun successfulAbsenceRemainsDistinct() {
        assertEquals(AppDetailLoad.Missing, classifyAppDetail(Result.success<String?>(null)))
    }

    @Test fun successfulDetailsPassThrough() {
        assertEquals(AppDetailLoad.Found("synthetic details"), classifyAppDetail(Result.success("synthetic details")))
    }
}
