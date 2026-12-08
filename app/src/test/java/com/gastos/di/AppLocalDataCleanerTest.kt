package com.gastos.di

import com.gastos.local.database.MigrationBackupCleaner
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class AppLocalDataCleanerTest {

    @Test
    fun `clearLocalData clears database settings and migration backups`() {
        val temp = Files.createTempDirectory("finai-local-cleaner").toFile()
        try {
            val backupRoot = File(temp, "db_migration_backups")
            val backup = File(backupRoot, "pre_v19_from_v18_123").apply { mkdirs() }
            File(backup, "gastos_ingresos_db").writeText("legacy-data")
            var databaseCleared = false
            var settingsCleared = false
            val cleaner = AppLocalDataCleaner(
                clearDatabase = { databaseCleared = true },
                clearSettings = { settingsCleared = true },
                clearMigrationBackups = { MigrationBackupCleaner(backupRoot).clear() }
            )

            runBlocking { cleaner.clearLocalData() }

            assertTrue(databaseCleared)
            assertTrue(settingsCleared)
            assertFalse(backupRoot.exists())
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test
    fun `clearLocalData propagates backup failure after clearing the other data`() {
        var databaseCleared = false
        var settingsCleared = false
        val cleaner = AppLocalDataCleaner(
            clearDatabase = { databaseCleared = true },
            clearSettings = { settingsCleared = true },
            clearMigrationBackups = { throw IOException("backup delete failed") }
        )

        val error = assertThrows(IOException::class.java) {
            runBlocking { cleaner.clearLocalData() }
        }

        assertTrue(error.message == "backup delete failed")
        assertTrue(databaseCleared)
        assertTrue(settingsCleared)
    }

    @Test
    fun `clearLocalData keeps clearing after an earlier failure`() {
        var settingsCleared = false
        var backupsCleared = false
        val cleaner = AppLocalDataCleaner(
            clearDatabase = { throw IllegalStateException("database locked") },
            clearSettings = { settingsCleared = true },
            clearMigrationBackups = { backupsCleared = true }
        )

        val error = assertThrows(IllegalStateException::class.java) {
            runBlocking { cleaner.clearLocalData() }
        }

        assertTrue(error.message == "database locked")
        assertTrue(settingsCleared)
        assertTrue(backupsCleared)
    }
}
