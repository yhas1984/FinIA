package com.gastos

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAiAccessTest {

    @Test
    fun `personal gemini key opens the chat and scanner`() {
        assertTrue(HomeAiAccess.shouldOpenChat(byokKey = "AIza-key", hasManagedSubscription = false))
    }

    @Test
    fun `managed subscription opens the chat and scanner without a key`() {
        assertTrue(HomeAiAccess.shouldOpenChat(byokKey = "", hasManagedSubscription = true))
    }

    @Test
    fun `without key and without subscription the JIT sheet is shown`() {
        assertFalse(HomeAiAccess.shouldOpenChat(byokKey = null, hasManagedSubscription = false))
        assertFalse(HomeAiAccess.shouldOpenChat(byokKey = "  ", hasManagedSubscription = false))
    }
}
