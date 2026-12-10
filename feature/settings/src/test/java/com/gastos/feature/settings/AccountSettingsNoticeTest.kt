package com.gastos.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class AccountSettingsNoticeTest {

    @Test
    fun `the long Play verification warning is shortened in the top notice`() {
        val long = "No se pudo verificar tu suscripción de IA con Google Play. " +
            "Vuelve a vincularla o sigue en modo manual."

        assertEquals(
            "No pudimos verificar tu suscripción con Google Play.",
            noticeSummary(long)
        )
    }

    @Test
    fun `other errors keep their original text`() {
        assertEquals("Sin conexión", noticeSummary("Sin conexión"))
    }
}
