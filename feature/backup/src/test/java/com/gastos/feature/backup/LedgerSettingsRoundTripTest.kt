package com.gastos.feature.backup

import com.gastos.repository.BackupDataset
import com.gastos.repository.RestorableSettings
import io.mockk.mockk
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class LedgerSettingsRoundTripTest {
    private val data = BackupDataset(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
    private val settings = RestorableSettings(defaultCurrency = "MXN", monthlyBudget = 500.0,
        ledgerRole = "PARTICULAR", budgetsByCurrency = mapOf("MXN" to 500.0, "USD" to 100.0))

    @Test fun budgetsAndRoleSurviveTheArchiveAndTheRestoreJournal() {
        val payload = data.toDto(10L, settings, mockk(), BackupMode.DATA_ONLY)
        val decoded = Json.decodeFromString<BackupPayloadDto>(Json.encodeToString(payload))
        assertEquals(settings, decoded.settings.toDomain())
        val journal = Json.encodeToString(RestoreJournalSettings.from(settings))
        assertEquals(settings, Json.decodeFromString<RestoreJournalSettings>(journal).toDomain())
    }

    @Test fun customBusinessNameSurvivesArchiveAndInterruptedRestore() {
        val business = settings.copy(ledgerRole = "NEGOCIO", defaultCountry = "VE", businessName = "Café Caracas")
        val payload = data.toDto(30L, business, mockk(), BackupMode.DATA_ONLY)
        val decoded = Json.decodeFromString<BackupPayloadDto>(Json.encodeToString(payload))
        assertEquals(business, decoded.settings.toDomain())
        val journal = Json.encodeToString(RestoreJournalSettings.from(business))
        assertEquals(business, Json.decodeFromString<RestoreJournalSettings>(journal).toDomain())
    }

    @Test fun legacyAndExplicitlyEmptyBudgetsRemainDistinct() {
        val previous = settings.copy(budgetsByCurrency = null)
        val archive = data.toDto(20L, previous, mockk(), BackupMode.COMPLETE)
        val encoded = Json.encodeToString(archive)
        assertFalse(encoded.contains("budgetsByCurrency"))
        assertEquals(previous, Json.decodeFromString<BackupPayloadDto>(encoded).settings.toDomain())
        val cleared = previous.copy(budgetsByCurrency = emptyMap(), monthlyBudget = null)
        assertEquals(cleared, RestoreJournalSettings.from(cleared).toDomain())
    }
}
