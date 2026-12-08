package com.gastos.local.database

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class MigrationBackupCleanerTest {

    @Test
    fun `clear removes backup root with nested pre migration copies`() {
        val temp = Files.createTempDirectory("finai-backup-cleaner").toFile()
        try {
            val backupRoot = File(temp, "db_migration_backups")
            val backup = File(backupRoot, "pre_v19_from_v18_123").apply { mkdirs() }
            File(backup, "gastos_ingresos_db").writeText("legacy-data")
            File(backup, "gastos_ingresos_db-wal").writeText("wal")
            File(backupRoot, ".recovery_attempted_v19").writeText("1")

            MigrationBackupCleaner(backupRoot).clear()

            assertFalse(backupRoot.exists())
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test
    fun `clear is a no-op when backup root does not exist`() {
        val temp = Files.createTempDirectory("finai-backup-cleaner-empty").toFile()
        try {
            val backupRoot = File(temp, "db_migration_backups")

            MigrationBackupCleaner(backupRoot).clear()

            assertFalse(backupRoot.exists())
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test
    fun `clear throws when deletion reports failure and leaves the root`() {
        val temp = Files.createTempDirectory("finai-backup-cleaner-fail").toFile()
        try {
            val backupRoot = File(temp, "db_migration_backups")
            File(backupRoot, "pre_v19_from_v18_123").apply { mkdirs() }

            assertThrows(IOException::class.java) {
                MigrationBackupCleaner(backupRoot) { false }.clear()
            }

            assertTrue(backupRoot.exists())
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test
    fun `clear propagates exception thrown while deleting`() {
        val temp = Files.createTempDirectory("finai-backup-cleaner-throw").toFile()
        try {
            val backupRoot = File(temp, "db_migration_backups").apply { mkdirs() }

            val error = assertThrows(IOException::class.java) {
                MigrationBackupCleaner(backupRoot) { throw IOException("disk error") }.clear()
            }

            assertTrue(error.message == "disk error")
            assertTrue(backupRoot.exists())
        } finally {
            temp.deleteRecursively()
        }
    }
}
