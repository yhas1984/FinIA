package com.gastos.local.database

import io.mockk.unmockkStatic
import io.mockk.mockkStatic
import io.mockk.every
import org.junit.After
import org.junit.Before
import com.gastos.extension.availableBackupBytes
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
    @Before
    fun provideStorageSpace() {
        mockkStatic(::availableBackupBytes)
        every { availableBackupBytes(any()) } returns 2L * 1024 * 1024 * 1024
    }

    @After
    fun resetStorageSpace() {
        unmockkStatic(::availableBackupBytes)
    }


    @Test
    fun `zero available bytes skips the backup before copying files`() {
        val root = Files.createTempDirectory("finai-full-disk").toFile()
        try {
            val db = File(root, "db")
            val backup = File(root, "backup")
            writeSyntheticSqliteDb(db, userVersion = 18)
            every { availableBackupBytes(backup) } returns 0L
            val result = PreMigrationDatabaseBackup.backupIfNeeded(db, backup, targetVersion = 19)
            assertEquals(PreMigrationDatabaseBackup.BackupResult.SkippedInsufficientSpace(db.length(), 0L), result)
            assertTrue(backup.listFiles().orEmpty().isEmpty())
            assertTrue(db.exists())
        } finally {
            root.deleteRecursively()
        }
    }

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

    @Test
    fun `restoreLatestBackup preserves original file and tmpDb when final rename fails`() {
        val root = Files.createTempDirectory("finai-pre-mig-rename-fail").toFile()
        try {
            val dbDir = File(root, "databases").apply { mkdirs() }
            val backupRoot = File(root, "backups")
            val dbFile = File(dbDir, "gastos_ingresos_db")
            writeSyntheticSqliteDb(dbFile, userVersion = 18, payloadTag = "good-v18")

            val backup = PreMigrationDatabaseBackup.backupIfNeeded(dbFile, backupRoot, targetVersion = 19, nowMillis = 2000L)
            assertTrue(backup is PreMigrationDatabaseBackup.BackupResult.Created)

            val corruptBytes = "CORRUPT_ORIGINAL".toByteArray()
            dbFile.writeBytes(corruptBytes)

            val ok = PreMigrationDatabaseBackup.restoreLatestBackup(
                dbFile = dbFile,
                backupRoot = backupRoot,
                renameTmpToTarget = { _, _ -> false }
            )
            assertFalse(ok)
            assertTrue(dbFile.exists())
            assertArrayEquals(corruptBytes, dbFile.readBytes())
            assertTrue(File(dbDir, "${dbFile.name}.restore_tmp").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `recoverOnceFromBackup enforces anti-loop marker until cleared`() {
        val root = Files.createTempDirectory("finai-pre-mig-antiloop").toFile()
        try {
            val dbDir = File(root, "databases").apply { mkdirs() }
            val backupRoot = File(root, "backups")
            val dbFile = File(dbDir, "gastos_ingresos_db")
            writeSyntheticSqliteDb(dbFile, userVersion = 18, payloadTag = "good-v18")
            val goodBytes = dbFile.readBytes()

            PreMigrationDatabaseBackup.backupIfNeeded(dbFile, backupRoot, targetVersion = 19, nowMillis = 3000L)
            dbFile.writeText("CORRUPT_1")

            assertTrue(PreMigrationDatabaseBackup.prepareForOpen(dbFile, backupRoot, targetVersion = 19) is PreMigrationDatabaseBackup.BackupResult.Recovered)
            assertArrayEquals(goodBytes, dbFile.readBytes())
            assertTrue(PreMigrationDatabaseBackup.hasRecoveryMarker(backupRoot, targetVersion = 19))

            // Second corruption while marker is still present must not loop
            dbFile.writeText("CORRUPT_2")
            assertFalse(PreMigrationDatabaseBackup.recoverOnceFromBackup(dbFile, backupRoot, targetVersion = 19))

            PreMigrationDatabaseBackup.clearRecoveryMarker(backupRoot, targetVersion = 19)
            assertFalse(PreMigrationDatabaseBackup.hasRecoveryMarker(backupRoot, targetVersion = 19))
            assertTrue(PreMigrationDatabaseBackup.recoverOnceFromBackup(dbFile, backupRoot, targetVersion = 19))
            assertArrayEquals(goodBytes, dbFile.readBytes())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `RecoveringOpenHelperFactory does NOT overwrite valid v19 database with v18 backup on transient error`() {
        val root = Files.createTempDirectory("finai-v19-no-downgrade").toFile()
        try {
            val dbDir = File(root, "databases").apply { mkdirs() }
            val backupRoot = File(root, "backups")
            val dbFile = File(dbDir, "gastos_ingresos_db")

            // Create and back up a v18 DB
            writeSyntheticSqliteDb(dbFile, userVersion = 18, payloadTag = "old-v18-data")
            val backup = PreMigrationDatabaseBackup.backupIfNeeded(dbFile, backupRoot, targetVersion = 19, nowMillis = 4000L)
            assertTrue(backup is PreMigrationDatabaseBackup.BackupResult.Created)

            // Upgrade DB file to valid v19 with new data
            writeSyntheticSqliteDb(dbFile, userVersion = 19, payloadTag = "new-v19-data")
            val v19Bytes = dbFile.readBytes()

            val failingDelegate = io.mockk.mockk<androidx.sqlite.db.SupportSQLiteOpenHelper.Factory> {
                io.mockk.every { create(any()) } returns io.mockk.mockk {
                    io.mockk.every { writableDatabase } throws IllegalStateException("Transient IO or schema error")
                    io.mockk.every { readableDatabase } throws IllegalStateException("Transient IO or schema error")
                }
            }
            val factory = PreMigrationDatabaseBackup.RecoveringOpenHelperFactory(
                dbFile = dbFile,
                backupRoot = backupRoot,
                targetVersion = 19,
                delegate = failingDelegate
            )
            val helper = factory.create(io.mockk.mockk(relaxed = true))

            var thrown: IllegalStateException? = null
            try {
                helper.writableDatabase
            } catch (e: IllegalStateException) {
                thrown = e
            }
            assertTrue(thrown != null)
            // Must NOT have reverted v19 DB to the old v18 backup
            assertEquals(19, PreMigrationDatabaseBackup.readSqliteUserVersion(dbFile))
            assertArrayEquals(v19Bytes, dbFile.readBytes())
            assertFalse(PreMigrationDatabaseBackup.hasRecoveryMarker(backupRoot, targetVersion = 19))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `prepareForOpen with corrupt header keeps corrupt_bak and sidecars until open succeeds`() {
        val root = Files.createTempDirectory("finai-corrupt-bak-timing").toFile()
        try {
            val dbDir = File(root, "databases").apply { mkdirs() }
            val backupRoot = File(root, "no_backup/db_migration_backups")
            val dbFile = File(dbDir, "gastos_ingresos_db")

            // Create a valid v18 backup first
            writeSyntheticSqliteDb(dbFile, userVersion = 18, payloadTag = "good-v18")
            val created = PreMigrationDatabaseBackup.backupIfNeeded(
                dbFile = dbFile,
                backupRoot = backupRoot,
                targetVersion = 19,
                nowMillis = 1000L
            )
            assertTrue(created is PreMigrationDatabaseBackup.BackupResult.Created)

            // Corrupt the live DB header and add -wal/-shm sidecars
            val corruptMainBytes = "NOT_SQLITE_CORRUPT".toByteArray()
            val corruptWalBytes = byteArrayOf(11, 22, 33)
            val corruptShmBytes = byteArrayOf(44, 55, 66)
            dbFile.writeBytes(corruptMainBytes)
            File(dbDir, "${dbFile.name}-wal").writeBytes(corruptWalBytes)
            File(dbDir, "${dbFile.name}-shm").writeBytes(corruptShmBytes)

            val prepResult = PreMigrationDatabaseBackup.prepareForOpen(
                dbFile = dbFile,
                backupRoot = backupRoot,
                targetVersion = 19,
                nowMillis = 2000L
            )
            assertTrue(prepResult is PreMigrationDatabaseBackup.BackupResult.Recovered)
            assertEquals(18, PreMigrationDatabaseBackup.readSqliteUserVersion(dbFile))

            // .corrupt_bak and its sidecars MUST still exist before open() succeeds
            val corruptBak = PreMigrationDatabaseBackup.corruptBackupFile(dbFile)
            val corruptBakWal = PreMigrationDatabaseBackup.corruptSidecarFile(dbFile, "-wal")
            val corruptBakShm = PreMigrationDatabaseBackup.corruptSidecarFile(dbFile, "-shm")
            assertTrue(corruptBak.exists())
            assertArrayEquals(corruptMainBytes, corruptBak.readBytes())
            assertArrayEquals(corruptWalBytes, corruptBakWal.readBytes())
            assertArrayEquals(corruptShmBytes, corruptBakShm.readBytes())

            // Now simulate open() succeeding via RecoveringOpenHelperFactory
            val mockDb = io.mockk.mockk<androidx.sqlite.db.SupportSQLiteDatabase>(relaxed = true)
            val succeedingDelegate = io.mockk.mockk<androidx.sqlite.db.SupportSQLiteOpenHelper.Factory> {
                io.mockk.every { create(any()) } returns io.mockk.mockk(relaxed = true) {
                    io.mockk.every { writableDatabase } returns mockDb
                    io.mockk.every { readableDatabase } returns mockDb
                }
            }
            val factory = PreMigrationDatabaseBackup.RecoveringOpenHelperFactory(
                dbFile = dbFile,
                backupRoot = backupRoot,
                targetVersion = 19,
                hasFreshPreMigrationBackup = false,
                delegate = succeedingDelegate
            )
            factory.create(io.mockk.mockk(relaxed = true)).writableDatabase

            // After open() succeeds, .corrupt_bak and sidecars must be discarded
            assertFalse(corruptBak.exists())
            assertFalse(corruptBakWal.exists())
            assertFalse(corruptBakShm.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `RecoveringOpenHelperFactory retry failure restores corrupt_bak and wal shm sidecars`() {
        val root = Files.createTempDirectory("finai-restore-sidecars").toFile()
        try {
            val dbDir = File(root, "databases").apply { mkdirs() }
            val backupRoot = File(root, "no_backup/db_migration_backups")
            val dbFile = File(dbDir, "gastos_ingresos_db")

            // Create a valid v18 backup
            writeSyntheticSqliteDb(dbFile, userVersion = 18, payloadTag = "backup-v18")
            val created = PreMigrationDatabaseBackup.backupIfNeeded(
                dbFile = dbFile,
                backupRoot = backupRoot,
                targetVersion = 19,
                nowMillis = 1000L
            )
            assertTrue(created is PreMigrationDatabaseBackup.BackupResult.Created)

            // Replace live DB with distinct v18 DB + wal/shm sidecars that will fail migration
            writeSyntheticSqliteDb(dbFile, userVersion = 18, payloadTag = "live-before-fail")
            val liveMainBytes = dbFile.readBytes()
            val liveWalBytes = byteArrayOf(9, 8, 7, 6)
            val liveShmBytes = byteArrayOf(5, 4, 3, 2)
            val walFile = File(dbDir, "${dbFile.name}-wal").apply { writeBytes(liveWalBytes) }
            val shmFile = File(dbDir, "${dbFile.name}-shm").apply { writeBytes(liveShmBytes) }

            val alwaysFailingDelegate = io.mockk.mockk<androidx.sqlite.db.SupportSQLiteOpenHelper.Factory> {
                io.mockk.every { create(any()) } returns io.mockk.mockk(relaxed = true) {
                    io.mockk.every { writableDatabase } throws IllegalStateException("Migration failed twice")
                    io.mockk.every { readableDatabase } throws IllegalStateException("Migration failed twice")
                }
            }
            val factory = PreMigrationDatabaseBackup.RecoveringOpenHelperFactory(
                dbFile = dbFile,
                backupRoot = backupRoot,
                targetVersion = 19,
                hasFreshPreMigrationBackup = true,
                delegate = alwaysFailingDelegate
            )
            val helper = factory.create(io.mockk.mockk(relaxed = true))

            var thrown: IllegalStateException? = null
            try {
                helper.writableDatabase
            } catch (e: IllegalStateException) {
                thrown = e
            }
            assertTrue(thrown != null)

            // Both main DB and -wal / -shm sidecars must be restored from .corrupt_bak*
            assertArrayEquals(liveMainBytes, dbFile.readBytes())
            assertArrayEquals(liveWalBytes, walFile.readBytes())
            assertArrayEquals(liveShmBytes, shmFile.readBytes())
            assertFalse(PreMigrationDatabaseBackup.corruptBackupFile(dbFile).exists())
            assertFalse(PreMigrationDatabaseBackup.corruptSidecarFile(dbFile, "-wal").exists())
            assertFalse(PreMigrationDatabaseBackup.corruptSidecarFile(dbFile, "-shm").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `RecoveringOpenHelperFactory with hasFreshPreMigrationBackup false does not restore old backup on migration error`() {
        val root = Files.createTempDirectory("finai-no-fresh-backup").toFile()
        try {
            val dbDir = File(root, "databases").apply { mkdirs() }
            val backupRoot = File(root, "no_backup/db_migration_backups")
            val dbFile = File(dbDir, "gastos_ingresos_db")

            // Create an old v18 backup
            writeSyntheticSqliteDb(dbFile, userVersion = 18, payloadTag = "stale-backup")
            PreMigrationDatabaseBackup.backupIfNeeded(
                dbFile = dbFile,
                backupRoot = backupRoot,
                targetVersion = 19,
                nowMillis = 1000L
            )

            // Live DB is v18 with newer data, e.g. backup was skipped/failed for this open
            writeSyntheticSqliteDb(dbFile, userVersion = 18, payloadTag = "newer-live-v18")
            val newerLiveBytes = dbFile.readBytes()

            val failingDelegate = io.mockk.mockk<androidx.sqlite.db.SupportSQLiteOpenHelper.Factory> {
                io.mockk.every { create(any()) } returns io.mockk.mockk(relaxed = true) {
                    io.mockk.every { writableDatabase } throws IllegalStateException("Non-corrupt migration error")
                    io.mockk.every { readableDatabase } throws IllegalStateException("Non-corrupt migration error")
                }
            }
            val factory = PreMigrationDatabaseBackup.RecoveringOpenHelperFactory(
                dbFile = dbFile,
                backupRoot = backupRoot,
                targetVersion = 19,
                hasFreshPreMigrationBackup = false,
                delegate = failingDelegate
            )
            val helper = factory.create(io.mockk.mockk(relaxed = true))

            var thrown: IllegalStateException? = null
            try {
                helper.writableDatabase
            } catch (e: IllegalStateException) {
                thrown = e
            }
            assertTrue(thrown != null)

            // Live DB must remain untouched (NOT reverted to stale-backup)
            assertArrayEquals(newerLiveBytes, dbFile.readBytes())
            assertFalse(PreMigrationDatabaseBackup.hasRecoveryMarker(backupRoot, targetVersion = 19))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `prepareForOpen Recovered followed by open migration failure keeps good backup and preserves corrupt_bak`() {
        val root = Files.createTempDirectory("finai-recovered-open-fail").toFile()
        try {
            val dbDir = File(root, "databases").apply { mkdirs() }
            val backupRoot = File(root, "no_backup/db_migration_backups")
            val dbFile = File(dbDir, "gastos_ingresos_db")

            // Create valid v18 backup
            writeSyntheticSqliteDb(dbFile, userVersion = 18, payloadTag = "good-v18-backup")
            val goodBackupBytes = dbFile.readBytes()
            val created = PreMigrationDatabaseBackup.backupIfNeeded(
                dbFile = dbFile,
                backupRoot = backupRoot,
                targetVersion = 19,
                nowMillis = 1000L
            )
            assertTrue(created is PreMigrationDatabaseBackup.BackupResult.Created)

            // Corrupt live DB header + sidecars
            val originalCorruptBytes = "CORRUPT_HEADER_LIVE".toByteArray()
            val originalCorruptWal = byteArrayOf(1, 3, 5, 7)
            val originalCorruptShm = byteArrayOf(2, 4, 6, 8)
            dbFile.writeBytes(originalCorruptBytes)
            File(dbDir, "${dbFile.name}-wal").writeBytes(originalCorruptWal)
            File(dbDir, "${dbFile.name}-shm").writeBytes(originalCorruptShm)

            val prepResult = PreMigrationDatabaseBackup.prepareForOpen(
                dbFile = dbFile,
                backupRoot = backupRoot,
                targetVersion = 19,
                nowMillis = 2000L
            )
            assertTrue(prepResult is PreMigrationDatabaseBackup.BackupResult.Recovered)
            assertArrayEquals(goodBackupBytes, dbFile.readBytes())

            // Simulate subsequent Room open() failing during migration
            val failingDelegate = io.mockk.mockk<androidx.sqlite.db.SupportSQLiteOpenHelper.Factory> {
                io.mockk.every { create(any()) } returns io.mockk.mockk(relaxed = true) {
                    io.mockk.every { writableDatabase } throws IllegalStateException("Migration 18->19 failed")
                    io.mockk.every { readableDatabase } throws IllegalStateException("Migration 18->19 failed")
                }
            }
            val factory = PreMigrationDatabaseBackup.RecoveringOpenHelperFactory(
                dbFile = dbFile,
                backupRoot = backupRoot,
                targetVersion = 19,
                hasFreshPreMigrationBackup = false,
                recoveredBeforeOpen = true,
                delegate = failingDelegate
            )
            val helper = factory.create(io.mockk.mockk(relaxed = true))

            var thrown: IllegalStateException? = null
            try {
                helper.writableDatabase
            } catch (e: IllegalStateException) {
                thrown = e
            }
            assertTrue(thrown != null)

            // Good backup must NOT be overwritten by .corrupt_bak, and .corrupt_bak + sidecars must remain intact
            assertArrayEquals(goodBackupBytes, dbFile.readBytes())
            assertArrayEquals(originalCorruptBytes, PreMigrationDatabaseBackup.corruptBackupFile(dbFile).readBytes())
            assertArrayEquals(originalCorruptWal, PreMigrationDatabaseBackup.corruptSidecarFile(dbFile, "-wal").readBytes())
            assertArrayEquals(originalCorruptShm, PreMigrationDatabaseBackup.corruptSidecarFile(dbFile, "-shm").readBytes())
            assertFalse(PreMigrationDatabaseBackup.hasRecoveryMarker(backupRoot, targetVersion = 19))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `second restoreLatestBackup preserves original corrupt_bak and sidecars`() {
        val root = Files.createTempDirectory("finai-preserve-first-corrupt").toFile()
        try {
            val dbDir = File(root, "databases").apply { mkdirs() }
            val backupRoot = File(root, "no_backup/db_migration_backups")
            val dbFile = File(dbDir, "gastos_ingresos_db")

            writeSyntheticSqliteDb(dbFile, userVersion = 18, payloadTag = "good-v18")
            val goodBytes = dbFile.readBytes()
            PreMigrationDatabaseBackup.backupIfNeeded(dbFile, backupRoot, targetVersion = 19, nowMillis = 1000L)

            val firstCorruptBytes = "FIRST_CORRUPT_ORIGINAL".toByteArray()
            val firstCorruptWal = byteArrayOf(10, 20, 30)
            val firstCorruptShm = byteArrayOf(40, 50, 60)
            dbFile.writeBytes(firstCorruptBytes)
            File(dbDir, "${dbFile.name}-wal").writeBytes(firstCorruptWal)
            File(dbDir, "${dbFile.name}-shm").writeBytes(firstCorruptShm)

            assertTrue(
                PreMigrationDatabaseBackup.restoreLatestBackup(
                    dbFile = dbFile,
                    backupRoot = backupRoot,
                    deletePreviousOnSuccess = false
                )
            )

            // Mutate live DB + sidecars and invoke restoreLatestBackup a second time
            dbFile.writeBytes("SECOND_INTERMEDIATE".toByteArray())
            File(dbDir, "${dbFile.name}-wal").writeBytes(byteArrayOf(99, 99))
            File(dbDir, "${dbFile.name}-shm").writeBytes(byteArrayOf(88, 88))

            assertTrue(
                PreMigrationDatabaseBackup.restoreLatestBackup(
                    dbFile = dbFile,
                    backupRoot = backupRoot,
                    deletePreviousOnSuccess = false
                )
            )

            // Live DB is restored from backup, while .corrupt_bak* still holds FIRST_CORRUPT_ORIGINAL
            assertArrayEquals(goodBytes, dbFile.readBytes())
            assertArrayEquals(firstCorruptBytes, PreMigrationDatabaseBackup.corruptBackupFile(dbFile).readBytes())
            assertArrayEquals(firstCorruptWal, PreMigrationDatabaseBackup.corruptSidecarFile(dbFile, "-wal").readBytes())
            assertArrayEquals(firstCorruptShm, PreMigrationDatabaseBackup.corruptSidecarFile(dbFile, "-shm").readBytes())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `two app launches after corrupt header recovery never revert good v18 DB to corrupt_bak`() {
        val root = Files.createTempDirectory("finai-two-launches-corrupt").toFile()
        try {
            val dbDir = File(root, "databases").apply { mkdirs() }
            val backupRoot = File(root, "no_backup/db_migration_backups")
            val dbFile = File(dbDir, "gastos_ingresos_db")

            writeSyntheticSqliteDb(dbFile, userVersion = 18, payloadTag = "good-v18-backup")
            val goodBackupBytes = dbFile.readBytes()
            PreMigrationDatabaseBackup.backupIfNeeded(dbFile, backupRoot, targetVersion = 19, nowMillis = 1000L)

            val originalCorruptBytes = "CORRUPT_HEADER_LAUNCH_1".toByteArray()
            dbFile.writeBytes(originalCorruptBytes)

            val failingDelegate = io.mockk.mockk<androidx.sqlite.db.SupportSQLiteOpenHelper.Factory> {
                io.mockk.every { create(any()) } returns io.mockk.mockk(relaxed = true) {
                    io.mockk.every { writableDatabase } throws IllegalStateException("Migration 18->19 failed")
                    io.mockk.every { readableDatabase } throws IllegalStateException("Migration 18->19 failed")
                }
            }

            // Launch 1: prepareForOpen recovers corrupt header, then open() fails
            val prep1 = PreMigrationDatabaseBackup.prepareForOpen(dbFile, backupRoot, targetVersion = 19, nowMillis = 2000L)
            assertTrue(prep1 is PreMigrationDatabaseBackup.BackupResult.Recovered)
            val factory1 = PreMigrationDatabaseBackup.RecoveringOpenHelperFactory(
                dbFile = dbFile,
                backupRoot = backupRoot,
                targetVersion = 19,
                hasFreshPreMigrationBackup = false,
                recoveredBeforeOpen = true,
                delegate = failingDelegate
            )
            val firstOpen = runCatching { factory1.create(io.mockk.mockk(relaxed = true)).writableDatabase }
            assertTrue(firstOpen.exceptionOrNull() is IllegalStateException)
            assertArrayEquals(goodBackupBytes, dbFile.readBytes())

            // Launch 2: process restarted, recoveredBeforeOpen is false, open() fails again
            val prep2 = PreMigrationDatabaseBackup.prepareForOpen(dbFile, backupRoot, targetVersion = 19, nowMillis = 3000L)
            val factory2 = PreMigrationDatabaseBackup.RecoveringOpenHelperFactory(
                dbFile = dbFile,
                backupRoot = backupRoot,
                targetVersion = 19,
                hasFreshPreMigrationBackup = prep2 is PreMigrationDatabaseBackup.BackupResult.Created,
                recoveredBeforeOpen = prep2 is PreMigrationDatabaseBackup.BackupResult.Recovered,
                delegate = failingDelegate
            )
            var thrown2: IllegalStateException? = null
            try {
                factory2.create(io.mockk.mockk(relaxed = true)).writableDatabase
            } catch (e: IllegalStateException) {
                thrown2 = e
            }
            assertTrue(thrown2 != null)

            // Good v18 DB must STILL be intact and NOT reverted to .corrupt_bak
            assertEquals(18, PreMigrationDatabaseBackup.readSqliteUserVersion(dbFile))
            assertArrayEquals(goodBackupBytes, dbFile.readBytes())
            assertArrayEquals(originalCorruptBytes, PreMigrationDatabaseBackup.corruptBackupFile(dbFile).readBytes())
        } finally {
            root.deleteRecursively()
        }
    }
}
