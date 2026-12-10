package com.gastos.feature.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountDeletionMessageTest {

    @Test
    fun `partial local cleanup never claims all local data was deleted`() {
        val message = deletionSuccessMessage(
            localCleanupFailed = true,
            deletedLocalData = true
        )

        assertTrue(message.contains("no se pudieron borrar todos los datos locales"))
        assertFalse(message.contains("datos de este móvil borrados"))
    }

    @Test
    fun `full local cleanup confirms the device data was deleted`() {
        val message = deletionSuccessMessage(
            localCleanupFailed = false,
            deletedLocalData = true
        )

        assertTrue(message.contains("datos de este móvil borrados"))
    }
}
