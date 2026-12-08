package com.gastos.storage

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

            assertFalse(sheets.parentFile.exists())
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
}
