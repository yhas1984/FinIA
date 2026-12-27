package com.gastos

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAiAccessTest {

    @Test
    fun `personal gemini key enables scanning`() {
        assertTrue(HomeAiAccess.canScan(byokKey = "AIza-key", hasManagedSubscription = false))
    }

    @Test
    fun `managed subscription enables scanning without a key`() {
        assertTrue(HomeAiAccess.canScan(byokKey = "", hasManagedSubscription = true))
    }

    @Test
    fun `without key and without subscription scanning needs activation`() {
        assertFalse(HomeAiAccess.canScan(byokKey = null, hasManagedSubscription = false))
        assertFalse(HomeAiAccess.canScan(byokKey = "  ", hasManagedSubscription = false))
    }
}
