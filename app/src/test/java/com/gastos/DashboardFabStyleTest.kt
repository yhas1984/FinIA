package com.gastos

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardFabStyleTest {

    @Test
    fun `dashboard fab uses tonal container and primary border`() {
        val colors = lightColorScheme()
        val style = dashboardFabStyle(colors)

        assertEquals(colors.primaryContainer, style.containerColor)
        assertEquals(colors.onPrimaryContainer, style.contentColor)
        assertEquals(colors.primary, style.borderColor)
        assertEquals(2.dp, style.borderWidth)
        assertEquals(4.dp, style.elevation)
    }

    @Test
    fun `dashboard fab resolves dark theme colors from the same tokens`() {
        val colors = darkColorScheme()
        val style = dashboardFabStyle(colors)

        assertEquals(colors.primaryContainer, style.containerColor)
        assertEquals(colors.onPrimaryContainer, style.contentColor)
        assertEquals(colors.primary, style.borderColor)
    }
}
