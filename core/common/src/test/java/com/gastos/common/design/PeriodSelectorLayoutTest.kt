package com.gastos.common.design

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PeriodSelectorLayoutTest {

    private val source = File("src/main/java/com/gastos/common/design/EssentialComponents.kt").readText()

    @Test
    fun `range picker uses short wrapping labels instead of the broken long headline`() {
        assertTrue(source.contains("\"Selecciona el periodo\""))
        assertTrue(source.contains("\"Fecha de inicio\""))
        assertTrue(source.contains("\"Fecha de fin\""))
        assertTrue(source.contains("title = {"))
        assertTrue(source.contains("headline = {"))
        assertFalse(source.contains("Fecha de finalización"))
    }
}
