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
    private fun prepare(rows: List<List<Any>> = emptyList(), incomes: List<List<Any>> = emptyList(),
        products: List<List<Any>> = emptyList(), taxes: List<List<Any>> = emptyList(),
        expenseTitle: String = descriptor.recibidasTitle, tagSheets: Boolean = true) {
        val sheets = listOf(
            expenseTitle to SheetMetadata.EXPENSES,
            descriptor.ingresosTitle to SheetMetadata.INCOMES,
            descriptor.productosTitle to SheetMetadata.PRODUCTS,
            "Impuestos" to SheetMetadata.TAXES,
            descriptor.resumenTitle to SheetMetadata.SUMMARY,
            "Análisis personal" to SheetMetadata.PERSONAL
        ).mapIndexed { index, (title, key) ->
            Sheet().setProperties(SheetProperties().setSheetId(index).setTitle(title).setGridProperties(GridProperties().setRowCount(1000).setColumnCount(26)))
                .setDeveloperMetadata(if (tagSheets) listOf(DeveloperMetadata().setMetadataKey(SheetMetadata.KEY).setMetadataValue(key).setVisibility("DOCUMENT")) else emptyList())
                .setBasicFilter(BasicFilter().setRange(GridRange().setSheetId(index)).setCriteria(mapOf("1" to FilterCriteria().setHiddenValues(listOf("private filter")))))
        }
        every { api.spreadsheets().get("book").setIncludeGridData(false).execute() } returns Spreadsheet().setSheets(sheets)
        every { api.spreadsheets().values().batchGet("book").setRanges(any()).setValueRenderOption("UNFORMATTED_VALUE").setDateTimeRenderOption("SERIAL_NUMBER").execute() } returns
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
        val updates = batches.flatMap { it.requests }.mapNotNull { it.updateCells }
        assertEquals(4_002,updates.count { it.start.sheetId == 0 }) // two contiguous runs per row because of the personal column
        assertEquals(2_001,updates.count { it.start.sheetId == 2 })
        assertEquals(2_001,updates.count { it.start.sheetId == 3 })
        assertTrue(updates.filter { it.start.sheetId == 0 }.map { it.start.rowIndex }.distinct().size == 2_001)
        assertTrue(batches.last().requests.any { it.createDeveloperMetadata != null })
        assertTrue(batches.dropLast(1).none { batch -> batch.requests.any { it.createDeveloperMetadata != null } })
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
}
