package com.gastos.feature.settings

import android.content.Context
import com.gastos.domain.model.ProfileMode
import com.gastos.domain.model.UserProfileMode
import com.gastos.domain.reform.ReformCountryState
import com.gastos.domain.reform.ReformGate
import org.junit.Assert.assertTrue
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.file.Files

class UserProfileModeTest {

    @Test
    fun `UserProfileMode fromStored maps null, legacy PERSONAL, PARTICULAR and AUTONOMO`() {
        assertNull(UserProfileMode.fromStored(null))
        assertNull(UserProfileMode.fromStored("UNKNOWN"))
        assertEquals(UserProfileMode.PARTICULAR, UserProfileMode.fromStored("PARTICULAR"))
        assertEquals(UserProfileMode.PARTICULAR, UserProfileMode.fromStored("PERSONAL"))
        assertEquals(UserProfileMode.AUTONOMO, UserProfileMode.fromStored("AUTONOMO"))
    }

    @Test
    fun `SettingsRepository persists null on fresh install and updates live between PARTICULAR and AUTONOMO`() = runBlocking {
        val tempDir = Files.createTempDirectory("finai-profile-mode-test").toFile()
        try {
            val context = mockk<Context>(relaxed = true)
            every { context.applicationContext } returns context
            every { context.filesDir } returns tempDir

            val secureStorage = mockk<SecureStorage>(relaxed = true)
            every { secureStorage.observeString(any()) } returns MutableStateFlow("")

            val repo = SettingsRepository(context, secureStorage)

            // Fresh install: no selection yet
            assertNull(repo.settings.first().userProfileMode)

            // Select PARTICULAR
            repo.updateUserProfileMode(UserProfileMode.PARTICULAR)
            val afterParticular = repo.settings.first()
            assertEquals(UserProfileMode.PARTICULAR, afterParticular.userProfileMode)
            assertEquals(ProfileMode.PERSONAL, afterParticular.profileMode)
            assertEquals(ProfileMode.PERSONAL, repo.manualEntryDefaults().profileMode)

            // Switch to AUTONOMO from Preferences
            repo.updateUserProfileMode(UserProfileMode.AUTONOMO)
            val afterAutonomo = repo.settings.first()
            assertEquals(UserProfileMode.AUTONOMO, afterAutonomo.userProfileMode)
            assertEquals(ProfileMode.AUTONOMO, afterAutonomo.profileMode)
            assertEquals(ProfileMode.AUTONOMO, repo.manualEntryDefaults().profileMode)

            // Live switch back to PARTICULAR
            repo.updateUserProfileMode(UserProfileMode.PARTICULAR)
            assertEquals(UserProfileMode.PARTICULAR, repo.settings.first().userProfileMode)

            // Migración silenciosa: sin país ni Play, el perfil decide.
            assertEquals(
                ReformCountryState.NO_ES,
                ReformGate.stateFor(null, false, null, repo.settings.first().userProfileMode)
            )
            repo.updateUserProfileMode(UserProfileMode.AUTONOMO)
            assertEquals(
                ReformCountryState.ES,
                ReformGate.stateFor(null, false, null, repo.settings.first().userProfileMode)
            )

            // Sin situación fiscal confirmada, la app y el libro quedan en genérico aunque
            // Play sea España y el perfil sea Autónomo: Play no confirma el territorio.
            repo.updatePlayCountry("ES")
            kotlinx.coroutines.withTimeout(5_000) {
                assertEquals("GENERIC", repo.fiscalProfile.first { it == "GENERIC" })
            }
            assertEquals(
                com.gastos.domain.model.SpanishFiscalSetup(),
                repo.fiscalSetup.first()
            )

            // Un setup común + ED + IVA general activa el bloque; Play deja de importar.
            val setup = com.gastos.domain.model.SpanishFiscalSetup(
                country = "ES",
                territory = com.gastos.domain.model.FiscalTerritory.COMUN,
                indirectTerritory = com.gastos.domain.model.FiscalTerritory.COMUN,
                contributorType = com.gastos.domain.model.FiscalContributorType.AUTONOMO_PF,
                activity = com.gastos.domain.model.FiscalActivityType.PROFESIONAL,
                irpfRegime = com.gastos.domain.model.IrpfRegime.ED_SIMPLIFICADA,
                vatRegime = com.gastos.domain.model.VatRegime.GENERAL,
                exempt130By70 = false,
                confirmedAt = 1L
            )
            repo.saveFiscalSetup(setup)
            kotlinx.coroutines.withTimeout(5_000) {
                assertEquals("ES_AUTONOMO", repo.fiscalProfile.first { it == "ES_AUTONOMO" })
            }
            repo.updatePlayCountry("FR")
            kotlinx.coroutines.withTimeout(5_000) {
                assertEquals("ES_AUTONOMO", repo.fiscalProfile.first { it == "ES_AUTONOMO" })
            }
            assertEquals(setup, repo.fiscalSetup.first())
            repo.updatePlayCountry(null)

            repo.updateDefaultCountry("FR")
            val france = repo.settings.first()
            assertEquals("FR", france.defaultCountry)
            assertTrue(france.defaultCountryChosen)

            // snapshotSettings / restoreSettings round-trips fiscalSetup including previousYearNetIncome.
            val setupWithBox13 = setup.copy(previousYearNetIncome = 8_500.0)
            repo.saveFiscalSetup(setupWithBox13)
            kotlinx.coroutines.withTimeout(5_000) {
                repo.fiscalSetup.first { it == setupWithBox13 }
            }
            val snap = repo.snapshotSettings()
            assertEquals(setupWithBox13, snap.fiscalSetup)
            repo.saveFiscalSetup(com.gastos.domain.model.SpanishFiscalSetup())
            kotlinx.coroutines.withTimeout(5_000) {
                repo.fiscalSetup.first { it == com.gastos.domain.model.SpanishFiscalSetup() }
            }
            repo.restoreSettings(snap)
            kotlinx.coroutines.withTimeout(5_000) {
                assertEquals(setupWithBox13, repo.fiscalSetup.first { it == setupWithBox13 })
            }
            val nextYear = setupWithBox13.draftForYear(2027).copy(confirmedAt = 2L,
                exempt130By70 = false, turnover2025 = com.gastos.domain.model.ReferenceTurnover.NO_ACTIVITY)
            repo.saveFiscalSetup(nextYear)
            val annual = kotlinx.coroutines.withTimeout(5_000) { repo.fiscalSetup.first { it.year == 2027 } }
            assertEquals(setupWithBox13, annual.forYear(2026))
            assertNull(annual.previousYearNetIncome)
            val both = repo.snapshotSettings()
            repo.restoreSettings(snap)
            repo.restoreSettings(both)
            assertEquals(annual, repo.snapshotSettings().fiscalSetup)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
