package com.gastos.feature.dashboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DashboardCopyTest {
    @Test
    fun `empty home does not claim everything stays local when AI sends content`() {
        val source = File("src/main/java/com/gastos/feature/dashboard/DashboardScreen.kt").readText()
        assertFalse(source.contains("Todo se queda en este móvil"))
        assertTrue(source.contains("Tus movimientos se quedan en el móvil; la IA solo envía lo que elijas"))
    }
}
