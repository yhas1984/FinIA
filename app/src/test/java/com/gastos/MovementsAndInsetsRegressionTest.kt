package com.gastos

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MovementsAndInsetsRegressionTest {

    @Test
    fun `2_0 movements keeps search and export actions in both tabs`() {
        val movements = File("src/main/java/com/gastos/MovementsScreen.kt").readText()
        val invoices = File("../feature/invoices/src/main/java/com/gastos/feature/invoices/InvoicesScreen.kt").readText()
        val incomes = File("../feature/incomes/src/main/java/com/gastos/feature/incomes/IncomesScreen.kt").readText()

        assertTrue(movements.contains("showHeader = false"))
        listOf(invoices, incomes).forEach { screen ->
            assertTrue(screen.contains("if (!showHeader)"))
            assertTrue(screen.contains("onExportForAdvisor(uiState.periodStart)"))
            assertTrue(screen.contains("val open = !showSearch"))
            assertTrue(screen.contains("requestSearchFocus = open"))
        }
    }

    @Test
    fun `screens hosted under the 2_0 bottom bar do not add the nav inset twice`() {
        val settings = File("../feature/settings/src/main/java/com/gastos/feature/settings/SettingsScreen.kt").readText()
        val statistics = File("../feature/dashboard/src/main/java/com/gastos/feature/dashboard/StatisticsScreen.kt").readText()
        val quarter = File("../feature/backup/src/main/java/com/gastos/feature/backup/QuarterVatDetailScreen.kt").readText()

        assertTrue(settings.contains("embeddedInShell"))
        assertTrue(settings.contains("WindowInsets(0, 0, 0, 0)"))
        assertTrue(statistics.contains("contentWindowInsets = WindowInsets(0, 0, 0, 0)"))
        assertTrue(quarter.contains("contentWindowInsets = contentWindowInsets"))
    }
}
