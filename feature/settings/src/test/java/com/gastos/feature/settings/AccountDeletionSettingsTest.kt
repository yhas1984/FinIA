package com.gastos.feature.settings

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AccountDeletionSettingsTest {

    @Test
    fun `clearSensitiveUserData removes every local preference promised by the UI`() {
        val source = File("src/main/java/com/gastos/feature/settings/SettingsRepository.kt").readText()

        listOf(
            "DEFAULT_COUNTRY",
            "DEFAULT_CURRENCY",
            "DARK_MODE",
            "REMINDERS_ENABLED",
            "REMINDERS_PER_DAY",
            "ONBOARDING_SEEN",
            "FLOATING_BUTTON_POSITIONS"
        ).forEach { key ->
            assertTrue(
                "Falta borrar $key en clearSensitiveUserData",
                source.contains("preferences.remove(Keys.$key)")
            )
        }
    }
}
