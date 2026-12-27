package com.gastos.di

import com.gastos.local.database.MigrationBackupCleaner
import com.gastos.storage.UserStorageCleaner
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
                clearDatabases = { databaseCleared = true },
                clearSettings = { settingsCleared = true },
                clearMigrationBackups = { MigrationBackupCleaner(backupRoot).clear() },
                clearUserFiles = {}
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
    fun `clearLocalData removes sheets recovery invoice images and document drafts`() {
        val temp = Files.createTempDirectory("finai-local-user-files").toFile()
        try {
            val sheets = File(temp, "sheets-recovery/account").apply { mkdirs() }
            File(sheets, "book-1.gz").writeText("workbook")
            val invoices = File(temp, "invoice_images").apply { mkdirs() }
            File(invoices, "factura-1.jpg").writeText("image")
            val drafts = File(temp, "document_drafts").apply { mkdirs() }
            File(drafts, "draft-1.png").writeText("draft")
            val cloud = File(temp, "cloud-upload").apply { mkdirs() }
            File(cloud, "pending.finai").writeText("backup")

            val cleaner = AppLocalDataCleaner(
                clearDatabases = {},
                clearSettings = {},
                clearMigrationBackups = {},
                clearUserFiles = {
                    UserStorageCleaner(
                        directories = listOf(sheets.parentFile, invoices, drafts, cloud)
                    ).clear()
                }
            )

            runBlocking { cleaner.clearLocalData() }

            assertFalse(requireNotNull(sheets.parentFile).exists())
            assertFalse(invoices.exists())
            assertFalse(drafts.exists())
            assertFalse(cloud.exists())
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test
    fun `clearLocalData propagates backup failure after clearing the other data`() {
        var databaseCleared = false
        var settingsCleared = false
        var userFilesCleared = false
        val cleaner = AppLocalDataCleaner(
            clearDatabases = { databaseCleared = true },
            clearSettings = { settingsCleared = true },
            clearMigrationBackups = { throw IOException("backup delete failed") },
            clearUserFiles = { userFilesCleared = true }
        )

        val error = assertThrows(IOException::class.java) {
            runBlocking { cleaner.clearLocalData() }
        }

        assertTrue(error.message == "backup delete failed")
        assertTrue(databaseCleared)
        assertTrue(settingsCleared)
        assertTrue(userFilesCleared)
    }

    @Test
    fun `clearLocalData propagates user file failure after clearing the other data`() {
        var databaseCleared = false
        var settingsCleared = false
        var backupsCleared = false
        val cleaner = AppLocalDataCleaner(
            clearDatabases = { databaseCleared = true },
            clearSettings = { settingsCleared = true },
            clearMigrationBackups = { backupsCleared = true },
            clearUserFiles = { throw IOException("sheets delete failed") }
        )

        val error = assertThrows(IOException::class.java) {
            runBlocking { cleaner.clearLocalData() }
        }

        assertTrue(error.message == "sheets delete failed")
        assertTrue(databaseCleared)
        assertTrue(settingsCleared)
        assertTrue(backupsCleared)
    }

    @Test
    fun `clearLocalData keeps clearing after an earlier failure`() {
        var settingsCleared = false
        var backupsCleared = false
        var userFilesCleared = false
        val cleaner = AppLocalDataCleaner(
            clearDatabases = { throw IllegalStateException("database locked") },
            clearSettings = { settingsCleared = true },
            clearMigrationBackups = { backupsCleared = true },
            clearUserFiles = { userFilesCleared = true }
        )

        val error = assertThrows(IllegalStateException::class.java) {
            runBlocking { cleaner.clearLocalData() }
        }

        assertTrue(error.message == "database locked")
        assertTrue(settingsCleared)
        assertTrue(backupsCleared)
        assertTrue(userFilesCleared)
    }
}
