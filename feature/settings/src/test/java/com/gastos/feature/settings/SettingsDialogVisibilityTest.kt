package com.gastos.feature.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsDialogVisibilityTest {

    @Test
    fun `no dialogs means settings are safe`() {
        assertFalse(settingsHasOpenDialog(apiKeyDialog = false, notificationPrePrompt = false, deleteApiKeyConfirmation = false, accountDialog = false))
        assertFalse(accountHasOpenDialog(deleteAccountDialog = false, reauthDialog = false, recoverDeviceDialog = false))
    }

    @Test
    fun `each settings dialog blocks review`() {
        assertTrue(settingsHasOpenDialog(apiKeyDialog = true, notificationPrePrompt = false, deleteApiKeyConfirmation = false, accountDialog = false))
        assertTrue(settingsHasOpenDialog(apiKeyDialog = false, notificationPrePrompt = true, deleteApiKeyConfirmation = false, accountDialog = false))
        assertTrue(settingsHasOpenDialog(apiKeyDialog = false, notificationPrePrompt = false, deleteApiKeyConfirmation = true, accountDialog = false))
        assertTrue(settingsHasOpenDialog(apiKeyDialog = false, notificationPrePrompt = false, deleteApiKeyConfirmation = false, accountDialog = true))
    }

    @Test
    fun `each account dialog blocks review`() {
        assertTrue(accountHasOpenDialog(deleteAccountDialog = true, reauthDialog = false, recoverDeviceDialog = false))
        assertTrue(accountHasOpenDialog(deleteAccountDialog = false, reauthDialog = true, recoverDeviceDialog = false))
        assertTrue(accountHasOpenDialog(deleteAccountDialog = false, reauthDialog = false, recoverDeviceDialog = true))
    }
}
