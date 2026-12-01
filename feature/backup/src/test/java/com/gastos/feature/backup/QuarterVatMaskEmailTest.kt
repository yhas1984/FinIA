package com.gastos.feature.backup

import org.junit.Assert.assertEquals
import org.junit.Test

class QuarterVatMaskEmailTest {

    @Test
    fun `maskEmail hides local part leaving first two characters`() {
        assertEquals("te***@gmail.com", maskEmail("testuser@gmail.com"))
        assertEquals("ab***@finai.es", maskEmail("ab@finai.es"))
        assertEquals("invalid", maskEmail("invalid"))
    }
}
