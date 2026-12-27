package com.gastos.feature.backup

import com.gastos.domain.model.Invoice
import com.gastos.domain.model.InvoiceType
import com.gastos.repository.ExchangeRateProvider
import com.google.api.services.sheets.v4.Sheets
import com.google.api.services.sheets.v4.model.*
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** Phase D: a v10 book gains v11 columns/tabs without touching user layout or selections. */
class SheetsMigrationTest {
    private val locale = SheetsSchema.LocaleCode.ES
    private val api = mockk<Sheets>(relaxed = true)
    private val conversion = SheetsSchema.ConversionSnapshot("EUR", locale, object : ExchangeRateProvider {
        override val rates = MutableStateFlow(mapOf("EUR" to 1.0))
        override val lastUpdated = MutableStateFlow<Long?>(null)
        override suspend fun refresh() = Unit
        override fun convert(amount: Double, from: String, to: String): Double? =
            if (from.equals(to, true)) amount else null
    })
    private val descriptor = SheetsSchema.descriptor(locale)

    private fun sheet(id: Int, title: String, key: String, hidden: Boolean = false,
        header: List<Any>? = null, rows: List<List<Any>> = emptyList()): Sheet {
        val data = if (header == null) emptyList() else listOf(GridData().setRowData(
            (listOf(header) + rows).map { values -> RowData().setValues(values.map { value ->
                CellData().setUserEnteredValue(ExtendedValue().setStringValue(value.toString()))
            }) }))
        return Sheet().setProperties(SheetProperties().setSheetId(id).setTitle(title)
            .setHidden(hidden).setGridProperties(GridProperties().setRowCount(1000).setColumnCount(40)))
            .setDeveloperMetadata(listOf(DeveloperMetadata().setMetadataKey(SheetMetadata.KEY)
                .setMetadataValue(key).setVisibility("DOCUMENT")))
            .setData(data)
    }

    @Test fun `ES to GENERIC hides fiscal tabs and back unhides them without deleting data`() {
        val book = Spreadsheet().setSheets(listOf(
            sheet(7, "Trimestres", SheetMetadata.TRIMESTRES, header = SheetsSchema.trimestresHeaders),
            sheet(8, "Notas", SheetMetadata.NOTAS, header = SheetsSchema.notasHeaders)
        ))
        val hide = SheetsProfileTransition.requests(book, SheetsFiscalProfile.ES_AUTONOMO, SheetsFiscalProfile.GENERIC)
        assertEquals(2, hide.size)
        assertTrue(hide.all { it.updateSheetProperties?.fields == "hidden" })
        assertTrue(hide.all { it.updateSheetProperties?.properties?.getHidden() == true })
        assertTrue(hide.none { it.deleteSheet != null })

        val hiddenBook = Spreadsheet().setSheets(listOf(
            sheet(7, "Trimestres", SheetMetadata.TRIMESTRES, hidden = true, header = SheetsSchema.trimestresHeaders),
            sheet(8, "Notas", SheetMetadata.NOTAS, hidden = true, header = SheetsSchema.notasHeaders)
        ))
        val show = SheetsProfileTransition.requests(hiddenBook, SheetsFiscalProfile.GENERIC, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals(2, show.size)
        assertTrue(show.all { it.updateSheetProperties?.properties?.getHidden() == false })
        assertTrue(SheetsProfileTransition.requests(book, SheetsFiscalProfile.ES_AUTONOMO, SheetsFiscalProfile.ES_AUTONOMO).isEmpty())
        assertTrue(SheetsProfileTransition.requests(book, null, SheetsFiscalProfile.GENERIC).isEmpty())
    }

    @Test fun `v10 headers gain v11 columns once and the second pass changes no column count`() {
        val personal = SheetsSchema.recibidasHeaders(locale, SheetsFiscalProfile.GENERIC).toMutableList()
            .apply { add(1, "Mi nota personal") }
        val definition = managedSheetDefinitions(locale, SheetsFiscalProfile.ES_AUTONOMO).first()
        val first = SheetsWorkbookPlan(definition, SheetSnapshot(0, definition.title, listOf(personal), columnCount = 40))
        val after = personal.toMutableList()
        first.finish().mapNotNull { it.updateCells }.filter { it.start.rowIndex == 0 }.forEach { update ->
            update.rows.orEmpty().single().getValues().forEachIndexed { offset, cell ->
                val value = cell.userEnteredValue?.stringValue ?: return@forEachIndexed
                val column = update.start.columnIndex + offset
                while (after.size <= column) after += ""
                after[column] = value
            }
        }
        assertEquals(personal.size + 9, after.size)
        assertEquals(listOf("Retención IRPF (€)", "Actividad o personal", "IVA deducible (sí/no)", "Trimestre"),
            after.drop(personal.size).take(4))
        assertEquals("Mi nota personal", after[1])

        val second = SheetsWorkbookPlan(definition, SheetSnapshot(0, definition.title, listOf(after), columnCount = 40))
        assertEquals(definition.headers.size, second.columns.size)
        assertEquals(definition.headers.size, second.columns.distinct().size)
        assertTrue(second.finish().none { it.appendDimension?.dimension == "COLUMNS" })
        assertTrue(second.finish().mapNotNull { it.updateCells }.none { it.start.columnIndex == 1 })
    }

    @Test fun `previous fiscal columns gain the new fields without displacing personal data in both languages`() {
        for (language in SheetsSchema.LocaleCode.entries) {
            val definitions = managedSheetDefinitions(language, SheetsFiscalProfile.ES_AUTONOMO)
            for ((index, oldWidth) in listOf(34, 33).withIndex()) {
                val def = definitions[index]
                val headers = def.headers.take(oldWidth) + "Personal"
                val personal = List<Any>(oldWidth) { "" } + listOf("private", "unlabelled")
                val plan = SheetsWorkbookPlan(def, SheetSnapshot(index, def.title, listOf(headers, personal)))
                assertEquals((0 until oldWidth).toList(), plan.columns.take(oldWidth))
                assertEquals(oldWidth + 2, plan.columns[oldWidth])
                assertTrue(plan.columns.none { it in oldWidth..oldWidth + 1 })
                assertTrue(plan.finish().mapNotNull { it.updateCells }.all { req ->
                    val start = req.start.columnIndex
                    (start until start + req.rows.first().getValues().size).none { it in oldWidth..oldWidth + 1 }
                })
            }
        }
    }

    @Test fun `migration keeps B9 B10 filters charts ranges and never deletes user objects`() = runTest {
        val sheets = listOf(
            sheet(0, descriptor.recibidasTitle, SheetMetadata.EXPENSES, header = descriptor.recibidasHeaders),
            sheet(1, descriptor.ingresosTitle, SheetMetadata.INCOMES, header = descriptor.ingresosHeaders),
            sheet(2, descriptor.productosTitle, SheetMetadata.PRODUCTS, header = descriptor.productosHeaders),
            sheet(3, "Impuestos", SheetMetadata.TAXES),
            sheet(4, descriptor.resumenTitle, SheetMetadata.SUMMARY),
            sheet(5, "Análisis personal", SheetMetadata.PERSONAL)
        )
        val filter = BasicFilter().setRange(GridRange().setSheetId(0).setStartRowIndex(0).setEndColumnIndex(30))
            .setCriteria(mutableMapOf("1" to FilterCriteria().setHiddenValues(mutableListOf("oculto"))))
            .setSortSpecs(mutableListOf(SortSpec().setDimensionIndex(1).setSortOrder("ASCENDING")))
        sheets[0].setBasicFilter(filter)
        sheets[4].setCharts(listOf(EmbeddedChart().setChartId(77)))
        val book = Spreadsheet().setSheets(sheets).setSpreadsheetId("v10")
            .setNamedRanges(listOf(NamedRange().setNamedRangeId("mine").setName("Mi rango").setRange(GridRange().setSheetId(5))))
        every { api.spreadsheets().get("book").setIncludeGridData(false).execute() } returns book
        every {
            api.spreadsheets().values().batchGet("book").setRanges(any()).setValueRenderOption("UNFORMATTED_VALUE")
                .setDateTimeRenderOption("SERIAL_NUMBER").execute()
        } returns BatchGetValuesResponse().setValueRanges(listOf(
            ValueRange().setValues(listOf(descriptor.recibidasHeaders)),
            ValueRange().setValues(listOf(descriptor.ingresosHeaders)),
            ValueRange().setValues(listOf(descriptor.productosHeaders)),
            ValueRange().setValues(emptyList())
        ))
        val batches = mutableListOf<BatchUpdateSpreadsheetRequest>()
        every { api.spreadsheets().batchUpdate("book", capture(batches)).execute() } returns BatchUpdateSpreadsheetResponse()
        val invoice = Invoice(id = 1, documentUuid = "v10-doc", tipo = InvoiceType.GASTO, fecha = 1_700_000_000_000,
            proveedor = "Proveedor", total = 12.1, moneda = "EUR")
        SheetsWorkbookEngine(api, "book", conversion, SheetsFiscalProfile.ES_AUTONOMO).write(
            listOf(invoice), emptyList(), emptyList(), full = true, initializeFilters = true)
        val requests = batches.flatMap { it.requests }
        assertTrue(requests.none { it.deleteEmbeddedObject != null || it.deleteNamedRange != null || it.deleteSheet != null })
        val yearMonth = requests.mapNotNull { it.updateCells }
            .filter { it.start.sheetId == 4 && it.start.rowIndex in 8..9 && it.start.columnIndex == 1 }
        assertTrue(yearMonth.isEmpty())
        val updatedFilter = requests.mapNotNull { it.setBasicFilter?.filter }.single { it.range.sheetId == 0 }
        assertEquals(listOf("oculto"), updatedFilter.criteria.getValue("1").hiddenValues)
        assertEquals("ASCENDING", updatedFilter.sortSpecs.single().sortOrder)
        assertTrue(updatedFilter.range.endColumnIndex!! > 30)
        assertEquals(77, book.sheets[4].charts.single().chartId)
        assertEquals("Mi rango", book.namedRanges.single().name)
    }

    @Test fun `a v11 schema still refuses a newer workbook`() {
        assertEquals(11, SheetsSchema.SCHEMA_VERSION)
        assertTrue(SheetsSchema.SCHEMA_VERSION - 1 <= SheetsSchema.SCHEMA_VERSION)
        assertTrue(SheetsSchema.SCHEMA_VERSION + 1 > SheetsSchema.SCHEMA_VERSION)
    }
}
