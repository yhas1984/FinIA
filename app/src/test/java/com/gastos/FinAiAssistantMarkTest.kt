package com.gastos

import com.gastos.ui.theme.FinOnPrimaryContainerDark
import com.gastos.ui.theme.FinOnPrimaryContainerLight
import com.gastos.ui.theme.LegacyDarkColorScheme
import com.gastos.ui.theme.LegacyLightColorScheme
import com.gastos.ui.theme.ReformDarkColorScheme
import com.gastos.ui.theme.ReformLightColorScheme
import org.junit.Assert.assertEquals
import org.junit.Test

class FinAiAssistantMarkTest {

    @Test
    fun `reform light theme uses light ink and light green accent`() {
        val style = dashboardFabStyle(ReformLightColorScheme)
        val markColors = resolveFinAiAssistantMarkColors(
            containerColor = style.containerColor,
            contentColor = style.contentColor
        )

        assertEquals(FinOnPrimaryContainerLight, markColors.ink)
        assertEquals(FinAiAssistantAccentLight, markColors.accent)
    }

    @Test
    fun `reform dark theme uses dark ink and mint green accent`() {
        val style = dashboardFabStyle(ReformDarkColorScheme)
        val markColors = resolveFinAiAssistantMarkColors(
            containerColor = style.containerColor,
            contentColor = style.contentColor
        )

        assertEquals(FinOnPrimaryContainerDark, markColors.ink)
        assertEquals(FinAiAssistantAccentDark, markColors.accent)
    }

    @Test
    fun `legacy light theme uses legacy ink and light green accent`() {
        val style = dashboardFabStyle(LegacyLightColorScheme)
        val markColors = resolveFinAiAssistantMarkColors(
            containerColor = style.containerColor,
            contentColor = style.contentColor
        )

        assertEquals(LegacyLightColorScheme.onPrimaryContainer, markColors.ink)
        assertEquals(FinAiAssistantAccentLight, markColors.accent)
    }

    @Test
    fun `legacy dark theme uses legacy ink and mint green accent`() {
        val style = dashboardFabStyle(LegacyDarkColorScheme)
        val markColors = resolveFinAiAssistantMarkColors(
            containerColor = style.containerColor,
            contentColor = style.contentColor
        )

        assertEquals(LegacyDarkColorScheme.onPrimaryContainer, markColors.ink)
        assertEquals(FinAiAssistantAccentDark, markColors.accent)
    }
}
