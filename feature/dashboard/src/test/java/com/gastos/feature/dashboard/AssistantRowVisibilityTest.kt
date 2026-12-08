package com.gastos.feature.dashboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantRowVisibilityTest {

    @Test
    fun `reform home hides the assistant row at 100 percent`() {
        assertFalse(shouldShowAssistantRow(reformEnabled = true, fontScale = 1f))
    }

    @Test
    fun `reform home shows the assistant row from 1_3x and at 200 percent`() {
        assertTrue(shouldShowAssistantRow(reformEnabled = true, fontScale = 1.3f))
        assertTrue(shouldShowAssistantRow(reformEnabled = true, fontScale = 2f))
    }

    @Test
    fun `legacy home keeps the assistant row at any scale`() {
        assertTrue(shouldShowAssistantRow(reformEnabled = false, fontScale = 1f))
        assertTrue(shouldShowAssistantRow(reformEnabled = false, fontScale = 2f))
    }
}
