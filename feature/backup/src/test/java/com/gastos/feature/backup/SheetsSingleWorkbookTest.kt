package com.gastos.feature.backup

import com.google.api.services.drive.Drive
import com.google.api.services.drive.model.File as DriveFile
import com.google.api.services.sheets.v4.model.*
import io.mockk.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class SheetsSingleWorkbookTest {
    @Test fun `trashed workbook cannot be reported as synchronized or silently replaced`() {
        val drive = mockk<Drive>(relaxed=true)
        val files = drive.files()
        every { files.get("linked").setFields("id,mimeType,trashed,appProperties,ownedByMe,shared,capabilities(canEdit)").execute() } returns
            DriveFile().setId("linked").setTrashed(true).setMimeType("application/vnd.google-apps.spreadsheet")
        assertEquals("SHEETS_LINK_TRASHED",runCatching { SheetsWorkbookAccess.read(drive,"linked") }.exceptionOrNull()?.message)
        verify(exactly=0) { files.create(any()) }
        verify(exactly=0) { files.copy(any(),any()) }
    }
    @Test fun `creation marks the file before any population and records the attempt durably`() {
        val drive = mockk<Drive>(relaxed=true)
        val body = slot<DriveFile>()
        var durable: String? = null
        every { drive.files().create(capture(body)).setFields("id").execute() } answers {
            assertNotNull(durable)
            assertEquals(durable,body.captured.appProperties["finaiCreationToken"])
            DriveFile().setId("only-book")
        }
        assertEquals("only-book", SheetsWorkbookCreation(drive).create(null) { durable = it })
        assertEquals("true", body.captured.appProperties["finaiSpreadsheet"])
        assertEquals("application/vnd.google-apps.spreadsheet", body.captured.mimeType)
    }

    @Test fun `pending creation adopts the file carrying the durable token`() {
        val drive = mockk<Drive>(relaxed = true)
        val files = drive.files()
        val list = mockk<Drive.Files.List>(relaxed = true)
        every { files.list() } returns list
        every { list.setQ(any()) } returns list
        every { list.setFields(any()) } returns list
        every { list.execute() } returns com.google.api.services.drive.model.FileList().setFiles(listOf(
            DriveFile().setId("recovered-book").setMimeType("application/vnd.google-apps.spreadsheet").setTrashed(false)))
        var token: String? = "durable-token"
        assertEquals("recovered-book", SheetsWorkbookCreation(drive).create("durable-token") { token = it })
        assertNull(token)
        verify(exactly = 0) { files.create(any()) }
    }

    @Test fun `two files with the same creation token are rejected`() {
        val drive = mockk<Drive>(relaxed = true)
        val files = drive.files()
        val list = mockk<Drive.Files.List>(relaxed = true)
        every { files.list() } returns list
        every { list.setQ(any()) } returns list
        every { list.setFields(any()) } returns list
        every { list.execute() } returns com.google.api.services.drive.model.FileList().setFiles(listOf(
            DriveFile().setId("a").setMimeType("application/vnd.google-apps.spreadsheet"),
            DriveFile().setId("b").setMimeType("application/vnd.google-apps.spreadsheet")))
        assertEquals("SHEETS_AMBIGUOUS_CREATION",
            runCatching { SheetsWorkbookCreation(drive).create("durable-token") {} }.exceptionOrNull()?.message)
        verify(exactly = 0) { files.create(any()) }
    }

    @Test fun `explicit discard rechecks the token and only then creates one new book`() {
        val drive = mockk<Drive>(relaxed = true)
        val files = drive.files()
        val list = mockk<Drive.Files.List>(relaxed = true)
        every { files.list() } returns list
        every { list.setQ(any()) } returns list
        every { list.setFields(any()) } returns list
        every { list.execute() } returns com.google.api.services.drive.model.FileList().setFiles(emptyList())
        every { files.create(any()).setFields("id").execute() } returns DriveFile().setId("new-book")
        var record: String? = "missing-token"
        assertEquals("new-book", SheetsWorkbookCreation(drive).create("missing-token", recordToken = { record = it }, discardMissing = true))
        assertNotEquals("missing-token", record)
        verify(exactly = 1) { files.create(any()).setFields("id").execute() }
    }

    @Test fun `discard still adopts a file that Drive returns on the final check`() {
        val drive = mockk<Drive>(relaxed = true)
        val files = drive.files()
        val list = mockk<Drive.Files.List>(relaxed = true)
        every { files.list() } returns list
        every { list.setQ(any()) } returns list
        every { list.setFields(any()) } returns list
        every { list.execute() } returns com.google.api.services.drive.model.FileList().setFiles(listOf(
            DriveFile().setId("found-late").setMimeType("application/vnd.google-apps.spreadsheet")))
        var token: String? = "token"
        assertEquals("found-late", SheetsWorkbookCreation(drive).create("token", recordToken = { token = it }, discardMissing = true))
        assertNull(token)
        verify(exactly = 0) { files.create(any()) }
    }

    @Test fun `transient auth failure preserves the token and the next attempt adopts`() {
        val drive = mockk<Drive>(relaxed = true)
        val files = drive.files()
        val list = mockk<Drive.Files.List>(relaxed = true)
        val auth = mockk<com.google.android.gms.auth.GoogleAuthException>(relaxed = true)
        every { files.create(any()).setFields("id").execute() } throws
            com.google.api.client.googleapis.extensions.android.gms.auth.GoogleAuthIOException(auth)
        var token: String? = null
        assertTrue(runCatching { SheetsWorkbookCreation(drive).create(null) { token = it } }.isFailure)
        assertNotNull(token)
        every { files.list() } returns list
        every { list.setQ(any()) } returns list
        every { list.setFields(any()) } returns list
        every { list.execute() } returns com.google.api.services.drive.model.FileList().setFiles(listOf(
            DriveFile().setId("recovered-after-auth").setMimeType("application/vnd.google-apps.spreadsheet")))
        var stored: String? = "keep"
        assertEquals("recovered-after-auth", SheetsWorkbookCreation(drive).create(token) { stored = it })
        assertNull(stored)
        verify(exactly = 1) { files.create(any()).setFields("id").execute() }
    }

    @Test fun `rate limit preserves the token and the next attempt adopts`() {
        val drive = mockk<Drive>(relaxed = true)
        val files = drive.files()
        val list = mockk<Drive.Files.List>(relaxed = true)
        val rateLimit = com.google.api.client.googleapis.json.GoogleJsonResponseException(
            com.google.api.client.http.HttpResponseException.Builder(429, "rate limit", com.google.api.client.http.HttpHeaders()),
            com.google.api.client.googleapis.json.GoogleJsonError().apply { setCode(429) })
        every { files.create(any()).setFields("id").execute() } throws rateLimit
        var token: String? = null
        assertTrue(runCatching { SheetsWorkbookCreation(drive).create(null) { token = it } }.isFailure)
        assertNotNull(token)
        every { files.list() } returns list
        every { list.setQ(any()) } returns list
        every { list.setFields(any()) } returns list
        every { list.execute() } returns com.google.api.services.drive.model.FileList().setFiles(listOf(
            DriveFile().setId("recovered-after-429").setMimeType("application/vnd.google-apps.spreadsheet")))
        var stored: String? = "keep"
        assertEquals("recovered-after-429", SheetsWorkbookCreation(drive).create(token) { stored = it })
        assertNull(stored)
    }

    @Test fun `definitive permission rejection clears the token`() {
        val drive = mockk<Drive>(relaxed = true)
        val files = drive.files()
        val denied = com.google.api.client.googleapis.json.GoogleJsonResponseException(
            com.google.api.client.http.HttpResponseException.Builder(403, "denied", com.google.api.client.http.HttpHeaders()),
            com.google.api.client.googleapis.json.GoogleJsonError().apply { setCode(403) })
        every { files.create(any()).setFields("id").execute() } throws denied
        var token: String? = null
        assertTrue(runCatching { SheetsWorkbookCreation(drive).create(null) { token = it } }.isFailure)
        assertNull(token)
    }

    @Test fun `timeout followed by retry cannot create a second book`() {
        val drive = mockk<Drive>(relaxed=true)
        val files = drive.files()
        val list = mockk<Drive.Files.List>(relaxed = true)
        every { files.list() } returns list
        every { list.setQ(any()) } returns list
        every { list.setFields(any()) } returns list
        every { list.execute() } returns com.google.api.services.drive.model.FileList().setFiles(emptyList())
        var token: String? = null
        every { files.create(any()).setFields("id").execute() } throws java.net.SocketTimeoutException()
        assertTrue(runCatching { SheetsWorkbookCreation(drive).create(token) { token = it } }.isFailure)
        assertNotNull(token)
        assertEquals("SHEETS_CREATION_PENDING",runCatching { SheetsWorkbookCreation(drive).create(token) { token = it } }.exceptionOrNull()?.message)
        verify(exactly=1) { files.create(any()).setFields("id").execute() }
    }

    @Test fun `private recovery preserves formulas notes personal tabs and workbook identity`() {
        val folder = Files.createTempDirectory("sheets-recovery-test").toFile()
        try {
            val book = Spreadsheet().setSpreadsheetId("existing-book").setProperties(SpreadsheetProperties().setLocale("es_ES"))
                .setSheets(listOf(Sheet().setProperties(SheetProperties().setSheetId(1).setTitle("Personal"))
                    .setData(listOf(GridData().setRowData(listOf(RowData().setValues(listOf(CellData()
                        .setUserEnteredValue(ExtendedValue().setFormulaValue("=6*7")).setNote("User note")))))))))
            val file = SheetsRecoverySnapshot.save(folder,"account",book)
            assertEquals(book,SheetsRecoverySnapshot.read(file))
            SheetsRecoverySnapshot.save(folder,"account",book)
            assertEquals(2,folder.listFiles()!!.size)
            repeat(4) { SheetsRecoverySnapshot.save(folder,"account",book) }
            assertEquals(3,SheetsRecoverySnapshot.list(folder,"account","existing-book").size)
            SheetsRecoverySnapshot.save(folder,"other-account",book)
            assertEquals(4,folder.listFiles()!!.size)
        } finally { folder.deleteRecursively() }
    }
}
