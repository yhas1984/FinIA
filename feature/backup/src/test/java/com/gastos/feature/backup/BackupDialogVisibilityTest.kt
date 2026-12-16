package com.gastos.feature.backup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupDialogVisibilityTest {

    private fun flags(
        reportDialog: Boolean = false,
        sheetsRecoveryDialog: Boolean = false,
        sheetsRecoveryPreviewDialog: Boolean = false,
        confirmSheetsAction: Boolean = false,
        premiumVerificationPrompt: Boolean = false,
        proDataPrompt: Boolean = false,
        pendingRestore: Boolean = false,
        passwordSetup: Boolean = false,
        deleteCloudConfirmation: Boolean = false
    ) = backupHasOpenDialog(
        reportDialog = reportDialog,
        sheetsRecoveryDialog = sheetsRecoveryDialog,
        sheetsRecoveryPreviewDialog = sheetsRecoveryPreviewDialog,
        confirmSheetsAction = confirmSheetsAction,
        premiumVerificationPrompt = premiumVerificationPrompt,
        proDataPrompt = proDataPrompt,
        pendingRestore = pendingRestore,
        passwordSetup = passwordSetup,
        deleteCloudConfirmation = deleteCloudConfirmation
    )

    @Test
    fun `no dialogs means data screen is safe`() {
        assertFalse(flags())
    }

    @Test
    fun `each backup dialog blocks review`() {
        assertTrue(flags(reportDialog = true))
        assertTrue(flags(sheetsRecoveryDialog = true))
        assertTrue(flags(sheetsRecoveryPreviewDialog = true))
        assertTrue(flags(confirmSheetsAction = true))
        assertTrue(flags(premiumVerificationPrompt = true))
        assertTrue(flags(proDataPrompt = true))
        assertTrue(flags(pendingRestore = true))
        assertTrue(flags(passwordSetup = true))
        assertTrue(flags(deleteCloudConfirmation = true))
    }
}
