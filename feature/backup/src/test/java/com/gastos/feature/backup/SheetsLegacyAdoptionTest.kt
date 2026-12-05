package com.gastos.feature.backup

import com.google.api.services.sheets.v4.model.*
import org.junit.Assert.*
import org.junit.Test

/**
 * A v10 GENERIC workbook predates the fiscal columns. It must be adopted in place when the user
 * switches to ES + AUTONOMO: identity, recovery and appearance accept its old headers and the
 * workbook plan appends the new fiscal columns at the end.
 */
class SheetsLegacyAdoptionTest {
    private val locale = SheetsSchema.LocaleCode.ES

    private fun legacyBook(withRecord: Boolean): Spreadsheet {
        val generic = managedSheetDefinitions(locale, SheetsFiscalProfile.GENERIC)
        return Spreadsheet().setSpreadsheetId("v10-book").setSheets(generic.mapIndexed { id, definition ->
            val row = MutableList<Any>(definition.headers.size) { "" }
            row[definition.keyIndex] = when (definition.key) {
                SheetMetadata.EXPENSES, SheetMetadata.INCOMES -> "00000000-0000-4000-8000-00000000000$id"
                SheetMetadata.PRODUCTS -> "00000000-0000-4000-8000-00000000000$id:product:1"
                else -> "00000000-0000-4000-8000-00000000000$id:EXPENSE:DOCUMENT:tax:0"
            }
            val rows = listOf(definition.headers) + if (withRecord) listOf(row) else emptyList()
            Sheet().setProperties(SheetProperties().setSheetId(id).setTitle(definition.title)
                .setGridProperties(GridProperties().setRowCount(1000).setColumnCount(40)))
                .setData(listOf(GridData().setRowData(rows.map { values ->
                    RowData().setValues(values.map { value ->
                        CellData().setUserEnteredValue(ExtendedValue().setStringValue(value.toString()))
                    })
                })))
        })
    }

    @Test
    fun `v10 generic headers are accepted as legacy structure for the fiscal profile`() {
        val definition = managedSheetDefinitions(locale, SheetsFiscalProfile.ES_AUTONOMO).first()
        val legacy = SheetsSchema.recibidasHeaders(locale, SheetsFiscalProfile.GENERIC)
        assertTrue(SheetMetadata.matches(legacy, definition.headers, null, definition.legacyHeaderSets))
        assertFalse(SheetMetadata.matches(legacy, definition.headers, null))
        assertTrue(SheetMetadata.matches(definition.headers, definition.headers, null, definition.legacyHeaderSets))
    }

    @Test
    fun `title-only v10 sheet is tagged instead of duplicated`() {
        val definition = managedSheetDefinitions(locale, SheetsFiscalProfile.ES_AUTONOMO).first()
        val legacy = SheetsSchema.recibidasHeaders(locale, SheetsFiscalProfile.GENERIC)
        val old = Sheet().setProperties(SheetProperties().setSheetId(3).setTitle(definition.title)
            .setGridProperties(GridProperties().setRowCount(1000).setColumnCount(40)))
        val resolution = SheetIdentityPlan.resolve(
            Spreadsheet().setSheets(listOf(old)),
            listOf(SheetSlot(definition.key, definition.title, definition.headers,
                legacyHeaderSets = definition.legacyHeaderSets)),
            mapOf(3 to legacy)
        )
        assertEquals(3, resolution.sheets.getValue(definition.key).sheetId)
        assertTrue(resolution.requests.none { it.addSheet != null })
        assertEquals(definition.key, resolution.requests.single { it.createDeveloperMetadata != null }
            .createDeveloperMetadata.developerMetadata.metadataValue)
    }

    @Test
    fun `recovery adopts a v10 book and appends the fiscal columns`() {
        val saved = legacyBook(withRecord = true)
        val current = legacyBook(withRecord = true)
        val plan = SheetsRecoveryPlan.build(saved, current, locale, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals(4, plan.restoredRows)
        assertEquals(0, plan.removedRows)
        val headers = plan.requests.mapNotNull { it.updateCells }
            .filter { it.start.sheetId == 0 && it.start.rowIndex == 0 }
            .flatMap { it.rows.orEmpty() }
            .flatMap { it.getValues() }
            .mapNotNull { it.userEnteredValue?.stringValue }
        assertTrue(headers.contains("Retención IRPF (€)"))
        assertTrue(headers.contains("Actividad o personal"))
        assertTrue(headers.contains("IVA deducible (sí/no)"))
        assertTrue(headers.contains("Trimestre"))
    }

    @Test
    fun `appearance does not fail on missing fiscal columns`() {
        val requests = SheetsAppearancePlan.requests(legacyBook(withRecord = true), locale,
            force = true, profile = SheetsFiscalProfile.ES_AUTONOMO)
        assertTrue(requests.isNotEmpty())
        val legacySize = SheetsSchema.recibidasHeaders(locale, SheetsFiscalProfile.GENERIC).size
        assertTrue(requests.mapNotNull { it.repeatCell?.range }
            .filter { it.sheetId == 0 }
            .none { (it.startColumnIndex ?: 0) >= legacySize })
    }
}
