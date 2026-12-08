package com.gastos.feature.dashboard

import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardFabClearanceTest {

    @Test
    fun `normal font keeps the original home layout without extra bottom band`() {
        assertEquals(0f, fabClearanceDp(1.0f), 0.001f)
        assertEquals(0f, fabClearanceDp(1.3f), 0.001f)
        assertEquals(0f, fabClearanceDp(1.5f), 0.001f)
    }

    @Test
    fun `large font reserves a bottom band so the assistant FAB never covers text`() {
        assertEquals(96f, fabClearanceDp(1.51f), 0.001f)
        assertEquals(96f, fabClearanceDp(2.0f), 0.001f)
    }
}
