package com.gastos.feature.backup

import com.gastos.domain.reform.ReformCountryState
import com.gastos.domain.reform.ReformGate
import org.junit.Assert.assertEquals
import org.junit.Test

class BackupReformGateTest {

    @Test
    fun `old backup with default Spain does not enable the reform in France`() {
        val oldDto = RestorableSettingsDto("", "EUR", "ES", "system")
        assertEquals(
            ReformCountryState.NO_ES,
            ReformGate.stateAfterRestore(
                oldDto.defaultCountry,
                oldDto.defaultCountryChosen,
                oldDto.reformCountryOverride,
                "FR"
            )
        )
    }

    @Test
    fun `backup made after choosing Spain keeps the reform enabled`() {
        val dto = RestorableSettingsDto(
            systemInstructions = "",
            defaultCurrency = "EUR",
            defaultCountry = "ES",
            darkMode = "system",
            defaultCountryChosen = true,
            reformCountryOverride = ReformGate.SPAIN
        )
        assertEquals(
            ReformCountryState.ES,
            ReformGate.stateAfterRestore(
                dto.defaultCountry,
                dto.defaultCountryChosen,
                dto.reformCountryOverride,
                "FR"
            )
        )
    }
}
