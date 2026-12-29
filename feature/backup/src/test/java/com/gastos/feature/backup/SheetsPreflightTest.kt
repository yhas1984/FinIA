package com.gastos.feature.backup

import com.gastos.domain.model.UserProfileMode
import com.gastos.repository.FiscalProfilePreference
import com.gastos.repository.PremiumStatusProvider
import com.google.api.services.drive.Drive
import com.google.api.services.drive.model.File
import com.google.api.services.sheets.v4.Sheets
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SheetsPreflightTest {
    private val account = mockk<DriveAccount> {
        every { id } returns "owner"
        every { email } returns "owner@example.invalid"
    }
    private val links = mockk<SheetsLinkStore> {
        every { getSpreadsheetId(account) } returns "existing"
        every { pendingCreation(account) } returns null
        every { auditOnly } returns false
    }
    private val drive = mockk<Drive>(relaxed = true)
    private val sheets = mockk<Sheets>()
    private val service = spyk(SheetsExportService(mockk(relaxed = true),
        mockk<PremiumStatusProvider> { every { isPremium } returns MutableStateFlow(true) },
        mockk(relaxed = true), mockk(relaxed = true), links, SheetsOperationCoordinator(),
        mockk<FiscalProfilePreference> { coEvery { ledgerMode() } returns UserProfileMode.PARTICULAR }),
        recordPrivateCalls = true)

    private fun provideWorkbook(id: String, role: String) {
        every { service.getLastSignedInAccount() } returns account
        every { service["services"](account) } returns (sheets to drive)
        every { drive.files().get(id).setFields(any()).execute() } returns File().setId(id)
            .setTrashed(false).setMimeType("application/vnd.google-apps.spreadsheet")
            .setOwnedByMe(true).setCapabilities(File.Capabilities().setCanEdit(true))
            .setAppProperties(mapOf("finaiSpace" to role, "finaiWriterId" to "other-writer",
                "finaiSchemaLocale" to "es", "finaiSchemaVersion" to SheetsSchema.SCHEMA_VERSION.toString()))
    }

    private fun assertUnchanged() {
        val files = drive.files()
        verify(exactly = 0) { files.update(any(), any<File>()) }
        verify(exactly = 0) { links.setSpreadsheetId(any(), any()) }
    }

    @Test fun takeoverNeverChangesTheWriterOfAnIncompatibleBook() = runTest {
        provideWorkbook("existing", "AUTONOMO")
        val failure = runCatching { service.takeOverWriter(account, "existing") }.exceptionOrNull()
        assertEquals("SHEETS_OTHER_SPACE", failure?.message)
        assertUnchanged()
    }

    @Test fun rejectedExportDoesNotReplaceTheWorkingLink() = runTest {
        provideWorkbook("candidate", "AUTONOMO")
        val failure = runCatching {
            service.exportToSheets(account, emptyList(), emptyList(), emptyList(), "candidate")
        }.exceptionOrNull()
        assertEquals("SHEETS_OTHER_SPACE", failure?.message)
        assertUnchanged()
    }
}
