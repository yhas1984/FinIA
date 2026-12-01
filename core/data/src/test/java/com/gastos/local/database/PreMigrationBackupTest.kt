package com.gastos.local.database

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class PreMigrationBackupTest {

    private fun writeSyntheticSqliteDb(file: File, userVersion: Int, payloadTag: String = "v$userVersion") {
        val bytes = ByteArray(4096)
        val magic = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
        System.arraycopy(magic, 0, bytes, 0, magic.size)
        ByteBuffer.wrap(bytes, 60, 4)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(userVersion)
        val tagBytes = payloadTag.toByteArray(Charsets.UTF_8)
        System.arraycopy(tagBytes, 0, bytes, 100, tagBytes.size)
        file.writeBytes(bytes)
    }

    @Test
    fun `backupIfNeeded creates copy of sqlite file and wal shm sidecars when version is 18`() {
        val root = Files.createTempDirectory("finai-pre-mig-18").toFile()
        try {
            val dbDir = File(root, "databases").apply { mkdirs() }
            val backupRoot = File(root, "no_backup/db_migration_backups")
            val secretsDir = File(root, "datastore").apply { mkdirs() }
            val secretFile = File(secretsDir, "gemini_secret.preferences_pb").apply { writeText("SECRET_KEY") }

            val dbFile = File(dbDir, "gastos_ingresos_db")
            writeSyntheticSqliteDb(dbFile, userVersion = 18, payloadTag = "legacy-data")
            val walFile = File(dbDir, "gastos_ingresos_db-wal").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            val shmFile = File(dbDir, "gastos_ingresos_db-shm").apply { writeBytes(byteArrayOf(5, 6, 7, 8)) }

            val result = PreMigrationDatabaseBackup.backupIfNeeded(
                dbFile = dbFile,
                backupRoot = backupRoot,
                targetVersion = 19,
                nowMillis = 1_700_000_000_000L
            )

            assertTrue(result is PreMigrationDatabaseBackup.BackupResult.Created)
            val created = result as PreMigrationDatabaseBackup.BackupResult.Created
            assertEquals(18, created.sourceVersion)
            assertArrayEquals(dbFile.readBytes(), File(created.backupDir, dbFile.name).readBytes())
            assertArrayEquals(walFile.readBytes(), File(created.backupDir, walFile.name).readBytes())
            assertArrayEquals(shmFile.readBytes(), File(created.backupDir, shmFile.name).readBytes())
            // Secrets directory must never be copied into backupRoot
            assertFalse(File(created.backupDir, secretFile.name).exists())
            assertEquals("SECRET_KEY", secretFile.readText())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `backupIfNeeded returns NotNeeded when version is already 19`() {
        val root = Files.createTempDirectory("finai-pre-mig-19").toFile()
        try {
            val dbFile = File(root, "gastos_ingresos_db")
            writeSyntheticSqliteDb(dbFile, userVersion = 19)
            val backupRoot = File(root, "backups")

            val result = PreMigrationDatabaseBackup.backupIfNeeded(dbFile, backupRoot, targetVersion = 19)
            assertEquals(PreMigrationDatabaseBackup.BackupResult.NotNeeded, result)
            assertTrue(PreMigrationDatabaseBackup.listBackupDirs(backupRoot).isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `backupIfNeeded handles corrupted sqlite header safely`() {
        val root = Files.createTempDirectory("finai-pre-mig-corrupt").toFile()
        try {
            val dbFile = File(root, "gastos_ingresos_db").apply { writeText("NOT A SQLITE FILE") }
            val backupRoot = File(root, "backups")

            assertNull(PreMigrationDatabaseBackup.readSqliteUserVersion(dbFile))
            val result = PreMigrationDatabaseBackup.backupIfNeeded(dbFile, backupRoot, targetVersion = 19)
            assertTrue(result is PreMigrationDatabaseBackup.BackupResult.Failed)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `restoreLatestBackup recovers corrupted database and removes stale sidecars`() {
        val root = Files.createTempDirectory("finai-pre-mig-restore").toFile()
        try {
            val dbDir = File(root, "databases").apply { mkdirs() }
            val backupRoot = File(root, "backups")
            val dbFile = File(dbDir, "gastos_ingresos_db")
            writeSyntheticSqliteDb(dbFile, userVersion = 18, payloadTag = "good-v18")
            val originalBytes = dbFile.readBytes()

            val backup = PreMigrationDatabaseBackup.backupIfNeeded(dbFile, backupRoot, targetVersion = 19, nowMillis = 1000L)
            assertTrue(backup is PreMigrationDatabaseBackup.BackupResult.Created)

            // Simulate corruption + stale WAL from failed migration
            dbFile.writeBytes("CORRUPTED_BYTES".toByteArray())
            val staleWal = File(dbDir, "gastos_ingresos_db-wal").apply { writeBytes(byteArrayOf(9, 9, 9)) }

            assertTrue(PreMigrationDatabaseBackup.restoreLatestBackup(dbFile, backupRoot))
            assertArrayEquals(originalBytes, dbFile.readBytes())
            assertEquals(18, PreMigrationDatabaseBackup.readSqliteUserVersion(dbFile))
            assertFalse(staleWal.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `restoreLatestBackup returns false when no valid backup exists`() {
        val root = Files.createTempDirectory("finai-pre-mig-empty").toFile()
        try {
            val dbFile = File(root, "gastos_ingresos_db").apply { writeText("CORRUPT") }
            val backupRoot = File(root, "backups")
            assertFalse(PreMigrationDatabaseBackup.restoreLatestBackup(dbFile, backupRoot))
        } finally {
            root.deleteRecursively()
        }
    }
}
