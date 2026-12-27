package com.gastos.feature.backup

import com.google.api.services.sheets.v4.model.*

internal data class LegacySheetDate(val timestamp: Long) {
    fun matches(value: Any?): Boolean {
        val day = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.ROOT).format(java.util.Date(timestamp))
        if (value?.toString() == day) return true
        val calendar = java.util.Calendar.getInstance().apply { timeInMillis = timestamp }
        val utc = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC")).apply {
            clear(); set(calendar.get(java.util.Calendar.YEAR),calendar.get(java.util.Calendar.MONTH),calendar.get(java.util.Calendar.DAY_OF_MONTH))
        }
        return value?.toString()?.toDoubleOrNull() == utc.timeInMillis / 86_400_000.0 + 25569.0
    }
}
internal data class SheetFormula(val value: String)
internal data class ManagedSheet(val title: String, val headers: List<Any>, val keyIndex: Int,
    val dateColumns: Set<Int> = emptySet(), val rateColumns: Set<Int> = emptySet(), val numberColumns: Set<Int> = emptySet(), val percentColumns: Set<Int> = emptySet(),
    val key: String = "", val datePattern: String = "yyyy-mm-dd", val legacyHeaderSets: List<List<Any>> = emptyList(),
    val strictAliasMatch: Boolean = false, val fiscalCanonicalHeaders: Map<String, String> = emptyMap(),
    val fiscalMarkers: Set<String> = emptySet(), val integerColumns: Set<Int> = emptySet())
internal data class SheetSnapshot(val id: Int, val title: String, val rows: List<List<Any>>, val rowCount: Int = 1000, val columnCount: Int = 26)
internal data class ManagedRecord(val values: List<Any>, val legacyKey: Long? = null, val legacyChecks: Map<Int, Any> = emptyMap())

/** Pure request planner. Only FinAI cells change; personal cells never move with a deleted row. */
internal class SheetsWorkbookPlan(val definition: ManagedSheet, val snapshot: SheetSnapshot,
    private val preferFiscalAliases: Boolean = false) {
    val requests: MutableList<Request> = mutableListOf()
    private val headers: List<String> = snapshot.rows.firstOrNull().orEmpty().map { it.toString() }
    val columns: List<Int>
    private val usedRows: MutableSet<Int> = mutableSetOf()
    private val pendingValues: MutableMap<Int, MutableMap<Int, Any?>> = sortedMapOf()
    /** Empty holes left by deleted documents are reused before the sheet grows. */
    private val reusableRows: java.util.TreeSet<Int> = java.util.TreeSet()
    private var nextRow: Int = maxOf(1, snapshot.rows.size)
    private var finished: Boolean = false
    init {
        // The API trims empty trailing header cells even when a personal column has values below.
        var nextColumn: Int = snapshot.rows.maxOfOrNull { it.size } ?: 0
        columns = definition.headers.mapIndexed { index, name ->
            val canonical = name.toString()
            val aliases: Set<String> = SheetsSchema.columnAliases(canonical)
            val exact: List<Int> = headers.indices.filter { headers[it] == canonical }
            val aliasMatches: List<Int> = headers.indices.filter { headers[it] in aliases }
            val fiscalCanonical = definition.fiscalCanonicalHeaders[canonical]
            val fiscalCanonicalMatches: List<Int> = if (fiscalCanonical != null) {
                headers.indices.filter { headers[it] == fiscalCanonical }
            } else emptyList()
            val looksFiscal = definition.fiscalMarkers.isNotEmpty() &&
                definition.fiscalMarkers.all { it in headers }
            if (preferFiscalAliases) {
                check(exact.size <= 1) { "SHEETS_AMBIGUOUS_COLUMNS: ${definition.title}" }
            }
            // The previous profile decides when both the managed generic header and a fiscal
            // canonical candidate exist. The full fiscal marker set is only a fallback when the
            // generic header is absent; it must not override a real managed exact header.
            val matches: List<Int> = when {
                definition.strictAliasMatch -> if (exact.isNotEmpty()) exact else aliasMatches
                preferFiscalAliases && fiscalCanonicalMatches.size == 1 -> fiscalCanonicalMatches
                exact.isNotEmpty() -> exact
                looksFiscal && fiscalCanonicalMatches.size == 1 -> fiscalCanonicalMatches
                fiscalCanonicalMatches.size == 1 -> fiscalCanonicalMatches
                else -> aliasMatches
            }
            check(matches.size <= 1) { "SHEETS_AMBIGUOUS_COLUMNS: ${definition.title}" }
            matches.firstOrNull() ?: nextColumn++
        }
        check(columns.distinct().size == columns.size) { "SHEETS_AMBIGUOUS_COLUMNS: ${definition.title}" }
        if ((columns.maxOrNull()?.plus(1) ?: 0) > snapshot.columnCount) {
            requests += Request().setAppendDimension(AppendDimensionRequest().setSheetId(snapshot.id).setDimension("COLUMNS")
                .setLength((columns.maxOrNull()!! + 1) - snapshot.columnCount))
        }
        // A previous deletion can leave blank managed cells between live rows. Reuse those
        // holes only when the row has no personal value; user data must never be overwritten.
        snapshot.rows.forEachIndexed { index, row ->
            if (index > 0 && !hasPersonalValue(row) && managedCellsBlank(row)) reusableRows += index
        }
        definition.headers.forEachIndexed { index, value -> put(0, index, value) }
    }
    fun put(row: Int, column: Int, value: Any?) {
        check(!finished) { "SHEETS_PLAN_FINISHED" }
        pendingValues.getOrPut(row) { mutableMapOf() }[columns[column]] = value
    }
    /** Reserve rows for direct block writes that do not go through [upsert]. */
    fun ensureRows(rows: Int) {
        check(!finished) { "SHEETS_PLAN_FINISHED" }
        if (rows > nextRow) nextRow = rows
    }
    /** Replace a generated report, clearing stale rows only in its mapped columns. */
    fun replaceReport(rows: List<List<Any>>): List<Request> {
        ensureRows(rows.size + 1)
        rows.forEachIndexed { index, values ->
            columns.indices.forEach { column -> put(index + 1, column, values.getOrNull(column)) }
        }
        for (index in (rows.size + 1) until snapshot.rows.size) {
            val previous = snapshot.rows[index]
            if (!managedCellsBlank(previous)) columns.indices.forEach { put(index, it, null) }
        }
        return finish()
    }

    // Build the identity indexes only for tables that receive records. A full synchronization
    // must not scan every remote row again for each document, product and tax component.
    private val rowsByKey by lazy(LazyThreadSafetyMode.NONE) {
        val keyColumn = columns[definition.keyIndex]
        (1 until snapshot.rows.size).groupBy { snapshot.rows[it].getOrNull(keyColumn)?.toString() }
    }
    private val rowsByLegacyId by lazy(LazyThreadSafetyMode.NONE) {
        val keyColumn = columns[definition.keyIndex]
        (1 until snapshot.rows.size).groupBy { snapshot.rows[it].getOrNull(keyColumn)?.toString()?.toDoubleOrNull() }
    }
    private val incomingKeys = mutableSetOf<String>()

    fun upsert(record: ManagedRecord) {
        require(record.values.size == definition.headers.size)
        val key: String = record.values[definition.keyIndex].toString()
        require(key.isNotBlank())
        check(incomingKeys.add(key)) { "SHEETS_DUPLICATE_UUID" }
        val matching = rowsByKey[key].orEmpty()
        check(matching.size <= 1) { "SHEETS_DUPLICATE_UUID" }
        val legacyRow: Int? = if (matching.isEmpty() && record.legacyKey != null) {
            val candidates = rowsByLegacyId[record.legacyKey.toDouble()].orEmpty()
            check(candidates.size <= 1) { "SHEETS_AMBIGUOUS_LEGACY_ID" }
            candidates.singleOrNull()?.also { row ->
                check(record.legacyChecks.isNotEmpty() && record.legacyChecks.all { (column, expected) ->
                    val actual: Any? = snapshot.rows[row].getOrNull(columns[column])
                    when (expected) {
                        is LegacySheetDate -> expected.matches(actual)
                        is Number -> actual?.toString()?.toDoubleOrNull() == expected.toDouble()
                        else -> actual?.toString() == expected.toString()
                    }
                }) { "SHEETS_LEGACY_IDENTITY_REVIEW" }
            }
        } else null
        val existing: Int? = matching.firstOrNull() ?: legacyRow
        val row: Int = existing ?: reusableRows.pollFirst() ?: nextRow++
        if (existing != null) reusableRows.remove(existing)
        check(usedRows.add(row)) { "SHEETS_DUPLICATE_UUID" }
        record.values.forEachIndexed { column, value -> put(row, column, value) }
    }

    /**
     * Rows of documents deleted in this same sync can be reused by new records without waiting
     * for the next metadata read. Only rows without personal values are released.
     */
    fun releaseForReuse(predicate: (List<Any>) -> Boolean) {
        check(!finished) { "SHEETS_PLAN_FINISHED" }
        snapshot.rows.forEachIndexed { index, raw ->
            if (index > 0 && index !in usedRows && !hasPersonalValue(raw) &&
                predicate(columns.map { raw.getOrNull(it) ?: "" })) reusableRows += index
        }
    }

    private fun hasPersonalValue(row: List<Any>): Boolean {
        val managed: Set<Int> = columns.toSet()
        return row.indices.any { index -> index !in managed && row[index].toString().isNotBlank() }
    }

    private fun managedCellsBlank(row: List<Any>): Boolean =
        columns.all { row.getOrNull(it)?.toString().orEmpty().isBlank() }
    fun clearWhere(predicate: (List<Any>) -> Boolean) {
        snapshot.rows.forEachIndexed { index, raw ->
            if (index > 0 && index !in usedRows && predicate(columns.map { raw.getOrNull(it) ?: "" })) {
                definition.headers.indices.forEach { put(index, it, null) }
                usedRows += index
            }
        }
    }
    fun hasUnmatchedLegacyRows(): Boolean = snapshot.rows.indices.drop(1).any { index ->
        index !in usedRows && snapshot.rows[index].getOrNull(columns[definition.keyIndex])?.toString()?.toDoubleOrNull() != null
    }
    fun finish(): List<Request> {
        if (finished) return requests
        finished = true
        if (nextRow > snapshot.rowCount) requests.add(0, Request().setAppendDimension(AppendDimensionRequest()
            .setSheetId(snapshot.id).setDimension("ROWS").setLength(nextRow - snapshot.rowCount)))
        requests += formatRequests()
        requests += valueRequests()
        return requests
    }
    fun range(index: Int): String = "'${definition.title.replace("'", "''")}'!${letter(columns[index])}2:${letter(columns[index])}"

    private fun valueRequests(): List<Request> {
        val output = mutableListOf<Request>()
        pendingValues.forEach { (row, cells) ->
            val physical = cells.keys.sorted()
            var start = 0
            while (start < physical.size) {
                var end = start
                while (end + 1 < physical.size && physical[end + 1] == physical[end] + 1) end++
                val run = physical.subList(start, end + 1)
                output += Request().setUpdateCells(UpdateCellsRequest()
                    .setStart(GridCoordinate().setSheetId(snapshot.id).setRowIndex(row).setColumnIndex(run.first()))
                    .setRows(listOf(RowData().setValues(run.map { CellData().setUserEnteredValue(extendedValue(cells[it])) })))
                    .setFields("userEnteredValue"))
                start = end + 1
            }
        }
        return output
    }

    /**
     * Number/date formats are applied once per managed column, not once per cell. This is the
     * difference between a request per cell and a request per row plus a handful of formats.
     */
    private fun formatRequests(): List<Request> {
        val output = mutableListOf<Request>()
        val lastRow: Int = maxOf(1, snapshot.rows.size, (pendingValues.keys.maxOrNull() ?: 0) + 1)
        if (lastRow > 1) {
            definition.headers.indices.forEach { index ->
                val format = numberFormat(index) ?: return@forEach
                val column = columns[index]
                output += Request().setRepeatCell(RepeatCellRequest()
                    .setRange(GridRange().setSheetId(snapshot.id).setStartRowIndex(1).setEndRowIndex(lastRow)
                        .setStartColumnIndex(column).setEndColumnIndex(column + 1))
                    .setCell(CellData().setUserEnteredFormat(CellFormat().setNumberFormat(format)))
                    .setFields("userEnteredFormat.numberFormat"))
            }
        }
        val headerColumns = definition.headers.indices.map { columns[it] }.distinct().sorted()
        var start = 0
        while (start < headerColumns.size) {
            var end = start
            while (end + 1 < headerColumns.size && headerColumns[end + 1] == headerColumns[end] + 1) end++
            output += Request().setRepeatCell(RepeatCellRequest()
                .setRange(GridRange().setSheetId(snapshot.id).setStartRowIndex(0).setEndRowIndex(1)
                    .setStartColumnIndex(headerColumns[start]).setEndColumnIndex(headerColumns[end] + 1))
                .setCell(CellData().setUserEnteredFormat(CellFormat().setTextFormat(TextFormat().setBold(true))))
                .setFields("userEnteredFormat.textFormat.bold"))
            if (lastRow > 1) {
                output += Request().setRepeatCell(RepeatCellRequest()
                    .setRange(GridRange().setSheetId(snapshot.id).setStartRowIndex(1).setEndRowIndex(lastRow)
                        .setStartColumnIndex(headerColumns[start]).setEndColumnIndex(headerColumns[end] + 1))
                    .setCell(CellData().setUserEnteredFormat(CellFormat().setTextFormat(TextFormat().setFontSize(11))
                        .setVerticalAlignment("MIDDLE").setWrapStrategy("WRAP")))
                    .setFields("userEnteredFormat(textFormat.fontSize,verticalAlignment,wrapStrategy)"))
            }
            start = end + 1
        }
        return output
    }

    private fun numberFormat(index: Int): NumberFormat? = when {
        index in definition.dateColumns -> NumberFormat().setType("DATE").setPattern(definition.datePattern)
        index in definition.rateColumns -> NumberFormat().setType("NUMBER").setPattern("0.000000")
        index in definition.integerColumns -> NumberFormat().setType("NUMBER").setPattern("0")
        index in definition.percentColumns -> NumberFormat().setType("NUMBER").setPattern("0.00\" %\"")
        index in definition.numberColumns -> NumberFormat().setType("NUMBER").setPattern("#,##0.00")
        else -> null
    }

    private fun extendedValue(value: Any?): ExtendedValue? = when (value) {
        null, "" -> null
        is SheetFormula -> ExtendedValue().setFormulaValue(value.value)
        is Number -> ExtendedValue().setNumberValue(value.toDouble())
        is Boolean -> ExtendedValue().setBoolValue(value)
        else -> ExtendedValue().setStringValue(value.toString())
    }

    companion object {
        fun letter(index: Int): String {
            var number: Int = index + 1
            var result: String = ""
            while (number > 0) { number--; result = ('A' + number % 26) + result; number /= 26 }
            return result
        }
    }
}
