package com.gastos

import org.junit.Assert.assertEquals
import org.junit.Test

class WorkspaceCardsTest {
    @Test fun legacyPreferencesRetainOrderAndCannotExposeUnrelatedCards() {
        val saved = listOf("conversion", "monthly_limits", "balance", "balance", "unknown")
        assertEquals(listOf("monthly_limits", "balance", "recent", "recurring"), workspaceCards(saved, false))
        assertEquals(listOf("monthly_limits", "balance", "recent"), workspaceCards(saved, true))
    }

    @Test fun configuredOrderIsStableWhenReopeningTheSameWorkspace() {
        val saved = listOf("recurring", "recent", "balance", "monthly_limits")
        assertEquals(saved, workspaceCards(saved, false))
        assertEquals(saved.drop(1), workspaceCards(saved, true))
    }
}
