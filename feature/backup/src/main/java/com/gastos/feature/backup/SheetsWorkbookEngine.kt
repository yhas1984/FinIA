package com.gastos.feature.backup

import com.gastos.domain.model.*
import com.google.api.client.json.gson.GsonFactory
import com.google.api.services.sheets.v4.Sheets
import com.google.api.services.sheets.v4.model.*
import kotlinx.coroutines.runInterruptible

/** A document and its dependent rows are committed in the same atomic Sheets request. */
internal class SheetsWorkbookEngine(private val sheets: Sheets, private val id: String,
    private val conversion: SheetsSchema.ConversionSnapshot,
    private val profile: SheetsFiscalProfile = SheetsFiscalProfile.GENERIC,
    private val previousProfile: SheetsFiscalProfile? = null,
    private val manualInputs: FiscalManualInputs? = null,
    private val setup: SpanishFiscalSetup? = null,
    private val beforeCommit: suspend () -> Unit = {}) {
    private val descriptor: SheetsSchema.Descriptor = SheetsSchema.descriptor(conversion.locale)
    private val spanish: Boolean = conversion.locale == SheetsSchema.LocaleCode.ES
    private val taxTitle: String = if (spanish) "Impuestos" else "Taxes"
    private val personalTitle: String = if (spanish) "Análisis personal" else "Personal analysis"
    private val definitions = managedSheetDefinitions(conversion.locale, profile)
    private val preferFiscalAliases = profile == SheetsFiscalProfile.GENERIC &&
        previousProfile == SheetsFiscalProfile.ES_AUTONOMO

    suspend fun write(invoices: List<Invoice>, incomes: List<Income>, products: List<Product>, full: Boolean = false,
        initializeFilters: Boolean = false, deletions: Set<SheetsDocumentKey> = emptySet(), initializeWorkbook: Boolean = false) {
        val metadata: Spreadsheet = runInterruptible { sheets.spreadsheets().get(id).setIncludeGridData(false).execute() }
        val requests: MutableList<Request> = SheetsProfileTransition.requests(metadata, previousProfile, profile).toMutableList()
        val defaultSheetTitle = Regex("^(Hoja|Sheet)\\s*\\d+$", RegexOption.IGNORE_CASE)
        val untouchedDefaults: List<Sheet> = if (initializeWorkbook) {
            metadata.sheets.filter { sheet ->
                SheetMetadata.keyOf(metadata, sheet).isNullOrBlank() &&
                    defaultSheetTitle.matches(sheet.properties.title)
            }
        } else emptyList()
        val reusableDefault: Sheet? = untouchedDefaults.minByOrNull { it.properties.sheetId }
        val initializingExpenseSheet: Boolean = initializeWorkbook && reusableDefault != null
        if (reusableDefault != null) {
            val properties = reusableDefault.properties
            val extras = untouchedDefaults.filter { it.properties.sheetId != properties.sheetId }
            // Never delete a tab with values, charts or notes. A lost default tab is easier to
            // recover than silently losing user content; fail with the identity review code.
            check(!sheetHasContent(id, reusableDefault)) { extraSheetError(reusableDefault) }
            extras.forEach { extra -> check(!sheetHasContent(id, extra)) { extraSheetError(extra) } }
            extras.forEach { extra ->
                requests += Request().setDeleteSheet(DeleteSheetRequest().setSheetId(extra.properties.sheetId))
            }
            // Drive may create more than one empty default tab. Keep one, delete the rest.
            requests += Request().setUpdateSheetProperties(UpdateSheetPropertiesRequest()
                .setProperties(SheetProperties().setSheetId(properties.sheetId).setTitle(descriptor.recibidasTitle)).setFields("title"))
            properties.title = descriptor.recibidasTitle
            // Keep the extra sheets in the metadata until identity resolution so new sheet IDs
            // stay above the original maximum; they are deleted in the same atomic batch.
        }
        val slots: List<SheetSlot> = definitions.map { definition ->
            SheetSlot(definition.key, definition.title, definition.headers,
                legacyHeaderSets = definition.legacyHeaderSets)
        } + listOf(
            SheetSlot(SheetMetadata.SUMMARY, descriptor.resumenTitle, expectedFirstCell = descriptor.summaryTitle),
            SheetSlot(SheetMetadata.PERSONAL, personalTitle, expectedFirstCell = personalTitle)
        )
        val candidateTitles: List<String> = slots.mapNotNull { slot ->
            if (initializingExpenseSheet && slot.key == SheetMetadata.EXPENSES) null
            else if (SheetMetadata.keyed(metadata, slot.key) != null) null
            else SheetMetadata.titleCandidate(metadata, slot.expectedTitle)?.properties?.title
        }.distinct()
        val candidateHeaders: Map<Int, List<Any>> = if (candidateTitles.isEmpty()) emptyMap() else runInterruptible {
            val result = sheets.spreadsheets().values().batchGet(id)
                .setRanges(candidateTitles.map { "'${it.replace("'", "''")}'!1:1" })
                .setValueRenderOption("UNFORMATTED_VALUE").setDateTimeRenderOption("SERIAL_NUMBER").execute()
            candidateTitles.mapIndexedNotNull { index, title ->
                val candidate = SheetMetadata.titleCandidate(metadata, title) ?: return@mapIndexedNotNull null
                val row = result.valueRanges.orEmpty().getOrNull(index)?.getValues().orEmpty().firstOrNull().orEmpty()
                candidate.properties.sheetId to row
            }.toMap()
        }
        val identity = SheetIdentityPlan.resolve(
            metadata,
            slots,
            candidateHeaders,
            allowEmptyHeaders = if (initializingExpenseSheet) setOf(SheetMetadata.EXPENSES) else emptySet()
        )
        requests += identity.requests
        val resolved: Map<String, SheetProperties> = identity.sheets
        val existingDefinitions: List<ManagedSheet> = definitions.filter { definition ->
            val properties = resolved.getValue(definition.key)
            metadata.sheets.any { it.properties.sheetId == properties.sheetId } &&
                requests.none { it.updateSheetProperties?.properties?.sheetId == properties.sheetId }
        }
        val valuesById: Map<Int, List<List<Any>>> = if (existingDefinitions.isEmpty()) emptyMap() else runInterruptible {
            val ranges = existingDefinitions.map { definition ->
                "'${resolved.getValue(definition.key).title.replace("'", "''")}'"
            }
            val result = sheets.spreadsheets().values().batchGet(id).setRanges(ranges)
                .setValueRenderOption("UNFORMATTED_VALUE").setDateTimeRenderOption("SERIAL_NUMBER").execute()
            existingDefinitions.mapIndexed { index, definition ->
                resolved.getValue(definition.key).sheetId to result.valueRanges[index].getValues().orEmpty()
            }.toMap()
        }
        val plans: List<SheetsWorkbookPlan> = definitions.map { definition ->
            val properties: SheetProperties = resolved.getValue(definition.key)
            val actualDefinition: ManagedSheet = if (definition.key.isBlank()) definition else definition.copy(title = properties.title)
            SheetsWorkbookPlan(actualDefinition, SheetSnapshot(properties.sheetId, properties.title, valuesById[properties.sheetId].orEmpty(),
                properties.gridProperties.rowCount, properties.gridProperties.columnCount), preferFiscalAliases)
        }
        val expensePlan: SheetsWorkbookPlan = plans[0]
        val incomePlan: SheetsWorkbookPlan = plans[1]
        val productPlan: SheetsWorkbookPlan = plans[2]
        val taxPlan: SheetsWorkbookPlan = plans[3]
        val trimestresPlan: SheetsWorkbookPlan? = plans.firstOrNull { it.definition.key == SheetMetadata.TRIMESTRES }
        val notasPlan: SheetsWorkbookPlan? = plans.firstOrNull { it.definition.key == SheetMetadata.NOTAS }
        val allIncomes: List<Income> = mergeIncomes(invoices, incomes)
        val changedExpenses = invoices.filter { it.tipo == InvoiceType.GASTO }.map { it.documentUuid }.toSet() +
            deletions.filter { it.target == RemoteSyncTarget.EXPENSE_SHEETS }.map { it.uuid }
        val changedIncomes = allIncomes.map { it.documentUuid }.toSet() +
            deletions.filter { it.target == RemoteSyncTarget.INCOME_SHEETS }.map { it.uuid }
        val deletedExpenses: Set<String> = deletions.filter { it.target == RemoteSyncTarget.EXPENSE_SHEETS }.map { it.uuid }.toSet()
        val deletedIncomes: Set<String> = deletions.filter { it.target == RemoteSyncTarget.INCOME_SHEETS }.map { it.uuid }.toSet()
        fun parentColumn(plan: SheetsWorkbookPlan): Int = when (plan) {
            productPlan -> 7
            taxPlan -> 1
            else -> plan.definition.keyIndex
        }
        // Released rows must not be in the same upsert set: a match always wins over the pool.
        // Each plan only recycles rows of its own document kind, so a shared UUID cannot move data.
        if (deletedExpenses.isNotEmpty() || deletedIncomes.isNotEmpty()) {
            for (plan in plans) {
                if (plan === trimestresPlan || plan === notasPlan) continue
                val column = parentColumn(plan)
                plan.releaseForReuse { row ->
                    val key = row.getOrNull(column).toString()
                    when (plan) {
                        expensePlan -> key in deletedExpenses
                        incomePlan -> key in deletedIncomes
                        taxPlan -> when {
                            SheetsSchema.taxKindMatches(row.getOrNull(2).toString(), "EXPENSE", conversion.locale) -> key in deletedExpenses
                            SheetsSchema.taxKindMatches(row.getOrNull(2).toString(), "INCOME", conversion.locale) -> key in deletedIncomes
                            else -> false
                        }
                        productPlan -> (key in deletedExpenses && key !in changedIncomes) ||
                            (key in deletedIncomes && key !in changedExpenses)
                        else -> false
                    }
                }
            }
        }
        fun presentParents(plan: SheetsWorkbookPlan): Set<String> = plan.snapshot.rows.drop(1)
            .mapNotNull { it.getOrNull(plan.columns[plan.definition.keyIndex])?.toString()?.takeIf(String::isNotBlank) }.toSet()
        val remoteExpenses = presentParents(expensePlan)
        val remoteIncomes = presentParents(incomePlan)
        val originalInvoices: Map<Long, Invoice> = invoices.associateBy { it.id }
        invoices.filter { it.tipo == InvoiceType.GASTO }.forEach { invoice ->
            expensePlan.upsert(ManagedRecord(SheetsSchema.expenseRow(invoice, conversion, profile), invoice.id,
                mapOf(0 to SheetsSchema.expenseRow(invoice, conversion, profile)[0], 1 to LegacySheetDate(invoice.fecha), 4 to invoice.proveedor, 16 to invoice.total, 17 to invoice.moneda)))
            taxes(taxPlan, invoice.documentUuid, "EXPENSE", "DOCUMENT", invoice.taxes, invoice.moneda, invoice.fecha)
        }
        allIncomes.forEach { income ->
            incomePlan.upsert(ManagedRecord(SheetsSchema.incomeRow(income, conversion, profile), income.id.takeIf { it > 0 },
                mapOf(1 to LegacySheetDate(income.fecha), 0 to income.concepto, 11 to income.monto, 14 to income.moneda)))
            taxes(taxPlan, income.documentUuid, "INCOME", "DOCUMENT", income.taxes, income.moneda, income.fecha)
        }
        products.forEach { product ->
            val invoice: Invoice? = originalInvoices[product.invoiceId]
            val legacy: Income? = allIncomes.firstOrNull { it.id == -product.invoiceId }
            val uuid: String = invoice?.documentUuid ?: legacy?.documentUuid ?: return@forEach
            val provider: String = invoice?.proveedor ?: requireNotNull(legacy).concepto
            val currency: String = invoice?.moneda ?: requireNotNull(legacy).moneda
            val date: Long = invoice?.fecha ?: requireNotNull(legacy).fecha
            productPlan.upsert(ManagedRecord(SheetsSchema.productRow(product, provider, currency, conversion, uuid, date,
                fiscal = profile == SheetsFiscalProfile.ES_AUTONOMO), product.id,
                mapOf(7 to product.invoiceId, 0 to product.descripcion, 1 to product.cantidad, 10 to product.subtotal, 12 to currency)))
            taxes(taxPlan, uuid, if (legacy != null || invoice?.tipo == InvoiceType.INGRESO) "INCOME" else "EXPENSE",
                "PRODUCT:${product.id}", product.taxes, currency, date)
        }
        for (plan: SheetsWorkbookPlan in plans) {
            if (plan === trimestresPlan || plan === notasPlan) continue
            val parentColumn: Int = when (plan) { productPlan -> 7; taxPlan -> 1; else -> plan.definition.keyIndex }
            plan.clearWhere { row -> row[parentColumn].toString().let { key ->
                val changed = when (plan) {
                    expensePlan -> key in changedExpenses
                    incomePlan -> key in changedIncomes
                    taxPlan -> when {
                        SheetsSchema.taxKindMatches(row[2].toString(), "EXPENSE", conversion.locale) -> key in changedExpenses
                        SheetsSchema.taxKindMatches(row[2].toString(), "INCOME", conversion.locale) -> key in changedIncomes
                        else -> false
                    }
                    // Legacy product rows have no movement kind. Preserve ambiguous shared parents.
                    else -> (key in changedExpenses && key !in remoteIncomes && key !in changedIncomes) ||
                        (key in changedIncomes && key !in remoteExpenses && key !in changedExpenses) ||
                        (key in changedExpenses && key in changedIncomes)
                }
                key.isNotBlank() && (changed || full && runCatching { java.util.UUID.fromString(key) }.isSuccess)
            } }
            // An old row that cannot be matched must be reviewed, never associated only by a recycled local ID.
            if (full) check(!plan.hasUnmatchedLegacyRows()) { "SHEETS_LEGACY_IDENTITY_REVIEW" }

            requests += plan.finish()
            // Keep the user's active filter criteria and sort order across background syncs.
            if (metadata.sheets.none { it.properties.sheetId == plan.snapshot.id } || initializeFilters) {
                val filter: BasicFilter = metadata.sheets.firstOrNull { it.properties.sheetId == plan.snapshot.id }
                    ?.basicFilter?.clone() ?: BasicFilter()
                requests += Request().setSetBasicFilter(SetBasicFilterRequest().setFilter(filter.setRange(GridRange()
                    .setSheetId(plan.snapshot.id).setStartRowIndex(0).setStartColumnIndex(0)
                    .setEndColumnIndex(plan.columns.maxOrNull()!! + 1))))
            }
        }
        val summaryId: Int = resolved.getValue(SheetMetadata.SUMMARY).sheetId
        // Never reset the user's B9/B10 year/month filter during a schema migration. Only a
        // genuinely new summary tab receives the default 0/0 selection.
        requests += summary(summaryId, expensePlan, incomePlan,
            metadata.sheets.none { it.properties.sheetId == summaryId }, metadata.properties?.locale)
        trimestresPlan?.let { requests += writeTrimestres(it, invoices, incomes) }
        notasPlan?.let { requests += writeNotas(it, invoices, incomes) }
        val commitToken = java.util.UUID.randomUUID().toString()
        val commitKey = "finaiFinancialCommit"
        val commitRequest: Request = if (metadata.developerMetadata.orEmpty().any { it.metadataKey == commitKey }) {
            Request().setUpdateDeveloperMetadata(UpdateDeveloperMetadataRequest()
                .setDataFilters(listOf(DataFilter().setDeveloperMetadataLookup(DeveloperMetadataLookup().setMetadataKey(commitKey))))
                .setDeveloperMetadata(DeveloperMetadata().setMetadataValue(commitToken)).setFields("metadataValue"))
        } else {
            Request().setCreateDeveloperMetadata(CreateDeveloperMetadataRequest().setDeveloperMetadata(
                DeveloperMetadata().setMetadataKey(commitKey).setMetadataValue(commitToken).setVisibility("DOCUMENT")
                    .setLocation(DeveloperMetadataLocation().setSpreadsheet(true))))
        }
        val chunks: MutableList<MutableList<Request>> = batchChunks(requests)
        if (chunks.isEmpty()) chunks.add(mutableListOf())
        chunks.last().add(commitRequest)
        for (chunk in chunks) {
            beforeCommit()
            try {
                runInterruptible {
                    sheets.spreadsheets().batchUpdate(id, BatchUpdateSpreadsheetRequest().setRequests(chunk)).execute()
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val applied = try {
                    runInterruptible { sheets.spreadsheets().get(id).setIncludeGridData(false).execute() }
                        .developerMetadata.orEmpty().any { it.metadataKey == commitKey && it.metadataValue == commitToken }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                if (!applied) throw failure
                break
            }
        }
    }

    private fun sheetHasContent(id: String, sheet: Sheet): Boolean {
        val title = sheet.properties.title.replace("'", "''")
        val values = sheets.spreadsheets().values().get(id, "'$title'").execute().getValues()
        if (!values.isNullOrEmpty()) return true
        if (hasStructuredContent(sheet)) return true
        // Values do not expose cell notes. Read only this tab's grid data before deleting it.
        val detailed: Spreadsheet? = sheets.spreadsheets().get(id).setIncludeGridData(true)
            .setRanges(listOf("'$title'")).execute()
        val detailSheet = detailed?.sheets.orEmpty().firstOrNull {
            it.properties.sheetId == sheet.properties.sheetId
        } ?: return false
        if (hasStructuredContent(detailSheet)) return true
        return detailSheet.data.orEmpty().any { grid ->
            grid.getRowData().orEmpty().any { row ->
                row.getValues().orEmpty().any { cell ->
                    cell.getUserEnteredValue() != null || !cell.getNote().isNullOrEmpty()
                }
            }
        }
    }

    private fun hasStructuredContent(sheet: Sheet): Boolean =
        !sheet.charts.isNullOrEmpty() || !sheet.merges.isNullOrEmpty() ||
            !sheet.conditionalFormats.isNullOrEmpty() || !sheet.filterViews.isNullOrEmpty() ||
            !sheet.protectedRanges.isNullOrEmpty() || sheet.basicFilter != null ||
            nonEmpty(sheet, "commentAnchors") || nonEmpty(sheet, "embeddedImages") ||
            nonEmpty(sheet, "drawings")

    private fun nonEmpty(sheet: Sheet, field: String): Boolean =
        (sheet.get(field) as? Collection<*>)?.isNotEmpty() == true

    private fun extraSheetError(sheet: Sheet): String =
        "SHEETS_EXTRA_SHEET_CONTENT|${sheet.properties.title}"

    private fun batchChunks(requests: List<Request>): MutableList<MutableList<Request>> {
        val chunks = mutableListOf<MutableList<Request>>()
        var current = mutableListOf<Request>()
        var bytes = 0
        for (bundle in requestBundles(requests)) {
            val bundleBytes = bundle.requests.sumOf { estimatedBytes(it) }
            if (current.isNotEmpty() && (current.size + bundle.requests.size > MAX_BATCH_REQUESTS || bytes + bundleBytes > MAX_BATCH_BYTES)) {
                chunks += current
                current = mutableListOf()
                bytes = 0
            }
            current += bundle.requests
            bytes += bundleBytes
        }
        if (current.isNotEmpty()) chunks += current
        return chunks
    }

    /**
     * All requests for the same physical row (UUID and its split value runs when a personal column
     * is interleaved) travel in the same bundle. A retry can therefore never see a data row whose
     * UUID landed in a different batch.
     */
    private fun requestBundles(requests: List<Request>): List<RequestBundle> {
        val bundles = mutableListOf<RequestBundle>()
        var currentKey: String? = null
        var current: RequestBundle? = null
        for (request in requests) {
            val key = rowKey(request)
            if (current == null || key == null || key != currentKey) {
                current = RequestBundle(mutableListOf())
                bundles += current
                currentKey = key
            }
            current.requests += request
        }
        return bundles
    }

    private fun rowKey(request: Request): String? {
        val start = request.updateCells?.start ?: return null
        return "row:${start.sheetId}:${start.rowIndex}"
    }

    private data class RequestBundle(val requests: MutableList<Request>)

    private fun estimatedBytes(request: Request): Int = runCatching {
        GsonFactory.getDefaultInstance().toString(request).toByteArray(Charsets.UTF_8).size + 32
    }.getOrDefault(1024)

    private fun taxes(plan: SheetsWorkbookPlan, uuid: String, kind: String, scope: String, taxes: List<DocumentTax>, currency: String, date: Long) {
        val fiscal = profile == SheetsFiscalProfile.ES_AUTONOMO
        taxes.forEachIndexed { index, tax ->
            val kindValue = if (fiscal) SheetsSchema.taxKindLabel(kind, conversion.locale) else kind
            val scopeValue = if (fiscal) SheetsSchema.taxScopeLabel(scope, conversion.locale) else scope
            val treatmentValue = if (fiscal) SheetsSchema.taxTreatmentLabel(tax.treatment, conversion.locale) else tax.treatment.name
            val effectValue = if (fiscal) SheetsSchema.taxEffectLabel(tax.effect, conversion.locale) else tax.effect.name
            plan.upsert(ManagedRecord(listOf("$uuid:$kind:$scope:tax:$index", uuid, kindValue, scopeValue,
                tax.name ?: "", tax.rate ?: "", tax.base ?: "", tax.amount ?: "", currency,
                treatmentValue, effectValue,
                SheetsSchema.month(date, fiscal), SheetsSchema.year(date, fiscal))))
        }
    }

    private companion object {
        const val MAX_BATCH_BYTES = 8 * 1024 * 1024
        const val MAX_BATCH_REQUESTS = 800
    }

    /**
     * Trimestre en curso según el reloj de Madrid, nunca `max(fecha)`: un documento con fecha
     * futura no puede vaciar el trimestre actual. Las fechas futuras se ignoran con aviso.
     */
    internal fun bookSummary(
        invoices: List<Invoice>,
        incomes: List<Income>,
        now: Long = System.currentTimeMillis()
    ): QuarterFiscalSummary {
        val period = VatPeriodCalculator.quarterOf(now, java.util.TimeZone.getTimeZone("Europe/Madrid"))
        val current = SpanishFiscalEngine.calculate(period.year, period.quarter ?: 1, invoices, incomes,
            manualInputs ?: FiscalManualInputs(period.year, period.quarter ?: 1), setup = setup)
        val future = (invoices.map { it.fecha } + incomes.map { it.fecha }).count { it > now }
        return if (future == 0) current else current.copy(
            warnings = current.warnings + "$future documentos con fecha futura ignorados en el trimestre en curso."
        )
    }

    private fun writeTrimestres(plan: SheetsWorkbookPlan, invoices: List<Invoice>, incomes: List<Income>): List<Request> {
        val summary = bookSummary(invoices, incomes)
        val year = summary.period.year
        val yearSummaries = (1..4).map { quarter ->
            SpanishFiscalEngine.calculate(year, quarter, invoices, incomes,
                manualInputs ?: FiscalManualInputs(year, quarter), setup = setup)
        }
        val rows = TrimestresSheet.rows(summary) + TrimestresSheet.yearRows(yearSummaries)
        val maxRows = maxOf(rows.size + 1, 40)
        plan.ensureRows(maxRows + 1)
        for (row in 1..maxRows) {
            val values = rows.getOrNull(row - 1)
            for (column in 0 until 4) plan.put(row, column, values?.getOrNull(column))
        }
        return plan.finish()
    }

    private fun writeNotas(plan: SheetsWorkbookPlan, invoices: List<Invoice>, incomes: List<Income>): List<Request> {
        val summary = bookSummary(invoices, incomes)
        val rows = NotasSheet.rows(summary)
        val maxRows = maxOf(rows.size + 1, 20)
        plan.ensureRows(maxRows + 1)
        for (row in 1..maxRows) {
            val values = rows.getOrNull(row - 1)
            for (column in 0 until 2) plan.put(row, column, values?.getOrNull(column))
        }
        return plan.finish()
    }

    private fun summary(sheetId: Int, expenses: SheetsWorkbookPlan, incomes: SheetsWorkbookPlan, isNew: Boolean, workbookLocale: String?): List<Request> {
        val unavailable: String = if (spanish) "No disponible" else "Unavailable"
        fun expression(plan: SheetsWorkbookPlan, amount: Int, currency: Int, month: Int, year: Int, count: Boolean): String {
            val conditions: String = "(${plan.range(plan.definition.keyIndex)}<>\"\")*IF(\$B\$9=0,1,${plan.range(year)}=\$B\$9)*IF(\$B\$10=0,1,${plan.range(month)}=\$B\$10)"
            val available: String = "($conditions)*ISNUMBER(${plan.range(amount)})*(${plan.range(currency)}=\$B\$3)"
            return if (count) "SUMPRODUCT($conditions)-SUMPRODUCT($available)" else
                "IF(SUMPRODUCT($conditions)=0,0,IF(SUMPRODUCT($available)=0,\"$unavailable\",SUMPRODUCT($available,IFERROR(${plan.range(amount)}*1,0))))"
        }
        fun countRows(plan: SheetsWorkbookPlan, month: Int, year: Int): String =
            "SUMPRODUCT((${plan.range(plan.definition.keyIndex)}<>\"\")*IF(\$B\$9=0,1,${plan.range(year)}=\$B\$9)*IF(\$B\$10=0,1,${plan.range(month)}=\$B\$10))"
        val totalRows: String = countRows(expenses,22,23) + "+" + countRows(incomes,19,20)
        val pending: String = expression(expenses,10,11,22,23,true)+"+"+expression(incomes,2,6,19,20,true)
        val values: List<Pair<Int, List<Any>>> = listOf(
            0 to listOf(descriptor.summaryTitle, SheetFormula("=IF(B7>0,\"${if(spanish) "Total parcial" else "Partial total"}\",\"\")")),
            1 to listOf(descriptor.summaryUpdatedLabel, java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.ROOT).format(java.util.Date())),
            2 to listOf(descriptor.summaryCurrencyLabel, conversion.targetCurrency),
            3 to listOf(descriptor.summaryExpensesLabel, SheetFormula("="+expression(expenses,10,11,22,23,false))),
            4 to listOf(descriptor.summaryIncomeLabel, SheetFormula("="+expression(incomes,2,6,19,20,false))),
            5 to listOf(descriptor.summaryBalanceLabel, SheetFormula("=IF(($totalRows)=0,0,IF(($totalRows)=B7,\"$unavailable\",N(B5)-N(B4)))")),
            6 to listOf(descriptor.summaryPendingLabel, SheetFormula("=$pending")),
            8 to listOf(if (spanish) "Año (0 = todos)" else "Year (0 = all)"),
            9 to listOf(if (spanish) "Mes (0 = todos)" else "Month (0 = all)"))
        val output: MutableList<Request> = values.map { (row, cells) ->
            Request().setUpdateCells(UpdateCellsRequest().setStart(GridCoordinate().setSheetId(sheetId).setRowIndex(row).setColumnIndex(0))
                .setRows(listOf(RowData().setValues(cells.map { value -> CellData().setUserEnteredValue(
                    if (value is SheetFormula) ExtendedValue().setFormulaValue(SheetsFormulaLocale.adapt(value.value, workbookLocale)) else ExtendedValue().setStringValue(value.toString())) })))
                .setFields("userEnteredValue"))
        }.toMutableList()
        if (isNew) for (row in listOf(8,9)) output += Request().setUpdateCells(UpdateCellsRequest().setStart(GridCoordinate()
            .setSheetId(sheetId).setRowIndex(row).setColumnIndex(1)).setRows(listOf(RowData().setValues(listOf(CellData()
            .setUserEnteredValue(ExtendedValue().setNumberValue(0.0)))))).setFields("userEnteredValue"))
        return output
    }
}
