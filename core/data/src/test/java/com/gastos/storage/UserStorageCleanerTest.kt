package com.gastos.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class UserStorageCleanerTest {

    @Test
    fun `clear removes every local user data directory and file`() {
        val root = Files.createTempDirectory("finai-user-storage").toFile()
        try {
            val sheets = File(root, "sheets-recovery/account").apply { mkdirs() }
            File(sheets, "book-1.gz").writeText("workbook")
            val invoices = File(root, "invoice_images").apply { mkdirs() }
            File(invoices, "factura-1.jpg").writeBytes(byteArrayOf(1, 2, 3))
            val drafts = File(root, "document_drafts").apply { mkdirs() }
            File(drafts, "draft-1.png").writeBytes(byteArrayOf(4, 5, 6))
            val cloud = File(root, "cloud-upload").apply { mkdirs() }
            File(cloud, "pending.finai").writeText("backup")
            val journal = File(root, "backup_restore_journal.json").apply { writeText("{}") }
            val outbox = File(root, "finai_remote_sync.db").apply { writeText("sqlite") }
            val outboxWal = File(root, "finai_remote_sync.db-wal").apply { writeText("wal") }

            UserStorageCleaner(
                directories = listOf(sheets.parentFile, invoices, drafts, cloud),
                files = listOf(journal, outbox, outboxWal)
            ).clear()

            assertFalse(sheets.parentFile!!.exists())
            assertFalse(invoices.exists())
            assertFalse(drafts.exists())
            assertFalse(cloud.exists())
            assertFalse(journal.exists())
            assertFalse(outbox.exists())
            assertFalse(outboxWal.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `clear removes every registered cache prefix and user preference`() {
        val root = Files.createTempDirectory("finai-user-storage-registry").toFile()
        try {
            val cacheRoot = File(root, "cache").apply { mkdirs() }
            val driveImages = File(cacheRoot, "drive_images").apply { mkdirs() }
            File(driveImages, "photo.jpg").writeText("image")
            val fiscal = File(cacheRoot, "fiscal_exports").apply { mkdirs() }
            File(fiscal, "303.pdf").writeText("pdf")
            val cloudRestore = File(cacheRoot, "cloud_restore_123.finai").apply { writeText("backup") }
            val backupRestore = File(cacheRoot, "backup_restore_456").apply { mkdirs() }
            File(backupRestore, "data.bin").writeText("restore")
            val pdfPreview = File(cacheRoot, "pdf_preview_789.png").apply { writeText("preview") }
            val unrelated = File(cacheRoot, "unrelated.txt").apply { writeText("keep") }
            val clearedPreferences = mutableListOf<String>()

            UserStorageCleaner(
                directories = emptyList(),
                cacheRoot = cacheRoot,
                cachePrefixes = UserLocalDataRegistry.cachePrefixes,
                sharedPreferencesNames = UserLocalDataRegistry.sharedPreferencesNames,
                clearSharedPreferences = { name ->
                    clearedPreferences += name
                    true
                }
            ).clear()

            assertFalse(driveImages.exists())
            assertFalse(fiscal.exists())
            assertFalse(cloudRestore.exists())
            assertFalse(backupRestore.exists())
            assertFalse(pdfPreview.exists())
            assertTrue(unrelated.exists())
            assertEquals(UserLocalDataRegistry.sharedPreferencesNames, clearedPreferences)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `cleaner reports a preference that cannot be cleared`() {
        val failing = UserLocalDataRegistry.sharedPreferencesNames.first()
        val cleared = mutableListOf<String>()
        val cleaner = UserStorageCleaner(
            directories = emptyList(),
            sharedPreferencesNames = UserLocalDataRegistry.sharedPreferencesNames,
            clearSharedPreferences = { name ->
                if (name == failing) false else {
                    cleared += name
                    true
                }
            }
        )

        val error = assertThrows(IOException::class.java) { cleaner.clear() }

        assertTrue(error.message.orEmpty().contains(failing))
        assertEquals(UserLocalDataRegistry.sharedPreferencesNames.drop(1), cleared)
    }

    @Test
    fun `clear keeps deleting the rest and reports the paths that failed`() {
        val root = Files.createTempDirectory("finai-user-storage-fail").toFile()
        try {
            val failing = File(root, "invoice_images").apply { mkdirs() }
            File(failing, "factura-1.jpg").writeText("data")
            val drafts = File(root, "document_drafts").apply { mkdirs() }
            File(drafts, "draft-1.png").writeText("data")
            val cloud = File(root, "cloud-upload").apply { mkdirs() }
            File(cloud, "pending.finai").writeText("data")

            val cleaner = UserStorageCleaner(
                directories = listOf(failing, drafts, cloud),
                deleteDirectory = { dir ->
                    if (dir.name == "invoice_images") false else dir.deleteRecursively()
                }
            )

            val error = assertThrows(IOException::class.java) { cleaner.clear() }

            assertTrue(error.message.orEmpty().contains("invoice_images"))
            assertTrue(failing.exists())
            assertFalse(drafts.exists())
            assertFalse(cloud.exists())
        } finally {
            root.deleteRecursively()
        }
    }
    @Test
    fun `clear removes every registered shared preference and cache prefix`() {
        val root = Files.createTempDirectory("finai-user-storage-registry").toFile()
        try {
            val cache = File(root, "cache").apply { mkdirs() }
            val cacheEntries = UserLocalDataRegistry.cachePrefixes.mapIndexed { index, prefix ->
                if (index % 2 == 0) {
                    File(cache, "${prefix}entry$index").apply { mkdirs() }
                } else {
                    File(cache, "${prefix}entry$index.tmp").apply { writeText("cache") }
                }
            }
            File(cache, "unrelated").writeText("keep")
            val clearedPreferences = mutableListOf<String>()

            UserStorageCleaner(
                directories = emptyList(),
                cacheRoot = cache,
                cachePrefixes = UserLocalDataRegistry.cachePrefixes,
                sharedPreferencesNames = UserLocalDataRegistry.sharedPreferencesNames,
                clearSharedPreferences = { name ->
                    clearedPreferences += name
                    true
                }
            ).clear()

            cacheEntries.forEach { assertFalse(it.exists()) }
            assertTrue(File(cache, "unrelated").exists())
            assertEquals(UserLocalDataRegistry.sharedPreferencesNames, clearedPreferences)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `clear reports a preference that could not be removed`() {
        val root = Files.createTempDirectory("finai-user-storage-prefs-fail").toFile()
        try {
            val cache = File(root, "cache").apply { mkdirs() }
            File(cache, "drive_images").apply { mkdirs() }
            val cleared = mutableListOf<String>()
            val cleaner = UserStorageCleaner(
                directories = emptyList(),
                cacheRoot = cache,
                cachePrefixes = listOf("drive_images"),
                sharedPreferencesNames = listOf("finai_sheets_sync", "finai_drive_sync"),
                clearSharedPreferences = { name ->
                    cleared += name
                    name != "finai_drive_sync"
                }
            )

            val error = assertThrows(IOException::class.java) { cleaner.clear() }

            assertTrue(error.message.orEmpty().contains("finai_drive_sync"))
            assertEquals(listOf("finai_sheets_sync", "finai_drive_sync"), cleared)
            assertFalse(File(cache, "drive_images").exists())
        } finally {
            root.deleteRecursively()
        }
    }

}
