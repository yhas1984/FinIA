package com.gastos.feature.backup

import com.gastos.domain.model.*
import com.gastos.repository.ExchangeRateProvider
import com.google.api.client.json.gson.GsonFactory
import com.google.api.services.sheets.v4.Sheets
import com.google.api.services.sheets.v4.model.*
import io.mockk.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class SheetsWorkbookEngineTest {
    private val api = mockk<Sheets>(relaxed = true)
    private val rates = mockk<ExchangeRateProvider>(relaxed = true)
    private val conversion = SheetsSchema.ConversionSnapshot("EUR", SheetsSchema.LocaleCode.ES, rates)
    private val descriptor = SheetsSchema.descriptor(SheetsSchema.LocaleCode.ES)
    private val batches = mutableListOf<BatchUpdateSpreadsheetRequest>()
    private val requestedRanges = mutableListOf<List<String>>()
    private fun metadataSheets(expenseTitle: String = descriptor.recibidasTitle, tagSheets: Boolean = true): List<Sheet> =
        listOf(
            expenseTitle to SheetMetadata.EXPENSES,
            descriptor.ingresosTitle to SheetMetadata.INCOMES,
            descriptor.productosTitle to SheetMetadata.PRODUCTS,
            "Impuestos" to SheetMetadata.TAXES,
            descriptor.resumenTitle to SheetMetadata.SUMMARY,
            "Análisis personal" to SheetMetadata.PERSONAL
        ).mapIndexed { index, (title, key) ->
            Sheet().setProperties(SheetProperties().setSheetId(index).setTitle(title).setGridProperties(GridProperties().setRowCount(1000).setColumnCount(30)))
                .setDeveloperMetadata(if (tagSheets) listOf(DeveloperMetadata().setMetadataKey(SheetMetadata.KEY).setMetadataValue(key).setVisibility("DOCUMENT")) else emptyList())
                .setBasicFilter(BasicFilter().setRange(GridRange().setSheetId(index)).setCriteria(hashMapOf("1" to FilterCriteria().setHiddenValues(arrayListOf("private filter")))))
        }
    private fun prepare(rows: List<List<Any>> = emptyList(), incomes: List<List<Any>> = emptyList(),
        products: List<List<Any>> = emptyList(), taxes: List<List<Any>> = emptyList(),
        expenseTitle: String = descriptor.recibidasTitle, tagSheets: Boolean = true) {
        val sheets = metadataSheets(expenseTitle, tagSheets)
        every { api.spreadsheets().get("book").setIncludeGridData(false).execute() } returns Spreadsheet().setSheets(sheets)
        every { api.spreadsheets().values().batchGet("book").setRanges(capture(requestedRanges)).setValueRenderOption("UNFORMATTED_VALUE").setDateTimeRenderOption("SERIAL_NUMBER").execute() } returns
            BatchGetValuesResponse().setValueRanges(listOf(ValueRange().setValues(rows), ValueRange().setValues(incomes),
                ValueRange().setValues(products),ValueRange().setValues(taxes)))
        every { api.spreadsheets().batchUpdate("book",capture(batches)).execute() } returns BatchUpdateSpreadsheetResponse()
    }
    @Test fun `document products taxes and remote summary use one commit and preserve filters`() = runTest {
        prepare()
        val invoice = Invoice(id=1,tipo=InvoiceType.GASTO,fecha=1_700_000_000_000,proveedor="Store",total=12.1,moneda="EUR",ivaPercent=null,
            taxes=listOf(DocumentTax("VAT",21.0,10.0,2.1,TaxTreatment.TAXABLE)))
        val product = Product(id=1,invoiceId=1,descripcion="Item",cantidad=1.0,precioUnitario=10.0,subtotal=10.0)
        SheetsWorkbookEngine(api,"book",conversion).write(listOf(invoice),emptyList(),listOf(product))
        assertEquals(1,batches.size)
        val requests = batches.single().requests
        assertTrue(requests.none { it.deleteSheet != null || it.deleteDimension != null || it.setBasicFilter != null })
        assertTrue(requests.mapNotNull { it.updateCells?.start?.sheetId }.containsAll(listOf(0,2,3,4)))
        val formulas = requests.flatMap { it.updateCells?.rows.orEmpty() }.flatMap { it.getValues() }.mapNotNull { it.userEnteredValue?.formulaValue }
        assertTrue(formulas.any { it.contains("SUMPRODUCT") && it.contains("'Facturas Recibidas'!") })
        assertTrue(formulas.none { it.contains("12.1") }) // A local amount is never a summary literal.
        assertTrue(formulas.any { it.contains("No disponible") && it.contains("=B7") })
    }
    @Test fun `tax tab publishes readable labels in the fiscal profile`() = runTest {
        prepare()
        val invoice = Invoice(id=1,tipo=InvoiceType.GASTO,fecha=1_700_000_000_000,proveedor="Store",total=12.1,moneda="EUR",
            taxes=listOf(DocumentTax("VAT",21.0,10.0,2.1,TaxTreatment.TAXABLE,TaxEffect.CHARGE)))
        SheetsWorkbookEngine(api,"book",conversion, SheetsFiscalProfile.ES_AUTONOMO).write(listOf(invoice),emptyList(),emptyList())
        val values = batches.single().requests.mapNotNull { it.updateCells }
            .filter { it.start.sheetId == 3 && it.start.rowIndex == 1 }
            .flatMap { it.rows.orEmpty() }
            .flatMap { it.getValues() }
            .mapNotNull { it.userEnteredValue?.stringValue }
        assertTrue(values.containsAll(listOf("Gasto", "Documento", "Sujeta", "Cargo")))
        assertTrue(values.none { it in setOf("EXPENSE", "DOCUMENT", "TAXABLE", "CHARGE") })
    }

    @Test fun `generic tax tab keeps the existing enum values`() = runTest {
        prepare()
        val invoice = Invoice(id=1,tipo=InvoiceType.GASTO,fecha=1_700_000_000_000,proveedor="Store",total=12.1,moneda="EUR",
            taxes=listOf(DocumentTax("VAT",21.0,10.0,2.1,TaxTreatment.TAXABLE,TaxEffect.CHARGE)))
        SheetsWorkbookEngine(api,"book",conversion).write(listOf(invoice),emptyList(),emptyList())
        val values = batches.single().requests.mapNotNull { it.updateCells }
            .filter { it.start.sheetId == 3 && it.start.rowIndex == 1 }
            .flatMap { it.rows.orEmpty() }
            .flatMap { it.getValues() }
            .mapNotNull { it.userEnteredValue?.stringValue }
        assertTrue(values.containsAll(listOf("EXPENSE", "DOCUMENT", "TAXABLE", "CHARGE")))
        assertTrue(values.none { it in setOf("Gasto", "Documento", "Sujeta", "Cargo") })
    }

    @Test fun `profile change extends the filter over the new fiscal columns`() = runTest {
        prepare()
        val invoice = Invoice(id=1,tipo=InvoiceType.GASTO,fecha=1_700_000_000_000,proveedor="Store",total=12.1,moneda="EUR")
        SheetsWorkbookEngine(api,"book",conversion, SheetsFiscalProfile.ES_AUTONOMO)
            .write(listOf(invoice),emptyList(),emptyList(), initializeFilters = true)
        val filter = batches.single().requests.mapNotNull { it.setBasicFilter?.filter }
            .single { it.range.sheetId == 0 }
        assertEquals(39, filter.range.endColumnIndex)
        assertTrue(filter.criteria.containsKey("1"))
    }

    @Test fun `fiscal workbook creates and fills the Trimestres tab`() = runTest {
        prepare()
        val invoice = Invoice(id=1,tipo=InvoiceType.GASTO,fecha=1_700_000_000_000,proveedor="Store",total=121.0,
            baseImponible=100.0,cuotaIva=21.0,activityScope=FiscalActivity.BUSINESS,
            taxes=listOf(DocumentTax("IVA",21.0,100.0,21.0)))
        SheetsWorkbookEngine(api,"book",conversion, SheetsFiscalProfile.ES_AUTONOMO)
            .write(listOf(invoice),emptyList(),emptyList())
        val requests = batches.flatMap { it.requests }
        val added = requests.single { it.addSheet?.properties?.title == "Trimestres" }.addSheet.properties
        val cells = requests.mapNotNull { it.updateCells }
            .filter { it.start.sheetId == added.sheetId }
            .flatMap { it.rows.orEmpty() }
            .flatMap { it.getValues() }
            .mapNotNull { it.userEnteredValue?.stringValue }
        assertTrue(cells.contains("303"))
        assertTrue(cells.contains("Resultado del régimen general (46)"))
        assertTrue(cells.contains("130"))
    }

    @Test fun `restored fiscal tabs clear stale tails without writing into personal columns or tabs`() = runTest {
        prepare()
        val tabs = listOf("Trimestres" to SheetMetadata.TRIMESTRES, "Notas" to SheetMetadata.NOTAS)
            .mapIndexed { index, (title, key) ->
                Sheet().setProperties(SheetProperties().setSheetId(index + 6).setTitle(title).setHidden(true)
                    .setGridProperties(GridProperties().setRowCount(1000).setColumnCount(10)))
                    .setDeveloperMetadata(listOf(DeveloperMetadata().setMetadataKey(SheetMetadata.KEY).setMetadataValue(key)))
            }
        every { api.spreadsheets().get("book").setIncludeGridData(false).execute() } returns
            Spreadsheet().setSheets(metadataSheets() + tabs)
        val reports = listOf(SheetsSchema.trimestresHeaders, SheetsSchema.notasHeaders).map { headers ->
            val rows = List(121) { row ->
                when (row) {
                    0 -> listOf("Personal") + headers
                    120 -> listOf("Keep", "Obsolete", 99.0)
                    else -> emptyList()
                }
            }
            ValueRange().setValues(rows)
        }
        every {
            api.spreadsheets().values().batchGet("book").setRanges(capture(requestedRanges))
                .setValueRenderOption("UNFORMATTED_VALUE").setDateTimeRenderOption("SERIAL_NUMBER").execute()
        } returns BatchGetValuesResponse().setValueRanges(List(4) { ValueRange() } + reports)
        SheetsWorkbookEngine(api, "book", conversion, SheetsFiscalProfile.ES_AUTONOMO, SheetsFiscalProfile.GENERIC)
            .write(emptyList(), emptyList(), emptyList())
        val updates = batches.flatMap { it.requests }.mapNotNull { it.updateCells }
        assertTrue(updates.none { it.start.sheetId == 5 })
        assertEquals(6, requestedRanges.last().size)
        val expenseFilter = batches.flatMap { it.requests }.mapNotNull { it.setBasicFilter?.filter }
            .single { it.range.sheetId == 0 }
        assertEquals(39, expenseFilter.range.endColumnIndex)
        assertTrue(expenseFilter.criteria.containsKey("1"))
        for (id in 6..7) {
            val writes = updates.filter { it.start.sheetId == id }
            assertTrue(writes.all { it.start.columnIndex > 0 })
            assertTrue(writes.any { it.start.rowIndex == 1 })
            val tail = writes.single { it.start.rowIndex == 120 }
            assertTrue(tail.rows.single().getValues().all { it.userEnteredValue == null })
        }
    }

    @Test fun `receipt and income separate surcharges while taxes retain both original bases`() = runTest {
        prepare()
        every { rates.convertWithMeta(any(), "EUR", "EUR") } answers {
            ExchangeRateProvider.ConvertResult(firstArg(), 1.0, null, wasNative = true)
        }
        val taxes = listOf(
            DocumentTax("IVA", 21.0, 100.0, 21.0, TaxTreatment.TAXABLE),
            DocumentTax("Recargo de equivalencia", 5.2, 100.0, 5.2, TaxTreatment.TAXABLE)
        )
        val expense = Invoice(id = 1, fecha = 1, proveedor = "Shop", tipo = InvoiceType.GASTO, total = 126.2, taxes = taxes)
        val income = Income(id = 2, fecha = 1, concepto = "Income", monto = 126.2, taxes = taxes)
        SheetsWorkbookEngine(api, "book", conversion, SheetsFiscalProfile.ES_AUTONOMO)
            .write(listOf(expense), listOf(income), emptyList())
        val state = FakeSheetState(emptyMap())
        batches.forEach(state::apply)
        assertEquals(listOf(100.0, 21.0, 21.0, 5.2), state.values(0)[1].subList(5, 9))
        assertEquals(listOf(100.0, 21.0, 21.0), state.values(1)[1].subList(28, 31))
        val components = state.values(3).drop(1)
        assertEquals(4, components.size)
        assertTrue(components.all { it[6] == 100.0 })
        assertEquals(listOf(5.2, 5.2, 21.0, 21.0), components.map { it[7] as Double }.sorted())
        for (locale in SheetsSchema.LocaleCode.entries) {
            val generic = SheetsSchema.expenseRow(expense, conversion.copy(locale = locale))
            assertEquals(100.0, generic[5])
            assertEquals(21.0, generic[7])
            assertEquals(5.2, generic[8])
        }
    }

    @Test fun `applied timeout retry updates document at existing row without duplicate append`() = runTest {
        val invoice = Invoice(id=1,tipo=InvoiceType.GASTO,fecha=1_700_000_000_000,proveedor="Store",total=12.1,moneda="EUR",ivaPercent=null)
        prepare(listOf(descriptor.recibidasHeaders, SheetsSchema.expenseRow(invoice,conversion)))
        SheetsWorkbookEngine(api,"book",conversion).write(listOf(invoice),emptyList(),emptyList())
        assertTrue(batches.single().requests.filter { it.updateCells?.start?.sheetId == 0 }.all { it.updateCells.start.rowIndex <= 1 })
    }
    @Test fun `writer transfer before commit prevents any financial write`() = runTest {
        prepare()
        val result = runCatching { SheetsWorkbookEngine(api,"book",conversion) { error("SHEETS_OTHER_DEVICE") }.write(emptyList(),emptyList(),emptyList()) }
        assertTrue(result.isFailure)
        assertTrue(batches.isEmpty())
    }
    @Test fun `expense deletion never clears income or income taxes with the same UUID and preserves ambiguous products`() = runTest {
        val uuid = "550e8400-e29b-41d4-a716-446655440000"
        val expense = Invoice(documentUuid=uuid,id=1,fecha=1,proveedor="Expense",tipo=InvoiceType.GASTO,total=1.0)
        val income = Income(documentUuid=uuid,id=1,fecha=1,concepto="Income",monto=2.0)
        val product = Product(id=1,invoiceId=1,descripcion="Ambiguous existing owner",precioUnitario=1.0)
        val taxDefinition = managedSheetDefinitions(SheetsSchema.LocaleCode.ES)[3]
        fun tax(kind: String): List<Any> = listOf("$uuid:$kind:DOCUMENT:tax:0",uuid,kind,"DOCUMENT","VAT",21.0,1.0,0.21,"EUR","TAXABLE","CHARGE",1,2026)
        prepare(listOf(descriptor.recibidasHeaders,SheetsSchema.expenseRow(expense,conversion)),
            listOf(descriptor.ingresosHeaders,SheetsSchema.incomeRow(income,conversion)),
            listOf(descriptor.productosHeaders,SheetsSchema.productRow(product,"Ambiguous owner","EUR",conversion,uuid,1)),
            listOf(taxDefinition.headers,tax("EXPENSE"),tax("INCOME")))
        SheetsWorkbookEngine(api,"book",conversion).write(emptyList(),emptyList(),emptyList(),
            deletions=setOf(SheetsDocumentKey(RemoteSyncTarget.EXPENSE_SHEETS,uuid)))
        val updates = batches.single().requests.mapNotNull { it.updateCells }
        fun dataRows(sheet: Int, row: Int) = updates.filter { it.start.sheetId == sheet && it.start.rowIndex == row }
        assertTrue(dataRows(0,1).isNotEmpty())
        assertTrue(dataRows(0,1).flatMap { it.rows.orEmpty() }.flatMap { it.getValues() }.all { it.userEnteredValue == null })
        assertTrue(dataRows(1,1).isEmpty())
        assertTrue(dataRows(2,1).isEmpty())
        assertTrue(dataRows(3,1).isNotEmpty())
        assertTrue(dataRows(3,2).isEmpty())
    }

    @Test fun `an incremental replacement cannot reuse a product belonging to a shared remote UUID`() = runTest {
        val uuid = "shared"
        val income = Income(id = 1, fecha = 1, concepto = "Income", monto = 1.0, documentUuid = uuid)
        val old = Product(id = 1, invoiceId = 1, descripcion = "Original", precioUnitario = 1.0)
        prepare(
            incomes = listOf(descriptor.ingresosHeaders, SheetsSchema.incomeRow(income, conversion)),
            products = listOf(descriptor.productosHeaders, SheetsSchema.productRow(old, "Owner", "EUR", conversion, uuid, 1))
        )
        val new = Invoice(id = 2, fecha = 2, proveedor = "New", tipo = InvoiceType.GASTO, total = 2.0)
        SheetsWorkbookEngine(api, "book", conversion).write(
            listOf(new), emptyList(), listOf(old.copy(id = 2, invoiceId = 2)),
            deletions = setOf(SheetsDocumentKey(RemoteSyncTarget.EXPENSE_SHEETS, uuid))
        )
        val productUpdates = batches.flatMap { it.requests }.mapNotNull { it.updateCells }
            .filter { it.start.sheetId == 2 && it.start.rowIndex > 0 }
        assertEquals(listOf(2), productUpdates.map { it.start.rowIndex })
    }

    @Test fun `income deletion never clears an expense with the same UUID`() = runTest {
        val expense = Invoice(id=1,fecha=1,proveedor="Expense",tipo=InvoiceType.GASTO,total=1.0)
        val income = Income(documentUuid=expense.documentUuid,id=1,fecha=1,concepto="Income",monto=2.0)
        prepare(listOf(descriptor.recibidasHeaders,SheetsSchema.expenseRow(expense,conversion)),
            listOf(descriptor.ingresosHeaders,SheetsSchema.incomeRow(income,conversion)))
        SheetsWorkbookEngine(api,"book",conversion).write(emptyList(),emptyList(),emptyList(),
            deletions=setOf(SheetsDocumentKey(RemoteSyncTarget.INCOME_SHEETS,expense.documentUuid)))
        val updates = batches.single().requests.mapNotNull { it.updateCells }
        assertTrue(updates.none { it.start.sheetId == 0 && it.start.rowIndex == 1 })
        assertTrue(updates.any { it.start.sheetId == 1 && it.start.rowIndex == 1 })
    }
    @Test fun `renamed managed tab receives rows and summary uses its actual title`() = runTest {
        prepare(expenseTitle = "Gastos 2026")
        val invoice = Invoice(id=1,documentUuid="renamed-uuid",tipo=InvoiceType.GASTO,fecha=1_700_000_000_000,
            proveedor="Store",total=12.1,moneda="EUR",ivaPercent=null)
        SheetsWorkbookEngine(api,"book",conversion).write(listOf(invoice),emptyList(),emptyList())
        val requests = batches.single().requests
        assertTrue(requests.none { it.addSheet?.properties?.title == descriptor.recibidasTitle })
        assertTrue(requests.mapNotNull { it.updateCells?.start?.sheetId }.contains(0))
        val formulas = requests.flatMap { it.updateCells?.rows.orEmpty() }.flatMap { it.getValues() }
            .mapNotNull { it.userEnteredValue?.formulaValue }
        assertTrue(formulas.any { it.contains("'Gastos 2026'!") })
    }

    @Test fun `deleting and adding the same amount reuses rows instead of growing the sheet`() = runTest {
        val old = (1..100).map { index ->
            Invoice(id = index.toLong(), documentUuid = "old-$index", tipo = InvoiceType.GASTO,
                fecha = 1_700_000_000_000L + index, proveedor = "Old $index", total = 12.1, moneda = "EUR", ivaPercent = null)
        }
        prepare(rows = listOf(descriptor.recibidasHeaders) + old.map { SheetsSchema.expenseRow(it, conversion) })
        val added = (51..100).map { index ->
            Invoice(id = 200L + index, documentUuid = "new-$index", tipo = InvoiceType.GASTO,
                fecha = 1_700_000_000_000L + index, proveedor = "New $index", total = 12.1, moneda = "EUR", ivaPercent = null)
        }
        val deletions = (51..100).map { SheetsDocumentKey(RemoteSyncTarget.EXPENSE_SHEETS, "old-$it") }.toSet()
        SheetsWorkbookEngine(api, "book", conversion).write(added, emptyList(), emptyList(), deletions = deletions)
        val updates = batches.flatMap { it.requests }.mapNotNull { it.updateCells }
            .filter { it.start.sheetId == 0 }
        assertTrue(updates.map { it.start.rowIndex }.containsAll((51..100).toSet()))
        assertTrue(updates.none { it.start.rowIndex > 100 })
        assertTrue(batches.flatMap { it.requests }.none { it.appendDimension?.dimension == "ROWS" })
    }

    @Test fun `two thousand documents stay within batch limits and keep one value request per row`() = runTest {
        prepare()
        val invoices = (1..2_000).map { index ->
            Invoice(id=index.toLong(),documentUuid="uuid-$index",tipo=InvoiceType.GASTO,
                fecha=1_700_000_000_000L + index,proveedor="Provider $index",total=12.1,moneda="EUR",ivaPercent=null)
        }
        SheetsWorkbookEngine(api,"book",conversion).write(invoices,emptyList(),emptyList())
        assertTrue(batches.size > 1)
        val updates = batches.flatMap { it.requests }.mapNotNull { it.updateCells }.filter { it.start.sheetId == 0 }
        assertEquals(2_001,updates.size)
        assertEquals(2_001,updates.map { it.start.rowIndex }.distinct().size)
        assertTrue(batches.all { it.requests.size <= 801 })
        batches.forEach { batch ->
            val payload = GsonFactory.getDefaultInstance().toString(batch).toByteArray(Charsets.UTF_8)
            assertTrue("payload ${payload.size} bytes", payload.size < 10 * 1024 * 1024)
        }
        assertTrue(batches.last().requests.any { it.createDeveloperMetadata != null })
        assertTrue(batches.dropLast(1).none { batch -> batch.requests.any { it.createDeveloperMetadata != null } })
    }

    @Test fun `full export with products taxes and personal columns stays under the batch limits`() = runTest {
        val personalHeaders = descriptor.recibidasHeaders.toMutableList().apply { add(1, "Personal note") }
        prepare(rows = listOf(personalHeaders))
        val invoices = (1..2_000).map { index ->
            Invoice(id=index.toLong(),documentUuid="uuid-$index",tipo=InvoiceType.GASTO,
                fecha=1_700_000_000_000L + index,proveedor="Provider $index",total=12.1,moneda="EUR",
                baseImponible=10.0,cuotaIva=2.1,ivaPercent=21.0,
                taxes=listOf(DocumentTax("IVA",21.0,10.0,2.1,TaxTreatment.TAXABLE)))
        }
        val products = invoices.map { invoice ->
            Product(id=invoice.id,invoiceId=invoice.id,descripcion="Item ${invoice.id}",cantidad=1.0,
                precioUnitario=10.0,subtotal=10.0)
        }
        SheetsWorkbookEngine(api,"book",conversion).write(invoices,emptyList(),products,full=true)
        assertTrue("expected chunked export", batches.size > 1)
        batches.forEach { batch ->
            val payload = GsonFactory.getDefaultInstance().toString(batch).toByteArray(Charsets.UTF_8)
            assertTrue("payload ${payload.size} bytes", payload.size < 10 * 1024 * 1024)
            assertTrue(batch.requests.size <= 801)
        }
        val rowBatches = mutableMapOf<String, MutableSet<Int>>()
        batches.forEachIndexed { index, batch ->
            batch.requests.mapNotNull { it.updateCells?.start }.forEach { start ->
                rowBatches.getOrPut("${start.sheetId}:${start.rowIndex}") { mutableSetOf() }.add(index)
            }
        }
        assertTrue(rowBatches.values.all { it.size == 1 })
        val updates = batches.flatMap { it.requests }.mapNotNull { it.updateCells }
        assertEquals(4_002,updates.count { it.start.sheetId == 0 }) // two contiguous runs per row because of the personal column
        assertEquals(2_001,updates.count { it.start.sheetId == 2 })
        assertEquals(2_001,updates.count { it.start.sheetId == 3 })
        assertTrue(updates.filter { it.start.sheetId == 0 }.map { it.start.rowIndex }.distinct().size == 2_001)
        assertTrue(batches.last().requests.any { it.createDeveloperMetadata != null })
        assertTrue(batches.dropLast(1).none { batch -> batch.requests.any { it.createDeveloperMetadata != null } })
    }

    @Test fun `ES profile writes the fiscal headers and values`() = runTest {
        prepare()
        val invoice = Invoice(id=1,documentUuid="fiscal-uuid",tipo=InvoiceType.GASTO,fecha=1_700_000_000_000,
            proveedor="Store",total=1_060.0,baseImponible=1_000.0,cuotaIva=210.0,ivaPercent=21.0,irpfPercent=15.0,
            activityScope=FiscalActivity.BUSINESS,vatTreatment=TaxTreatment.TAXABLE,
            withholdingState=WithholdingState.KNOWN,vatDeductible=VatDeductible.YES,
            taxes=listOf(DocumentTax("IVA",21.0,1_000.0,210.0,TaxTreatment.TAXABLE),
                DocumentTax("IRPF",15.0,1_000.0,150.0,TaxTreatment.TAXABLE,TaxEffect.WITHHOLDING)))
        SheetsWorkbookEngine(api,"book",conversion,SheetsFiscalProfile.ES_AUTONOMO).write(listOf(invoice),emptyList(),emptyList())
        val header = batches.flatMap { it.requests }.mapNotNull { it.updateCells }
            .first { it.start.sheetId == 0 && it.start.rowIndex == 0 }
            .rows.single().getValues()
        assertEquals(39, header.size)
        assertEquals("Retención IRPF (€)", header[30].userEnteredValue.stringValue)
        assertEquals("Actividad o personal", header[31].userEnteredValue.stringValue)
        assertEquals("IVA deducible (sí/no)", header[32].userEnteredValue.stringValue)
        assertEquals("Trimestre", header[33].userEnteredValue.stringValue)
    }

    private fun prepareTwoDefaultSheets(
        secondValues: List<List<Any>> = emptyList(),
        thirdValues: List<List<Any>>? = null,
        secondHasChart: Boolean = false,
        secondHasNote: Boolean = false,
        secondHasComment: Boolean = false,
        secondHasImage: Boolean = false
    ) {
        val second = Sheet().setProperties(SheetProperties().setSheetId(1).setTitle("Hoja 2")
            .setGridProperties(GridProperties().setRowCount(1000).setColumnCount(30)))
            .setCharts(if (secondHasChart) listOf(EmbeddedChart().setChartId(9)) else emptyList())
        if (secondHasNote) {
            second.setData(listOf(GridData().setRowData(listOf(RowData().setValues(listOf(
                CellData().setNote("keep note")))))))
        }
        if (secondHasComment) second.set("commentAnchors", listOf(mapOf("anchorId" to "x")))
        if (secondHasImage) second.set("embeddedImages", listOf(mapOf("imageId" to "x")))
        val sheets = mutableListOf(
            Sheet().setProperties(SheetProperties().setSheetId(0).setTitle("Hoja 1")
                .setGridProperties(GridProperties().setRowCount(1000).setColumnCount(30))),
            second
        )
        if (thirdValues != null) {
            sheets += Sheet().setProperties(SheetProperties().setSheetId(2).setTitle("Hoja 3")
                .setGridProperties(GridProperties().setRowCount(1000).setColumnCount(30)))
        }
        every { api.spreadsheets().get("book").setIncludeGridData(false).execute() } returns Spreadsheet().setSheets(sheets)
        every { api.spreadsheets().get("book").setIncludeGridData(true).setRanges(any()).execute() } returns
            Spreadsheet().setSheets(sheets)
        every { api.spreadsheets().values().get("book", "'Hoja 1'").execute() } returns ValueRange().setValues(emptyList())
        every { api.spreadsheets().values().get("book", "'Hoja 2'").execute() } returns ValueRange().setValues(secondValues)
        if (thirdValues != null) {
            every { api.spreadsheets().values().get("book", "'Hoja 3'").execute() } returns ValueRange().setValues(thirdValues)
        }
        every {
            api.spreadsheets().values().batchGet("book").setRanges(any()).setValueRenderOption("UNFORMATTED_VALUE")
                .setDateTimeRenderOption("SERIAL_NUMBER").execute()
        } returns BatchGetValuesResponse().setValueRanges(emptyList())
        every { api.spreadsheets().batchUpdate("book", capture(batches)).execute() } returns BatchUpdateSpreadsheetResponse()
        batches.clear()
    }

    @Test fun `initial workbook with two default sheets leaves only the managed generic set`() = runTest {
        prepareTwoDefaultSheets()
        SheetsWorkbookEngine(api, "book", conversion).write(emptyList(), emptyList(), emptyList(), initializeWorkbook = true)
        val requests = batches.flatMap { it.requests }
        assertEquals(1, requests.count { it.deleteSheet?.sheetId == 1 })
        assertEquals(1, requests.count { it.updateSheetProperties?.properties?.title == descriptor.recibidasTitle })
        val added = requests.mapNotNull { it.addSheet?.properties?.title }
        val expected = setOf(descriptor.recibidasTitle, descriptor.ingresosTitle, descriptor.productosTitle,
            "Impuestos", descriptor.resumenTitle, "Análisis personal")
        assertEquals(expected - descriptor.recibidasTitle, added.toSet())
        assertEquals(expected, (added + descriptor.recibidasTitle).toSet())
        assertTrue(requests.none { it.addSheet?.properties?.title?.startsWith("Hoja") == true })
    }

    @Test fun `initial workbook with two default sheets leaves exactly six base plus fiscal tabs`() = runTest {
        prepareTwoDefaultSheets()
        SheetsWorkbookEngine(api, "book", conversion, SheetsFiscalProfile.ES_AUTONOMO)
            .write(emptyList(), emptyList(), emptyList(), initializeWorkbook = true)
        val requests = batches.flatMap { it.requests }
        assertEquals(1, requests.count { it.deleteSheet?.sheetId == 1 })
        val added = requests.mapNotNull { it.addSheet?.properties?.title }.toSet()
        val expected = setOf(descriptor.recibidasTitle, descriptor.ingresosTitle, descriptor.productosTitle,
            "Impuestos", "Trimestres", "Notas", descriptor.resumenTitle, "Análisis personal")
        assertEquals(expected - descriptor.recibidasTitle, added)
        assertEquals(expected, added + descriptor.recibidasTitle)
        assertTrue(requests.none { it.addSheet?.properties?.title?.startsWith("Hoja") == true })
    }

    @Test fun `incomplete grid response cannot authorize removal of default tabs`() = runTest {
        prepareTwoDefaultSheets()
        every { api.spreadsheets().get("book").setIncludeGridData(true).setRanges(any()).execute() } returns
            Spreadsheet().setSheets(emptyList())
        val result = runCatching {
            SheetsWorkbookEngine(api, "book", conversion).write(emptyList(), emptyList(), emptyList(), initializeWorkbook = true)
        }
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("SHEETS_EXTRA_SHEET_CONTENT"))
        assertTrue(batches.isEmpty())
    }

    @Test fun `extra default sheet with data aborts before any delete`() = runTest {
        prepareTwoDefaultSheets(secondValues = listOf(listOf("keep me")))
        val result = runCatching {
            SheetsWorkbookEngine(api, "book", conversion).write(emptyList(), emptyList(), emptyList(), initializeWorkbook = true)
        }
        assertEquals("SHEETS_EXTRA_SHEET_CONTENT|Hoja 2", result.exceptionOrNull()?.message)
        assertTrue(batches.isEmpty())
    }

    @Test fun `empty extra default sheet with a chart aborts before any delete`() = runTest {
        prepareTwoDefaultSheets(secondHasChart = true)
        val result = runCatching {
            SheetsWorkbookEngine(api, "book", conversion).write(emptyList(), emptyList(), emptyList(), initializeWorkbook = true)
        }
        assertEquals("SHEETS_EXTRA_SHEET_CONTENT|Hoja 2", result.exceptionOrNull()?.message)
        assertTrue(batches.isEmpty())
    }

    @Test fun `extra default sheet with a note aborts before any delete`() = runTest {
        prepareTwoDefaultSheets(secondHasNote = true)
        val result = runCatching {
            SheetsWorkbookEngine(api, "book", conversion).write(emptyList(), emptyList(), emptyList(), initializeWorkbook = true)
        }
        assertEquals("SHEETS_EXTRA_SHEET_CONTENT|Hoja 2", result.exceptionOrNull()?.message)
        assertTrue(batches.isEmpty())
    }

    @Test fun `extra default sheet with a comment aborts before any delete`() = runTest {
        prepareTwoDefaultSheets(secondHasComment = true)
        val result = runCatching {
            SheetsWorkbookEngine(api, "book", conversion).write(emptyList(), emptyList(), emptyList(), initializeWorkbook = true)
        }
        assertEquals("SHEETS_EXTRA_SHEET_CONTENT|Hoja 2", result.exceptionOrNull()?.message)
        assertTrue(batches.isEmpty())
    }

    @Test fun `extra default sheet with an embedded image aborts before any delete`() = runTest {
        prepareTwoDefaultSheets(secondHasImage = true)
        val result = runCatching {
            SheetsWorkbookEngine(api, "book", conversion).write(emptyList(), emptyList(), emptyList(), initializeWorkbook = true)
        }
        assertEquals("SHEETS_EXTRA_SHEET_CONTENT|Hoja 2", result.exceptionOrNull()?.message)
        assertTrue(batches.isEmpty())
    }

    @Test fun `personal third sheet with data is never deleted`() = runTest {
        prepareTwoDefaultSheets(thirdValues = listOf(listOf("personal value")))
        val result = runCatching {
            SheetsWorkbookEngine(api, "book", conversion).write(emptyList(), emptyList(), emptyList(), initializeWorkbook = true)
        }
        assertEquals("SHEETS_EXTRA_SHEET_CONTENT|Hoja 3", result.exceptionOrNull()?.message)
        assertTrue(batches.isEmpty())
    }

    @Test fun `initial single empty sheet is reused and renamed once`() = runTest {
        val empty = Sheet().setProperties(SheetProperties().setSheetId(0).setTitle("Sheet1")
            .setGridProperties(GridProperties().setRowCount(1000).setColumnCount(30)))
        every { api.spreadsheets().get("book").setIncludeGridData(false).execute() } returns Spreadsheet().setSheets(listOf(empty))
        every { api.spreadsheets().get("book").setIncludeGridData(true).setRanges(any()).execute() } returns
            Spreadsheet().setSheets(listOf(empty))
        every { api.spreadsheets().values().get("book", "'Sheet1'").execute() } returns ValueRange().setValues(emptyList())
        every {
            api.spreadsheets().values().batchGet("book").setRanges(any()).setValueRenderOption("UNFORMATTED_VALUE")
                .setDateTimeRenderOption("SERIAL_NUMBER").execute()
        } returns BatchGetValuesResponse().setValueRanges(emptyList())
        every { api.spreadsheets().batchUpdate("book", capture(batches)).execute() } returns BatchUpdateSpreadsheetResponse()
        SheetsWorkbookEngine(api,"book",conversion).write(emptyList(),emptyList(),emptyList(),initializeWorkbook=true)
        val requests = batches.flatMap { it.requests }
        assertEquals(1, requests.count { it.updateSheetProperties?.properties?.title == descriptor.recibidasTitle })
        val added = requests.mapNotNull { it.addSheet?.properties?.title }
        assertTrue(added.containsAll(listOf(descriptor.ingresosTitle, descriptor.productosTitle, "Impuestos", descriptor.resumenTitle, "Análisis personal")))
        assertTrue(added.none { it == "Sheet1" })
    }

    @Test fun `legacy sheets without keys are tagged only after their headers match`() = runTest {
        val taxHeaders = managedSheetDefinitions(SheetsSchema.LocaleCode.ES)[3].headers
        prepare(rows = listOf(descriptor.recibidasHeaders), incomes = listOf(descriptor.ingresosHeaders),
            products = listOf(descriptor.productosHeaders), taxes = listOf(taxHeaders), tagSheets = false)
        val invoice = Invoice(id=1,documentUuid="legacy-uuid",tipo=InvoiceType.GASTO,fecha=1_700_000_000_000,
            proveedor="Store",total=12.1,moneda="EUR",ivaPercent=null)
        SheetsWorkbookEngine(api,"book",conversion).write(listOf(invoice),emptyList(),emptyList())
        val requests = batches.flatMap { it.requests }
        assertEquals(6, requests.count { it.createDeveloperMetadata?.developerMetadata?.metadataKey == SheetMetadata.KEY })
        assertTrue(requests.none { it.addSheet != null })
        assertTrue(requests.any { it.createDeveloperMetadata?.developerMetadata?.metadataKey == "finaiFinancialCommit" })
        assertTrue(requestedRanges.flatten().any { it.endsWith("!1:1") })
    }

    @Test fun `retry after a failed earlier batch does not duplicate rows with personal columns`() = runTest {
        val personalHeaders = descriptor.recibidasHeaders.toMutableList().apply { add(1, "Personal note") }
        val taxHeaders = managedSheetDefinitions(SheetsSchema.LocaleCode.ES)[3].headers
        val state = FakeSheetState(mapOf(
            0 to personalHeaders,
            1 to descriptor.ingresosHeaders,
            2 to descriptor.productosHeaders,
            3 to taxHeaders
        ))
        val sheets = metadataSheets()
        every { api.spreadsheets().get("book").setIncludeGridData(false).execute() } returns Spreadsheet().setSheets(sheets)
        every {
            api.spreadsheets().values().batchGet("book").setRanges(any()).setValueRenderOption("UNFORMATTED_VALUE")
                .setDateTimeRenderOption("SERIAL_NUMBER").execute()
        } answers {
            BatchGetValuesResponse().setValueRanges(listOf(0, 1, 2, 3).map { ValueRange().setValues(state.values(it)) })
        }
        var phase = 1
        val batchLog = mutableListOf<BatchUpdateSpreadsheetRequest>()
        every { api.spreadsheets().batchUpdate("book", capture(batchLog)).execute() } answers {
            val batch = batchLog.last()
            if (phase == 1) {
                state.apply(batch)
                if (state.uuidSet(0, personalHeaders.indexOf("UUID")).isNotEmpty()) {
                    phase = 2
                    throw java.net.SocketTimeoutException("previous batch failed")
                }
            } else {
                state.apply(batch)
            }
            BatchUpdateSpreadsheetResponse()
        }
        val invoices = (1..2_000).map { index ->
            Invoice(id=index.toLong(),documentUuid="uuid-$index",tipo=InvoiceType.GASTO,
                fecha=1_700_000_000_000L + index,proveedor="Provider $index",total=12.1,moneda="EUR",
                baseImponible=10.0,cuotaIva=2.1,ivaPercent=21.0)
        }
        val uuidColumn = personalHeaders.indexOf("UUID")
        val firstRun = runCatching {
            SheetsWorkbookEngine(api,"book",conversion).write(invoices,emptyList(),emptyList(),full=true)
        }
        assertTrue(firstRun.isFailure)
        assertTrue("first two batches must have applied some rows: ${firstRun.exceptionOrNull()}", state.uuidSet(0, uuidColumn).isNotEmpty())
        SheetsWorkbookEngine(api,"book",conversion).write(invoices,emptyList(),emptyList(),full=true)
        val expected = (1..2_000).map { "uuid-$it" }.toSet()
        assertEquals(expected, state.uuidSet(0, uuidColumn))
        assertEquals(2_000, state.values(0).drop(1).count { it.getOrNull(uuidColumn)?.toString()?.startsWith("uuid-") == true })
    }

    @Test fun `lost financial commit response is checked using its atomic marker`() = runTest {
        prepare()
        val source = api.spreadsheets().get("book").setIncludeGridData(false).execute()
        var applied = false
        every { api.spreadsheets().get("book").setIncludeGridData(false).execute() } answers {
            if (applied) Spreadsheet().setSheets(source.sheets).setProperties(source.properties)
                .setDeveloperMetadata(listOf(batches.last().requests.single { it.createDeveloperMetadata != null }.createDeveloperMetadata.developerMetadata)) else source
        }
        every { api.spreadsheets().batchUpdate("book",capture(batches)).execute() } answers {
            applied = true
            throw java.net.SocketTimeoutException("lost acknowledgement")
        }
        SheetsWorkbookEngine(api,"book",conversion).write(emptyList(),emptyList(),emptyList())
        assertEquals(1,batches.size)
    }

    @Test fun `incremental expense batch keeps full income and prior expenses in Trimestres and Notas`() = runTest {
        val madrid = java.util.TimeZone.getTimeZone("Europe/Madrid")
        val q4Date = java.util.Calendar.getInstance(madrid).apply { clear(); set(2026, 11, 6, 12, 0, 0) }.timeInMillis
        val income = Income(
            id = 1, documentUuid = "uuid-inc-1", fecha = q4Date, concepto = "Consultoria_E2E",
            monto = 1_060.0, moneda = "EUR", irpfPercent = 15.0,
            activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
            taxes = listOf(
                DocumentTax("IVA", 21.0, 1_000.0, 210.0, TaxTreatment.TAXABLE, TaxEffect.CHARGE),
                DocumentTax("IRPF", 15.0, 1_000.0, 150.0, TaxTreatment.TAXABLE, TaxEffect.WITHHOLDING)
            ),
            evidence = DocumentEvidence(ScannedDocument(taxBase = 1_000.0, vatAmount = 210.0))
        )
        val repsol = Invoice(
            id = 2, documentUuid = "uuid-exp-1", numeroFactura = "F-2026-001", fecha = q4Date,
            proveedor = "Repsol_E2E", tipo = InvoiceType.GASTO, moneda = "EUR",
            total = 121.0, baseImponible = 100.0, cuotaIva = 21.0, ivaPercent = 21.0,
            activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
            vatDeductible = VatDeductible.YES, vatDeductiblePct = 50,
            documentKind = InvoiceDocumentKind.COMPLETA
        )
        val cafe = Invoice(
            id = 3, documentUuid = "uuid-exp-2", fecha = q4Date,
            proveedor = "Cafe_Ticket_E2E", tipo = InvoiceType.GASTO, moneda = "EUR",
            total = 24.2, baseImponible = 20.0, cuotaIva = 4.2, ivaPercent = 21.0,
            activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
            vatDeductible = VatDeductible.NO,
            documentKind = InvoiceDocumentKind.TICKET
        )
        val setup = SpanishFiscalSetup(
            country = "ES", territory = FiscalTerritory.COMUN, indirectTerritory = FiscalTerritory.COMUN,
            contributorType = FiscalContributorType.AUTONOMO_PF, activity = FiscalActivityType.PROFESIONAL,
            irpfRegime = IrpfRegime.ED_SIMPLIFICADA, vatRegime = VatRegime.GENERAL, year = 2026, confirmedAt = 1L
        )
        val sheets = listOf(
            descriptor.recibidasTitle to SheetMetadata.EXPENSES,
            descriptor.ingresosTitle to SheetMetadata.INCOMES,
            descriptor.productosTitle to SheetMetadata.PRODUCTS,
            "Impuestos" to SheetMetadata.TAXES,
            "Trimestres" to SheetMetadata.TRIMESTRES,
            "Notas" to SheetMetadata.NOTAS,
            descriptor.resumenTitle to SheetMetadata.SUMMARY,
            "Análisis personal" to SheetMetadata.PERSONAL
        ).mapIndexed { index, (title, key) ->
            Sheet().setProperties(SheetProperties().setSheetId(index).setTitle(title)
                .setGridProperties(GridProperties().setRowCount(1000).setColumnCount(36)))
                .setDeveloperMetadata(listOf(DeveloperMetadata().setMetadataKey(SheetMetadata.KEY)
                    .setMetadataValue(key).setVisibility("DOCUMENT")))
        }
        every { api.spreadsheets().get("book").setIncludeGridData(false).execute() } returns Spreadsheet().setSheets(sheets)
        every {
            api.spreadsheets().values().batchGet("book").setRanges(any()).setValueRenderOption("UNFORMATTED_VALUE")
                .setDateTimeRenderOption("SERIAL_NUMBER").execute()
        } returns BatchGetValuesResponse().setValueRanges(List(6) { ValueRange().setValues(emptyList()) })
        every { api.spreadsheets().batchUpdate("book", capture(batches)).execute() } returns BatchUpdateSpreadsheetResponse()

        // Sync 2 incremental: solo vienen Repsol + Cafe en dirty y incomes=[], pero summary tiene todo el libro.
        val state = FakeSheetState(emptyMap())
        val allInvoices = listOf(repsol, cafe)
        val allIncomes = listOf(income)
        SheetsWorkbookEngine(api, "book", conversion, SheetsFiscalProfile.ES_AUTONOMO, setup = setup, now = { q4Date })
            .write(
                invoices = allInvoices, incomes = emptyList(), products = emptyList(),
                summaryInvoices = allInvoices, summaryIncomes = allIncomes
            )
        batches.forEach { state.apply(it) }

        val trimestresRows = state.values(4)
        fun trimValue(block: String, concept: String): Any? =
            trimestresRows.firstOrNull { it.getOrNull(0) == block && it.getOrNull(1) == concept }?.getOrNull(2)
        val expected = SpanishFiscalEngine.calculate(2026, 4, allInvoices, allIncomes, setup = setup)
        assertEquals(210.0, trimValue("303", "IVA devengado (27)"))
        assertEquals(10.5, trimValue("303", "IVA deducible (45)"))
        assertEquals(199.5, trimValue("303", "Resultado del régimen general (46)"))
        assertEquals(1000.0, trimValue("130", "01 Ingresos de actividad"))
        assertEquals(expected.v130.expenses02.toDouble(), trimValue("130", "02 Gastos deducibles"))
        assertEquals(150.0, trimValue("130", "06 Retenciones"))
        assertTrue(state.values(5).any { it.getOrNull(0) == "Periodo" && it.getOrNull(1) == "T4 2026 · año 2026" })

        // Sync 3: borrado incremental de Repsol manteniendo Consultoria + Cafe en el libro.
        batches.clear()
        val afterDelete = FakeSheetState(emptyMap())
        SheetsWorkbookEngine(api, "book", conversion, SheetsFiscalProfile.ES_AUTONOMO, setup = setup, now = { q4Date })
            .write(
                invoices = emptyList(), incomes = emptyList(), products = emptyList(),
                deletions = setOf(SheetsDocumentKey(RemoteSyncTarget.EXPENSE_SHEETS, repsol.documentUuid)),
                summaryInvoices = listOf(cafe), summaryIncomes = allIncomes
            )
        batches.forEach { afterDelete.apply(it) }
        val trimAfterDelete = afterDelete.values(4)
        fun trimAfter(block: String, concept: String): Any? =
            trimAfterDelete.firstOrNull { it.getOrNull(0) == block && it.getOrNull(1) == concept }?.getOrNull(2)
        assertEquals(210.0, trimAfter("303", "IVA devengado (27)"))
        assertEquals(0.0, trimAfter("303", "IVA deducible (45)"))
        assertEquals(210.0, trimAfter("303", "Resultado del régimen general (46)"))
        assertEquals(1000.0, trimAfter("130", "01 Ingresos de actividad"))
    }
}

private class FakeSheetState(headers: Map<Int, List<Any>>) {
    private val cells = mutableMapOf<Int, MutableMap<Int, MutableMap<Int, Any>>>()

    init {
        headers.forEach { (sheet, row) ->
            row.forEachIndexed { column, value -> put(sheet, 0, column, value) }
        }
    }

    fun apply(batch: BatchUpdateSpreadsheetRequest) {
        batch.requests.orEmpty().forEach { request ->
            val update = request.updateCells ?: return@forEach
            val start = update.start ?: return@forEach
            update.rows.orEmpty().forEachIndexed { rowOffset, row ->
                val cellsInRow: List<CellData> = row.getValues().orEmpty()
                cellsInRow.forEachIndexed { columnOffset, cell ->
                    val value = cell.userEnteredValue
                    put(start.sheetId, start.rowIndex + rowOffset, start.columnIndex + columnOffset, when {
                        value?.stringValue != null -> value.stringValue
                        value?.numberValue != null -> value.numberValue
                        value?.boolValue != null -> value.boolValue
                        value?.formulaValue != null -> value.formulaValue
                        else -> ""
                    })
                }
            }
        }
    }

    fun values(sheet: Int): List<List<Any>> {
        val rows = cells[sheet].orEmpty()
        if (rows.isEmpty()) return emptyList()
        val maxRow = rows.keys.max()
        return (0..maxRow).map { row ->
            val rowCells = rows[row].orEmpty()
            val maxColumn = rowCells.keys.maxOrNull() ?: -1
            (0..maxColumn).map { column -> rowCells[column] ?: "" }
        }
    }

    fun uuidSet(sheet: Int, keyColumn: Int = 0): Set<String> = values(sheet).drop(1)
        .mapNotNull { it.getOrNull(keyColumn)?.toString()?.takeIf { value -> value.startsWith("uuid-") } }
        .toSet()

    private fun put(sheet: Int, row: Int, column: Int, value: Any) {
        cells.getOrPut(sheet) { mutableMapOf() }.getOrPut(row) { mutableMapOf() }[column] = value
    }
}
