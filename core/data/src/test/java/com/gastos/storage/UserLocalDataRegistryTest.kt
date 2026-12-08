package com.gastos.storage

import org.junit.Assert.assertEquals
import org.junit.Test

class UserLocalDataRegistryTest {

    @Test
    fun `registry covers every user shared preference`() {
        assertEquals(
            setOf(
                "finai_sheets_sync",
                "finai_drive_sync",
                "finai_cloud_backup",
                "finai_fiscal_manual_inputs",
                "finai_device_instance",
                "finai_wallet_capture",
                "finai_billing",
                "finai_billing_secure"
            ),
            UserLocalDataRegistry.sharedPreferencesNames.toSet()
        )
    }

    @Test
    fun `registry covers every user cache prefix`() {
        assertEquals(
            setOf("drive_images", "fiscal_exports", "cloud_restore_", "backup_restore_", "pdf_preview_"),
            UserLocalDataRegistry.cachePrefixes.toSet()
        )
    }
}
