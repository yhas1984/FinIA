package com.gastos.feature.backup

import android.content.Context
import com.gastos.repository.RestorableSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

internal enum class RestoreJournalPhase {
    STAGED,
    IMAGES_SWAPPED,
    SETTINGS_RESTORED,
    DB_RESTORED
}

@Serializable
internal data class RestoreJournalRemoteFile(
    val recordId: Long,
    val remoteFileId: String
)

@Serializable
internal data class RestoreJournalSheetRow(
    val target: String,
    val recordId: Long,
    val documentUuid: String = "",
    val accountId: String? = null,
    val spreadsheetId: String? = null
)

@Serializable
internal data class RestoreJournalEntry(
    val phase: String,
    val previousSettings: RestoreJournalSettings,
    val restoreId: String = "",
    val sheetRowsToDelete: List<RestoreJournalSheetRow> = emptyList(),
    val remoteFilesToDelete: List<RestoreJournalRemoteFile> = emptyList(),
    val imagesChanged: Boolean = true,
    val updatedAt: Long = System.currentTimeMillis()
)

@Serializable
internal data class RestoreJournalSettings(
    val systemInstructions: String,
    val defaultCurrency: String,
    val defaultCountry: String,
    val darkMode: String,
    val dashboardWidgetOrder: List<String> = emptyList(),
    val dashboardHiddenWidgets: List<String> = emptyList(),
    val floatingButtonPositions: Map<String, FloatingButtonPositionDto> = emptyMap(),
    val defaultCountryChosen: Boolean? = false,
    val fiscalSetup: com.gastos.domain.model.SpanishFiscalSetup = com.gastos.domain.model.SpanishFiscalSetup(),
    val ledgerRole: String? = null,
    val businessName: String? = null,
    val monthlyBudget: Double? = null,
    /** Null denotes legacy archives. An empty map deliberately clears this ledger's limits. */
    val budgetsByCurrency: Map<String, Double>? = null
) {
    fun toDomain(): RestorableSettings = RestorableSettings(
        systemInstructions = systemInstructions,
        defaultCurrency = defaultCurrency,
        defaultCountry = defaultCountry,
        defaultCountryChosen = defaultCountryChosen,
        darkMode = darkMode,
        dashboardWidgetOrder = dashboardWidgetOrder,
        dashboardHiddenWidgets = dashboardHiddenWidgets,
        floatingButtonPositions = floatingButtonPositions.mapNotNull { (id, position) ->
            position.toDomain()?.let { id to it }
        }.toMap(),
        fiscalSetup = fiscalSetup, ledgerRole = ledgerRole, businessName = businessName,
        monthlyBudget = monthlyBudget, budgetsByCurrency = budgetsByCurrency
    )

    companion object {
        fun from(settings: RestorableSettings): RestoreJournalSettings = RestoreJournalSettings(
            systemInstructions = settings.systemInstructions,
            defaultCurrency = settings.defaultCurrency,
            defaultCountry = settings.defaultCountry,
            defaultCountryChosen = settings.defaultCountryChosen,
            darkMode = settings.darkMode,
            dashboardWidgetOrder = settings.dashboardWidgetOrder,
            dashboardHiddenWidgets = settings.dashboardHiddenWidgets,
            floatingButtonPositions = settings.floatingButtonPositions.mapValues { (_, position) ->
                FloatingButtonPositionDto.from(position)
            },
            fiscalSetup = settings.fiscalSetup, ledgerRole = settings.ledgerRole, businessName = settings.businessName,
            monthlyBudget = settings.monthlyBudget, budgetsByCurrency = settings.budgetsByCurrency
        )
    }
}

@Singleton
class BackupRestoreJournal @Inject constructor(
    @ApplicationContext context: Context
) {
    private val file: File = File(context.filesDir, com.gastos.storage.LedgerSlot.file(FILE_NAME))
    private val json: Json = Json { ignoreUnknownKeys = true }

    internal fun read(): RestoreJournalEntry? {
        if (!file.exists()) return null
        return runCatching { json.decodeFromString<RestoreJournalEntry>(file.readText()) }.getOrNull()
    }

    internal fun write(
        phase: RestoreJournalPhase,
        previousSettings: RestorableSettings,
        restoreId: String = "",
        sheetRowsToDelete: List<RestoreJournalSheetRow> = emptyList(),
        remoteFilesToDelete: List<RestoreJournalRemoteFile> = emptyList(),
        imagesChanged: Boolean = true
    ) {
        val entry = RestoreJournalEntry(
            phase = phase.name,
            previousSettings = RestoreJournalSettings.from(previousSettings),
            restoreId = restoreId,
            sheetRowsToDelete = sheetRowsToDelete,
            remoteFilesToDelete = emptyList(),
            imagesChanged = imagesChanged
        )
        val temporary = File(file.parentFile, "${file.name}.tmp")
        temporary.delete()
        temporary.writeText(json.encodeToString(entry))
        check(temporary.renameTo(file)) { "No se pudo guardar el journal de restauración." }
    }

    internal fun clear() {
        if (file.exists()) file.delete()
    }

    private companion object {
        const val FILE_NAME = "backup_restore_journal.json"
    }
}
