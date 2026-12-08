package com.gastos.di

import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class LocalDatabaseCleanerTest {

    @Test
    fun `a failing vacuum still clears the outbox`() {
        var mainCleared = false
        var outboxCleared = false
        val cleaner = LocalDatabaseCleaner(
            clearMain = { mainCleared = true },
            clearOutbox = { outboxCleared = true },
            compactMain = { throw IOException("vacuum failed") },
            compactOutbox = {}
        )

        val error = assertThrows(IOException::class.java) { cleaner.clear() }

        assertTrue(error.message == "vacuum failed")
        assertTrue(mainCleared)
        assertTrue(outboxCleared)
    }

    @Test
    fun `an outbox clear failure still attempts the main clear`() {
        var mainCleared = false
        val cleaner = LocalDatabaseCleaner(
            clearMain = { mainCleared = true },
            clearOutbox = { throw IOException("outbox locked") },
            compactMain = {},
            compactOutbox = {}
        )

        val error = assertThrows(IOException::class.java) { cleaner.clear() }

        assertTrue(error.message == "outbox locked")
        assertTrue(mainCleared)
    }
}
