package com.gastos.feature.backup

import org.junit.Assert.*
import org.junit.Test

class SheetsWorkbookPlanTest {
    private val definition = ManagedSheet("Expenses", listOf("UUID", "Amount", "Month"), 0, numberColumns = setOf(1))
    @Test fun `personal columns inserted among managed columns are preserved on update and deletion`() {
        val snapshot = SheetSnapshot(1, "Expenses", listOf(listOf("UUID", "Personal note", "Amount", "Month"), listOf("uuid", "do not touch", 20.0, 9)))
        val update = SheetsWorkbookPlan(definition, snapshot)
        update.upsert(ManagedRecord(listOf("uuid", 25.0, 9)))
        assertTrue(update.finish().none { it.updateCells?.start?.columnIndex == 1 })
        assertEquals(1, update.finish().last().updateCells.start.rowIndex)
        val delete = SheetsWorkbookPlan(definition, snapshot)
        delete.clearWhere { it[0] == "uuid" }
        assertTrue(delete.finish().none { it.deleteDimension != null })
        assertTrue(delete.finish().none { it.updateCells?.start?.columnIndex == 1 })
        assertTrue(delete.finish().filter { it.updateCells?.start?.rowIndex == 1 }.flatMap { it.updateCells.rows.orEmpty() }
            .flatMap { it.getValues() }.all { it.userEnteredValue == null })
    }
    @Test fun `retry after applied timeout finds the same UUID without appending another row`() {
        val snapshot = SheetSnapshot(1, "Expenses", listOf(definition.headers, listOf("uuid",20.0,9)))
        val plan = SheetsWorkbookPlan(definition, snapshot)
        plan.upsert(ManagedRecord(listOf("uuid",20.0,9)))
        assertTrue(plan.finish().all { it.updateCells == null || it.updateCells.start.rowIndex <= 1 })
    }
    @Test fun `recycled numeric identity with different content requires review`() {
        val snapshot = SheetSnapshot(1, "Expenses", listOf(listOf("ID","Amount","Month"), listOf(7,20.0,9)))
        val plan = SheetsWorkbookPlan(definition, snapshot)
        assertTrue(runCatching { plan.upsert(ManagedRecord(listOf("uuid",30.0,9),7,mapOf(1 to 30.0))) }.isFailure)
    }
    @Test fun `matching legacy document receives UUID in place without moving personal data`() {
        val snapshot = SheetSnapshot(1, "Expenses", listOf(listOf("ID","Amount","Month","Note"), listOf(7,20.0,9,"personal")))
        val plan = SheetsWorkbookPlan(definition, snapshot)
        plan.upsert(ManagedRecord(listOf("uuid",20.0,9),7,mapOf(1 to 20.0)))
        assertFalse(plan.hasUnmatchedLegacyRows())
        assertTrue(plan.finish().none { (it.updateCells?.start?.columnIndex ?: 0) >= 3 })
    }
    @Test fun `profile transitions preserve amount columns in Spanish and English`() {
        for (locale in SheetsSchema.LocaleCode.entries) {
            val generic = managedSheetDefinitions(locale)
            val fiscal = managedSheetDefinitions(locale, SheetsFiscalProfile.ES_AUTONOMO)
            for ((sheet, amount) in listOf(0 to 10, 1 to 2)) {
                val upgrade = SheetsWorkbookPlan(fiscal[sheet], SheetSnapshot(sheet, "book", listOf(generic[sheet].headers)))
                assertEquals(amount, upgrade.columns[amount])
                val downgrade = SheetsWorkbookPlan(generic[sheet], SheetSnapshot(sheet, "book", listOf(fiscal[sheet].headers)), true)
                assertEquals(amount, downgrade.columns[amount])
            }
        }
    }

    @Test fun `new columns skip populated trailing columns with no header`() {
        val plan = SheetsWorkbookPlan(definition, SheetSnapshot(1, "Expenses",
            listOf(listOf("UUID", "Amount"), listOf("old", 20.0, "My notes"))))
        assertEquals(listOf(0, 1, 3), plan.columns)
        plan.upsert(ManagedRecord(listOf("old", 25.0, 9)))
        val updates = plan.finish().mapNotNull { it.updateCells }
        assertTrue(updates.none { 2 in it.start.columnIndex until it.start.columnIndex + it.rows.single().getValues().size })
    }

    @Test fun `new columns append after personal columns rather than overwriting them`() {
        val plan = SheetsWorkbookPlan(definition, SheetSnapshot(1,"Expenses",listOf(listOf("UUID","Amount","My formula"))))
        assertEquals(listOf(0,1,3),plan.columns)
    }
    @Test fun `untrusted formula-like text is written as a string`() {
        val plan = SheetsWorkbookPlan(definition, SheetSnapshot(1,"Expenses",emptyList()))
        plan.upsert(ManagedRecord(listOf("=IMPORTXML(\"secret\")",20.0,9)))
        assertTrue(plan.finish().flatMap { it.updateCells?.rows.orEmpty() }.flatMap { it.getValues() }.none { it.userEnteredValue?.formulaValue != null })
    }
    @Test fun `duplicate incoming UUID is rejected before a second row can be appended`() {
        val plan = SheetsWorkbookPlan(definition, SheetSnapshot(1, "Expenses", listOf(definition.headers)))
        plan.upsert(ManagedRecord(listOf("uuid", 20, 9)))
        val duplicate = runCatching { plan.upsert(ManagedRecord(listOf("uuid", 25, 9))) }
        assertEquals("SHEETS_DUPLICATE_UUID", duplicate.exceptionOrNull()?.message)
    }

    @Test fun `duplicate identity or ambiguous headers are not merged`() {
        val duplicate = SheetsWorkbookPlan(definition, SheetSnapshot(1,"Expenses", listOf(definition.headers,listOf("uuid",20,9),listOf("uuid",20,9))))
        assertTrue(runCatching { duplicate.upsert(ManagedRecord(listOf("uuid",20,9))) }.isFailure)
        assertTrue(runCatching { SheetsWorkbookPlan(definition,SheetSnapshot(1,"Expenses",listOf(listOf("UUID","UUID","Amount","Month")))) }.isFailure)
    }

    @Test fun `canonical header wins over a personal legacy alias`() {
        val income = ManagedSheet("Ingresos", listOf("Importe cobrado", "UUID"), 1, strictAliasMatch = true)
        val plan = SheetsWorkbookPlan(income,
            SheetSnapshot(1, "Ingresos", listOf(listOf("Importe", "Importe cobrado", "UUID"))))
        assertEquals(listOf(1, 2), plan.columns)
        val expense = ManagedSheet("Recibidas", listOf("Total del documento (a pagar)", "UUID"), 1, strictAliasMatch = true)
        val totalPlan = SheetsWorkbookPlan(expense,
            SheetSnapshot(1, "Recibidas", listOf(listOf("Total antes de retención", "Total del documento (a pagar)", "UUID"))))
        assertEquals(listOf(1, 2), totalPlan.columns)
    }

    @Test fun `complete fiscal set does not override a managed generic exact header`() {
        val headers = SheetsSchema.ingresosHeaders(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.GENERIC)
            .toMutableList().apply {
                addAll(SheetsSchema.ingresosHeaders(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.ES_AUTONOMO).drop(28).take(5))
                add("Importe cobrado")
            }
        val generic = managedSheetDefinitions(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.GENERIC)[1]
        val plan = SheetsWorkbookPlan(generic, SheetSnapshot(1, "Ingresos", listOf(headers), columnCount = 50))
        assertEquals(2, plan.columns[2])
        assertTrue(plan.finish().mapNotNull { it.updateCells }
            .none { it.start.rowIndex == 0 && it.start.columnIndex == headers.lastIndex })
    }

    @Test fun `generic plan with prefer and two exact managed headers is rejected`() {
        val headers = SheetsSchema.ingresosHeaders(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.GENERIC)
            .toMutableList().apply { add("Importe") }
        val generic = managedSheetDefinitions(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.GENERIC)[1]
        assertTrue(runCatching {
            SheetsWorkbookPlan(generic, SheetSnapshot(1, "Ingresos", listOf(headers), columnCount = 40),
                preferFiscalAliases = true)
        }.isFailure)
    }

    @Test fun `two aliases without a canonical header are rejected`() {
        val expense = ManagedSheet("Recibidas", listOf("Total del documento (a pagar)", "UUID"), 1,
            strictAliasMatch = true)
        assertTrue(runCatching {
            SheetsWorkbookPlan(expense, SheetSnapshot(1, "Recibidas",
                listOf(listOf("Total del documento", "Total antes de retención", "UUID"))))
        }.isFailure)
    }
    @Test fun `two managed canonical headers are still rejected`() {
        val income = ManagedSheet("Ingresos", listOf("Importe cobrado", "UUID"), 1, strictAliasMatch = true)
        assertTrue(runCatching {
            SheetsWorkbookPlan(income,
                SheetSnapshot(1, "Ingresos", listOf(listOf("Importe cobrado", "Importe cobrado", "UUID"))))
        }.isFailure)
    }

    @Test fun `generic plan ignores fiscal aliases and keeps syncing`() {
        val income = ManagedSheet("Ingresos", listOf("Importe", "UUID"), 1)
        val plan = SheetsWorkbookPlan(income,
            SheetSnapshot(1, "Ingresos", listOf(listOf("Importe", "Importe cobrado", "UUID"))))
        assertEquals(listOf(0, 2), plan.columns)
        val expense = ManagedSheet("Recibidas", listOf("Total del documento", "UUID"), 1)
        val totalPlan = SheetsWorkbookPlan(expense,
            SheetSnapshot(1, "Recibidas", listOf(listOf("Total del documento", "Total antes de retención", "UUID"))))
        assertEquals(listOf(0, 2), totalPlan.columns)
    }

    @Test fun `generic plan reuses a fiscal header without adding a duplicate`() {
        val fiscalHeaders = SheetsSchema.ingresosHeaders(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.ES_AUTONOMO)
        val generic = managedSheetDefinitions(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.GENERIC)[1]
        val plan = SheetsWorkbookPlan(generic, SheetSnapshot(1, "Ingresos", listOf(fiscalHeaders), columnCount = 40))
        assertEquals(2, plan.columns[2])
        assertEquals(generic.headers.size, plan.columns.size)
        assertTrue(plan.finish().none { it.appendDimension?.dimension == "COLUMNS" })
    }

    @Test fun `generic plan prefers the managed fiscal header over a personal Importe`() {
        val headers = SheetsSchema.ingresosHeaders(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.ES_AUTONOMO)
            .toMutableList().apply { add("Importe") }
        val generic = managedSheetDefinitions(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.GENERIC)[1]
        val plan = SheetsWorkbookPlan(generic, SheetSnapshot(1, "Ingresos", listOf(headers), columnCount = 40),
            preferFiscalAliases = true)
        assertEquals(2, plan.columns[2])
        assertTrue(plan.finish().mapNotNull { it.updateCells }
            .none { it.start.rowIndex == 0 && it.start.columnIndex == headers.lastIndex })
    }

    @Test fun `generic plan keeps the managed Importe when personal fiscal columns exist`() {
        val headers = SheetsSchema.ingresosHeaders(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.GENERIC)
            .toMutableList().apply { addAll(listOf("Base imponible", "IVA %", "Importe cobrado")) }
        val generic = managedSheetDefinitions(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.GENERIC)[1]
        val plan = SheetsWorkbookPlan(generic, SheetSnapshot(1, "Ingresos", listOf(headers), columnCount = 40))
        assertEquals(2, plan.columns[2])
        val touched = plan.finish().mapNotNull { it.updateCells }.filter { it.start.rowIndex == 0 }
            .map { it.start.columnIndex }
        assertTrue(touched.none { it >= headers.size - 3 })
    }

    @Test fun `downgrade prefers the fiscal total over a personal old alias`() {
        val headers = SheetsSchema.recibidasHeaders(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.ES_AUTONOMO)
            .toMutableList().apply { add("Total antes de retención") }
        val generic = managedSheetDefinitions(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.GENERIC)[0]
        val plan = SheetsWorkbookPlan(generic, SheetSnapshot(1, "Recibidas", listOf(headers), columnCount = 40),
            preferFiscalAliases = true)
        assertEquals(10, plan.columns[10])
        assertTrue(plan.finish().mapNotNull { it.updateCells }
            .none { it.start.rowIndex == 0 && it.start.columnIndex == headers.lastIndex })
    }

    @Test fun `downgrade reuses the fiscal Importe in an expense sheet`() {
        val headers = SheetsSchema.recibidasHeaders(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.ES_AUTONOMO)
        val generic = managedSheetDefinitions(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.GENERIC)[0]
        val plan = SheetsWorkbookPlan(generic, SheetSnapshot(1, "Recibidas", listOf(headers), columnCount = 40),
            preferFiscalAliases = true)
        assertEquals(10, plan.columns[10])
        assertEquals(generic.headers.size, plan.columns.size)
    }

    @Test fun `ES to GENERIC to ES round trip does not duplicate headers`() {
        val fiscal = managedSheetDefinitions(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.ES_AUTONOMO)[1]
        val generic = managedSheetDefinitions(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.GENERIC)[1]
        val first = SheetsWorkbookPlan(generic, SheetSnapshot(1, "Ingresos", listOf(fiscal.headers), columnCount = 40),
            preferFiscalAliases = true)
        assertEquals(2, first.columns[2])
        val afterGeneric = fiscal.headers.toMutableList()
        first.finish().mapNotNull { it.updateCells }.filter { it.start.rowIndex == 0 }.forEach { update ->
            update.rows.orEmpty().single().getValues().forEachIndexed { offset, cell ->
                val value = cell.userEnteredValue?.stringValue ?: return@forEachIndexed
                afterGeneric[update.start.columnIndex + offset] = value
            }
        }
        assertEquals("Importe", afterGeneric[2])
        assertTrue(first.requests.none { it.appendDimension?.dimension == "COLUMNS" })
        val back = SheetsWorkbookPlan(fiscal, SheetSnapshot(1, "Ingresos", listOf(afterGeneric), columnCount = 40))
        assertEquals(fiscal.headers.size, back.columns.size)
        assertEquals(fiscal.headers.size, back.columns.distinct().size)
        assertEquals(2, back.columns[2])
        assertEquals(10, back.columns[10])
    }
    @Test fun `date money and exchange rate formats follow mapped columns in either language`() {
        for (language in SheetsSchema.LocaleCode.entries) {
            val descriptor = SheetsSchema.descriptor(language)
            val definition = ManagedSheet(descriptor.recibidasTitle,descriptor.recibidasHeaders,14,
                dateColumns=setOf(1),rateColumns=setOf(18),numberColumns=setOf(10),percentColumns=setOf(6))
            val headers = definition.headers.toMutableList().apply { add(1,"Personal") }
            val plan = SheetsWorkbookPlan(definition,SheetSnapshot(1,definition.title,listOf(headers)))
            plan.put(1,1,45000.0)
            plan.put(1,10,100.25)
            plan.put(1,18,0.123456)
            plan.put(1,6,21.25)
            val formats = plan.finish().mapNotNull { it.repeatCell }.filter { it.range.startRowIndex == 1 }
            val date = formats.first { it.range.startColumnIndex == 2 }.cell.userEnteredFormat.numberFormat
            assertEquals("DATE", date.type)
            assertEquals(45000.0, plan.finish().mapNotNull { it.updateCells }
                .first { it.start.rowIndex == 1 && it.start.columnIndex == 2 }
                .rows.single().getValues().single().userEnteredValue.numberValue,0.0)
            assertEquals("#,##0.00", formats.first { it.range.startColumnIndex == 11 }.cell.userEnteredFormat.numberFormat.pattern)
            assertEquals("0.000000", formats.first { it.range.startColumnIndex == 19 }.cell.userEnteredFormat.numberFormat.pattern)
            val percentage = formats.first { it.range.startColumnIndex == 7 }.cell.userEnteredFormat.numberFormat
            assertEquals("0.00\" %\"", percentage.pattern)
            assertEquals("NUMBER", percentage.type)
            assertEquals(21.25, plan.finish().mapNotNull { it.updateCells }
                .first { it.start.rowIndex == 1 && it.start.columnIndex == 7 }
                .rows.single().getValues().single().userEnteredValue.numberValue,0.0)
        }
    }

    @Test fun `values are grouped per contiguous row run and never into a personal column`() {
        val definition = ManagedSheet("Expenses", listOf("UUID", "Amount", "Month"), 0, numberColumns = setOf(1))
        val snapshot = SheetSnapshot(1, "Expenses", listOf(listOf("UUID", "Personal note", "Amount", "Month")))
        val plan = SheetsWorkbookPlan(definition, snapshot)
        plan.upsert(ManagedRecord(listOf("uuid", 25.0, 9)))
        val row = plan.finish().mapNotNull { it.updateCells }.filter { it.start.rowIndex == 1 }
        assertEquals(listOf(0, 2), row.map { it.start.columnIndex })
        assertEquals(1, row[0].rows.single().getValues().size)
        assertEquals(2, row[1].rows.single().getValues().size)
        assertTrue(plan.finish().none { it.updateCells?.start?.columnIndex == 1 })
    }

    @Test fun `number formats are applied once per column and not once per cell`() {
        val definition = ManagedSheet("Formats", listOf("UUID", "Date", "Amount", "Percent"), 0,
            dateColumns = setOf(1), numberColumns = setOf(2), percentColumns = setOf(3))
        val plan = SheetsWorkbookPlan(definition, SheetSnapshot(1, "Formats", listOf(definition.headers)))
        repeat(10) { index -> plan.upsert(ManagedRecord(listOf("uuid-$index", 45000.0 + index, index.toDouble(), 21.0))) }
        val finished = plan.finish()
        val formats = finished.mapNotNull { it.repeatCell }.filter { it.range.startRowIndex == 1 }
            .filter { it.cell.userEnteredFormat.numberFormat != null }
        assertEquals(3, formats.size)
        assertTrue(formats.all { it.range.endRowIndex!! > it.range.startRowIndex!! })
        assertTrue(finished.mapNotNull { it.updateCells }.flatMap { it.rows }.flatMap { it.getValues() }
            .all { it.userEnteredFormat == null })
    }

    @Test fun `rows deleted in the same sync are reused before the sheet grows`() {
        val rows = mutableListOf<List<Any>>(definition.headers)
        (1..100).forEach { index -> rows += listOf("old-$index", index.toDouble(), 1) }
        val plan = SheetsWorkbookPlan(definition, SheetSnapshot(1, "Expenses", rows, rowCount = 1000))
        val deleted = (51..100).map { "old-$it" }.toSet()
        plan.releaseForReuse { it[0].toString() in deleted }
        (51..100).forEach { index -> plan.upsert(ManagedRecord(listOf("new-$index", index.toDouble(), 1))) }
        val finished = plan.finish()
        assertTrue(finished.none { it.appendDimension?.dimension == "ROWS" })
        val written = finished.mapNotNull { it.updateCells }.map { it.start.rowIndex }.toSet()
        assertTrue(written.containsAll((51..100).toSet()))
        assertTrue(written.none { it > 100 })
    }

    @Test fun `blank holes from an earlier deletion are reused without moving personal columns`() {
        val rows = mutableListOf<List<Any>>(definition.headers)
        (1..50).forEach { index -> rows += listOf("old-$index", index.toDouble(), 1) }
        (51..100).forEach { _ -> rows.add(emptyList()) }
        val plan = SheetsWorkbookPlan(definition, SheetSnapshot(1, "Expenses", rows, rowCount = 1000))
        (1..50).forEach { index -> plan.upsert(ManagedRecord(listOf("new-$index", index.toDouble(), 1))) }
        val finished = plan.finish()
        assertTrue(finished.none { it.appendDimension?.dimension == "ROWS" })
        assertEquals((51..100).toSet(), finished.mapNotNull { it.updateCells }.map { it.start.rowIndex }.filter { it > 50 }.toSet())
    }

    @Test fun `a deleted row with personal data is never recycled`() {
        val definitionWithPersonal = ManagedSheet("Expenses", listOf("UUID", "Amount", "Month"), 0, numberColumns = setOf(1))
        val rows = mutableListOf<List<Any>>(listOf("UUID", "Personal note", "Amount", "Month"))
        (1..100).forEach { index -> rows += listOf("old-$index", if (index > 50) "keep-$index" else "", index.toDouble(), 1) }
        val plan = SheetsWorkbookPlan(definitionWithPersonal, SheetSnapshot(1, "Expenses", rows, rowCount = 1000))
        val deleted = (51..100).map { "old-$it" }.toSet()
        plan.releaseForReuse { it[0].toString() in deleted }
        (51..100).forEach { index -> plan.upsert(ManagedRecord(listOf("new-$index", index.toDouble(), 1))) }
        val finished = plan.finish()
        val written = finished.mapNotNull { it.updateCells }.map { it.start.rowIndex }.toSet()
        assertTrue(written.containsAll((101..150).toSet()))
        assertTrue(written.none { it in 51..100 })
        assertTrue(finished.mapNotNull { it.updateCells }.none { it.start.columnIndex == 1 })
    }

    @Test fun `two thousand documents produce one value request per row`() {
        val headers = List(28) { "Column $it" }
        val definition = ManagedSheet("Bulk", headers, 0)
        val plan = SheetsWorkbookPlan(definition, SheetSnapshot(1, "Bulk", listOf(headers)))
        repeat(2_000) { index ->
            plan.upsert(ManagedRecord(listOf("uuid-$index") + List(27) { index.toDouble() }))
        }
        val updates = plan.finish().mapNotNull { it.updateCells }
        assertEquals(2_001, updates.size)
        assertTrue(updates.all { it.rows.size == 1 })
        assertTrue(updates.any { it.start.rowIndex == 2_000 })
        assertTrue(updates.all { it.start.columnIndex == 0 })
        assertTrue(plan.finish().size < 2_100)
    }

}
