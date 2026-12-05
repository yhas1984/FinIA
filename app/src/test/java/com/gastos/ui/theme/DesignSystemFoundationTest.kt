package com.gastos.ui.theme

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DesignSystemFoundationTest {

    private val root = File("src/main/java/com/gastos/ui/theme")

    @Test
    fun `real OFL fonts replace the default aliases`() {
        val type = File(root, "Type.kt").readText()
        assertFalse(type.contains("FontFamily.Default"))
        assertTrue(type.contains("R.font.space_grotesk_semibold"))
        assertTrue(type.contains("R.font.manrope_regular"))
        assertTrue(type.contains("R.font.manrope_bold"))
        assertTrue(type.contains("fontFeatureSettings = TNUM"))
    }

    @Test
    fun `color tokens match the approved palette`() {
        val colors = File(root, "Color.kt").readText()
        listOf(
            "0xFF6750A4", // primary
            "0xFFF0EAF9", // primaryContainer
            "0xFF247154", // ingresos
            "0xFFB3261E", // gastos
            "0xFFFCFAFF", // background claro
            "0xFF10131A", // background oscuro
            "0xFF1D2026"  // surface oscuro
        ).forEach { hex ->
            assertTrue("Falta el token $hex", colors.contains(hex))
        }
    }

    @Test
    fun `theme exposes system light and dark modes`() {
        val theme = File(root, "Theme.kt").readText()
        assertTrue(theme.contains("\"light\" -> false"))
        assertTrue(theme.contains("\"dark\" -> true"))
        assertTrue(theme.contains("else -> isSystemInDarkTheme()"))
        assertTrue(theme.contains("FinBackgroundDark"))
        assertTrue(theme.contains("FinBackgroundLight"))
    }

    @Test
    fun `income and warning tokens are wired in both themes`() {
        val theme = File(root, "Theme.kt").readText()
        assertTrue(theme.contains("secondaryContainer = FinIncomeContainerLight"))
        assertTrue(theme.contains("secondaryContainer = FinIncomeContainerDark"))
        assertTrue(theme.contains("FinWarningContainerLight, FinOnWarningContainerLight"))
        assertTrue(theme.contains("FinWarningContainerDark, FinOnWarningContainerDark"))
        assertTrue(theme.contains("LocalExtendedColors provides extended"))
    }

    @Test
    fun `brand chip and segmented helpers use primary container`() {
        val essential = File("../core/common/src/main/java/com/gastos/common/design/EssentialComponents.kt").readText()
        assertTrue(essential.contains("selectedContainerColor = MaterialTheme.colorScheme.primaryContainer"))
        assertTrue(essential.contains("activeContainerColor = MaterialTheme.colorScheme.primaryContainer"))
        assertTrue(essential.contains("activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer"))
        val legacy = File(root, "LegacyTheme.kt").readText()
        assertTrue(legacy.contains("primaryContainer = Color(0xFFF0EAF9)"))
        assertTrue(legacy.contains("secondaryContainer = Color(0xFFF0EAF9)"))
    }

    @Test
    fun `there is no country question or rescue row`() {
        assertFalse(File("src/main/java/com/gastos/ui/gate/CountryGateScreen.kt").exists())
        val main = File("src/main/java/com/gastos/MainActivity.kt").readText()
        assertFalse(main.contains("NeedsGate"))
        assertFalse(main.contains("CountryGateScreen"))
        val settings = File("../feature/settings/src/main/java/com/gastos/feature/settings/SettingsScreen.kt").readText()
        assertFalse(settings.contains("Usar FinAI 2.0 en España"))
        assertFalse(settings.contains("¿Dónde resides fiscalmente?"))
    }

    @Test
    fun `reform gate keeps the current theme outside spain`() {
        val theme = File(root, "Theme.kt").readText()
        assertTrue(theme.contains("reformEnabled && useDark -> ReformDarkColorScheme"))
        assertTrue(theme.contains("else -> LegacyLightColorScheme"))
        assertTrue(theme.contains("if (reformEnabled) Typography else LegacyTypography"))
        val legacy = File(root, "LegacyTheme.kt").readText()
        assertTrue(legacy.contains("FontFamily.Default"))
        assertTrue(legacy.contains("LegacyLightColorScheme"))
    }
}
