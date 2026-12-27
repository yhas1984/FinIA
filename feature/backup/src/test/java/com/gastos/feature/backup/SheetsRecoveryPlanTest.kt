package com.gastos.feature.backup

import com.google.api.services.sheets.v4.model.*
import org.junit.Assert.*
import org.junit.Test

class SheetsRecoveryPlanTest {
    private val uuid = "00000000-0000-4000-8000-000000000001"
    private fun book(personal: Boolean, withRecord: Boolean): Spreadsheet = Spreadsheet().setSpreadsheetId("same").setSheets(
        managedSheetDefinitions(SheetsSchema.LocaleCode.ES).mapIndexed { id, definition ->
            val headers = definition.headers.toMutableList()
            val row = MutableList<Any>(headers.size) { "" }
            row[definition.keyIndex] = if(id < 2) uuid else "$uuid:product:1"
            if(personal) { headers.add(1,"Personal"); row.add(1,SheetFormula("=2+2")) }
            val rows = listOf(headers) + if(withRecord) listOf(row) else emptyList()
            Sheet().setProperties(SheetProperties().setSheetId(id).setTitle(definition.title)
                .setGridProperties(GridProperties().setColumnCount(50).setRowCount(1000)))
                .setDeveloperMetadata(listOf(DeveloperMetadata().setMetadataKey(SheetMetadata.KEY)
                    .setMetadataValue(definition.key).setVisibility("DOCUMENT")))
                .setData(listOf(GridData().setRowData(rows.map { values -> RowData().setValues(values.map { value ->
                    CellData().setNote(if(value is SheetFormula) "private" else null).setUserEnteredValue(
                        if(value is SheetFormula) ExtendedValue().setFormulaValue(value.value) else ExtendedValue().setStringValue(value.toString()))
                }) })))
        })

    @Test fun `recovery maps managed headers while keeping interleaved personal formulas and notes untouched`() {
        val current = book(personal=true,withRecord=true)
        val signature = SheetsRecoveryPlan.signature(current)
        val plan = SheetsRecoveryPlan.build(book(false,true),current,SheetsSchema.LocaleCode.ES)
        assertEquals(4,plan.restoredRows)
        assertEquals(0,plan.removedRows)
        assertEquals(signature,SheetsRecoveryPlan.signature(current))
        assertTrue(plan.requests.none { it.deleteSheet != null || it.deleteDimension != null || it.setBasicFilter != null })
        assertTrue(plan.requests.mapNotNull { it.updateCells }.none { it.start.columnIndex == 1 })
        assertTrue(plan.requests.mapNotNull { it.updateCells }.all { !it.fields.contains("note") })
    }

    @Test fun `only owned rows absent from snapshot are cleared and wrong book is rejected`() {
        val plan = SheetsRecoveryPlan.build(book(false,false),book(true,true),SheetsSchema.LocaleCode.ES)
        assertEquals(4,plan.removedRows)
        assertEquals(0,plan.restoredRows)
        assertTrue(runCatching { SheetsRecoveryPlan.build(book(false,true).setSpreadsheetId("other"),book(true,true),SheetsSchema.LocaleCode.ES) }.isFailure)
    }

    @Test fun `recovery service resolves a previous fiscal profile with personal exact aliases`() {
        val defs = managedSheetDefinitions(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.GENERIC)
        fun book(): Spreadsheet = Spreadsheet().setSpreadsheetId("same").setSheets(defs.mapIndexed { id, definition ->
            val headers = when (id) {
                0 -> SheetsSchema.recibidasHeaders(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.ES_AUTONOMO)
                    .toMutableList().apply { add("Total antes de retención") }
                1 -> SheetsSchema.ingresosHeaders(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.ES_AUTONOMO)
                    .toMutableList().apply { add("Importe") }
                else -> definition.headers.toMutableList()
            }
            val row = MutableList<Any>(headers.size) { "" }
            row[definition.keyIndex] = when (definition.key) {
                SheetMetadata.EXPENSES, SheetMetadata.INCOMES -> uuid
                SheetMetadata.PRODUCTS -> "$uuid:product:1"
                else -> "$uuid:EXPENSE:DOCUMENT:tax:0"
            }
            Sheet().setProperties(SheetProperties().setSheetId(id).setTitle(definition.title)
                .setGridProperties(GridProperties().setColumnCount(50).setRowCount(1000)))
                .setData(listOf(GridData().setRowData(listOf(headers, row).map { values ->
                    RowData().setValues(values.map { CellData().setUserEnteredValue(ExtendedValue().setStringValue(it.toString())) })
                })))
        })
        val saved = book()
        val current = book()
        val prefer = SheetsRecoveryPlan.preferFiscalAliases(saved, SheetsSchema.LocaleCode.ES,
            SheetsFiscalProfile.GENERIC)
        assertTrue(prefer)
        val plan = SheetsRecoveryPlan.buildResolvingProfile(saved, current, SheetsSchema.LocaleCode.ES,
            SheetsFiscalProfile.GENERIC)
        assertEquals(4, plan.restoredRows)
        assertTrue(plan.requests.isNotEmpty())
        val personalIncome = current.sheets[1].data.single().rowData.first().getValues().size - 1
        assertTrue(plan.requests.mapNotNull { it.updateCells }
            .none { it.start.sheetId == 1 && it.start.rowIndex == 0 && it.start.columnIndex == personalIncome })
    }

    @Test fun `recovery replaces generated reports with repeated labels and keeps personal columns`() {
        fun fiscalBook(saved: Boolean): Spreadsheet {
            val base = book(false, true)
            val reports = managedSheetDefinitions(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.ES_AUTONOMO)
                .drop(4).mapIndexed { index, definition ->
                    val prefix = if (saved) emptyList() else listOf("Personal")
                    val values = listOf(prefix + definition.headers) + List(if (saved) 2 else 3) { row ->
                        prefix + listOf("Aviso", if (saved) "Guardado $row" else "Anterior")
                    }
                    Sheet().setProperties(SheetProperties().setSheetId(4 + index).setTitle(definition.title)
                        .setGridProperties(GridProperties().setColumnCount(20).setRowCount(100)))
                        .setData(listOf(GridData().setRowData(values.map { row ->
                            RowData().setValues(row.map { CellData().setUserEnteredValue(ExtendedValue().setStringValue(it.toString())) })
                        })))
                }
            return base.setSheets(base.sheets + reports)
        }
        val plan = SheetsRecoveryPlan.build(fiscalBook(true), fiscalBook(false),
            SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals(8, plan.restoredRows)
        assertEquals(2, plan.removedRows)
        for (sheet in 4..5) {
            val updates = plan.requests.mapNotNull { it.updateCells }.filter { it.start.sheetId == sheet }
            assertTrue(updates.all { it.start.columnIndex > 0 })
            assertEquals("Guardado 1", updates.single { it.start.rowIndex == 2 }.rows.single().getValues()[1].userEnteredValue.stringValue)
            assertTrue(updates.single { it.start.rowIndex == 3 }.rows.single().getValues().all { it.userEnteredValue == null })
        }
    }

    @Test fun `recovery follows a renamed managed tab by metadata`() {
        val current = book(false,true)
        current.sheets.first { it.properties.sheetId == 0 }.properties.title = "Gastos 2026"
        val plan = SheetsRecoveryPlan.build(book(false,true),current,SheetsSchema.LocaleCode.ES)
        assertEquals(4,plan.restoredRows)
    }
}
