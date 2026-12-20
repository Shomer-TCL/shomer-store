package com.shomer.store.core

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InstallStagingTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun overlappingAttemptsOwnDifferentFiles() {
        val dir = File(temp.root, "staging")
        val first = withStagedApk(dir) { first ->
            first.writeText("synthetic first attempt")
            var secondPath: File? = null
            val failed = runCatching {
                withStagedApk(dir) { second ->
                    secondPath = second
                    assertNotEquals(first, second)
                    assertEquals(dir, second.parentFile)
                    second.writeText("synthetic second attempt")
                    assertEquals("synthetic first attempt", first.readText())
                    throw IOException("synthetic interruption")
                }
            }
            assertTrue(failed.exceptionOrNull() is IOException)
            assertFalse(checkNotNull(secondPath).exists())
            assertTrue(first.exists())
            assertEquals("synthetic first attempt", first.readText())
            first
        }
        assertFalse(first.exists())
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test fun returnsResultAndCleansOwnedStage() {
        val dir = temp.newFolder()
        val result = withStagedApk(dir) { staged ->
            assertTrue(staged.isFile)
            staged.writeText("synthetic completed attempt")
            staged.readText()
        }
        assertEquals("synthetic completed attempt", result)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test fun invalidStagingDirectoryDoesNotCallConsumer() {
        val bad = temp.newFile()
        bad.writeText("synthetic original")
        var called = false
        val failure = runCatching { withStagedApk(bad) { called = true } }
        assertTrue(failure.exceptionOrNull() is IOException)
        assertFalse(called)
        assertEquals("synthetic original", bad.readText())
    }
}
