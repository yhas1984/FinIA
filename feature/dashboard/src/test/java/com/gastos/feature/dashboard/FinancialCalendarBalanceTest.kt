package com.gastos.feature.dashboard

import com.gastos.domain.model.formatMoney
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F1 de la auditoría UX: el calendario mostraba `-1` para un balance de
 * `-1,23 €` porque redondeaba a euros. Un dato financiero redondeado no es
 * una abreviación: es un importe incorrecto.
 */
class FinancialCalendarBalanceTest {

    private val locale = Locale.forLanguageTag("es-ES")
    private val format: (Double) -> String = { formatMoney(it, "EUR", locale) }

    @Test
    fun `cell keeps cents and currency symbol instead of rounding to euros`() {
        val cell = calendarCellBalance(-1.23, format)

        assertEquals(format(-1.23), cell)
        assertTrue(cell.contains("1,23"))
        assertTrue(cell.contains("€"))
        assertFalse(cell == "-1")
    }

    @Test
    fun `cell keeps exact amount for large balances`() {
        val cell = calendarCellBalance(-1234.56, format)

        assertEquals(format(-1234.56), cell)
        assertTrue(cell.contains("234,56"))
        assertFalse(cell.contains("k"))
    }

    @Test
    fun `cell keeps sign for income and zero`() {
        assertEquals(format(20.81), calendarCellBalance(20.81, format))
        assertEquals(format(0.0), calendarCellBalance(0.0, format))
    }
}
