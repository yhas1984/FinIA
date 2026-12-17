package com.gastos

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MainActivityInsetsTest {

    @Test
    fun `bottom bar already consumes the navigation inset and a floating button adds 80 dp`() {
        assertFalse(snackbarUsesNavigationInset(showBottomBar = true))
        assertTrue(snackbarUsesNavigationInset(showBottomBar = false))
        assertEquals(80.dp, snackbarBottomPadding(hasFloatingButton = true))
        assertEquals(16.dp, snackbarBottomPadding(hasFloatingButton = false))
    }

    @Test
    fun `bottom bar hides labels above 150 percent so Ajustes does not clip`() {
        assertTrue(bottomBarLabelsVisible(1.0f))
        assertTrue(bottomBarLabelsVisible(1.3f))
        assertTrue(bottomBarLabelsVisible(1.5f))
        assertFalse(bottomBarLabelsVisible(1.6f))
        assertFalse(bottomBarLabelsVisible(2.0f))
    }

    @Test
    fun `main snackbar applies the inset only when there is no bottom bar`() {
        val source = File("src/main/java/com/gastos/MainActivity.kt").readText()
        assertTrue(source.contains("snackbarUsesNavigationInset(showBottomBar)"))
        assertTrue(source.contains("snackbarBottomPadding(visibleFloatingButton != null)"))
        assertFalse(source.contains("navigationBarsPadding().padding(bottom = 80.dp)"))
    }

    @Test
    fun `dashboard and automation snackbars also respect navigation insets`() {
        val dashboard = File("../feature/dashboard/src/main/java/com/gastos/feature/dashboard/DashboardScreen.kt").readText()
        val automation = File("src/main/java/com/gastos/automation/AutomationScreen.kt").readText()
        assertTrue(dashboard.contains("SnackbarHost(snackbarHostState, modifier = Modifier.navigationBarsPadding())"))
        assertTrue(automation.contains("SnackbarHost(snackbar, modifier = Modifier.navigationBarsPadding())"))
    }
}
