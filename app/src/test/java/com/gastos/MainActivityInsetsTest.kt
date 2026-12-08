package com.gastos

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MainActivityInsetsTest {

    @Test
    fun `main snackbar clears the system navigation bar and both floating buttons`() {
        val source = File("src/main/java/com/gastos/MainActivity.kt").readText()
        assertTrue(source.contains("SnackbarHost("))
        assertTrue(source.contains("navigationBarsPadding().padding(bottom = 80.dp)"))
    }

    @Test
    fun `dashboard and automation snackbars also respect navigation insets`() {
        val dashboard = File("../feature/dashboard/src/main/java/com/gastos/feature/dashboard/DashboardScreen.kt").readText()
        val automation = File("src/main/java/com/gastos/automation/AutomationScreen.kt").readText()
        assertTrue(dashboard.contains("SnackbarHost(snackbarHostState, modifier = Modifier.navigationBarsPadding())"))
        assertTrue(automation.contains("SnackbarHost(snackbar, modifier = Modifier.navigationBarsPadding())"))
    }
}
