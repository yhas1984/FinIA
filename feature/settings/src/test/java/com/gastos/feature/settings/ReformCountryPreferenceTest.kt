package com.gastos.feature.settings

import android.content.Context
import com.gastos.domain.reform.ReformCountryState
import com.gastos.domain.reform.ReformGate
import com.gastos.repository.RestorableSettings
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ReformCountryPreferenceTest {

    @Test
    fun `other country uses the gate preference without touching the fiscal country`() = runBlocking {
        val tempDir = Files.createTempDirectory("finai-reform-gate-test").toFile()
        try {
            val context = mockk<Context>(relaxed = true)
            every { context.applicationContext } returns context
            every { context.filesDir } returns tempDir
            val secureStorage = mockk<SecureStorage>(relaxed = true)
            every { secureStorage.observeString(any()) } returns MutableStateFlow("")

            val repo = SettingsRepository(context, secureStorage)
            val initial = repo.settings.first()
            assertEquals("ES", initial.defaultCountry)
            assertFalse(initial.defaultCountryChosen)

            repo.updateReformCountryOverride(ReformGate.OTHER)
            val other = repo.settings.first()
            assertEquals("ES", other.defaultCountry)
            assertFalse(other.defaultCountryChosen)
            assertEquals(ReformGate.OTHER, other.reformCountryOverride)
            assertEquals(
                ReformCountryState.NO_ES,
                ReformGate.stateFor(other.reformCountryOverride, other.defaultCountry, other.defaultCountryChosen, "ES")
            )

            repo.updateReformCountryOverride(ReformGate.SPAIN)
            repo.updateDefaultCountry("ES")
            val spain = repo.settings.first()
            assertTrue(spain.defaultCountryChosen)
            assertEquals(
                ReformCountryState.ES,
                ReformGate.stateFor(spain.reformCountryOverride, spain.defaultCountry, spain.defaultCountryChosen, "FR")
            )

            // Ida y vuelta Other -> España: cambiar el país fiscal limpia el override.
            repo.updateReformCountryOverride(ReformGate.OTHER)
            repo.updateDefaultCountry("ES")
            val backToSpain = repo.settings.first()
            assertEquals(null, backToSpain.reformCountryOverride)
            assertEquals(
                ReformCountryState.ES,
                ReformGate.stateFor(backToSpain.reformCountryOverride, backToSpain.defaultCountry, backToSpain.defaultCountryChosen, "FR")
            )

            // ES -> FR: la reforma se apaga y el país fiscal queda como FR.
            repo.updateDefaultCountry("FR")
            val france = repo.settings.first()
            assertEquals("FR", france.defaultCountry)
            assertEquals(null, france.reformCountryOverride)
            assertEquals(
                ReformCountryState.NO_ES,
                ReformGate.stateFor(france.reformCountryOverride, france.defaultCountry, france.defaultCountryChosen, "ES")
            )

            // Restauración real desde DataStore: se respeta el override guardado.
            repo.restoreSettings(
                RestorableSettings(
                    defaultCountry = "ES",
                    defaultCountryChosen = true,
                    reformCountryOverride = ReformGate.OTHER,
                    darkMode = "system"
                )
            )
            val restored = repo.settings.first()
            assertEquals("ES", restored.defaultCountry)
            assertEquals(ReformGate.OTHER, restored.reformCountryOverride)
            assertEquals(
                ReformCountryState.NO_ES,
                ReformGate.stateFor(restored.reformCountryOverride, restored.defaultCountry, restored.defaultCountryChosen, "ES")
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
