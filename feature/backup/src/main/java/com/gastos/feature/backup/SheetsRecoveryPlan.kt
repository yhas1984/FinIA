package com.gastos.feature.backup

import com.google.api.client.json.gson.GsonFactory
import com.google.api.services.sheets.v4.model.*
import java.security.MessageDigest

data class SheetsRecoveryInfo(val fileName: String, val createdAt: Long)
data class SheetsRecoveryPreview(val accountKey: String, val workbookId: String, val snapshot: SheetsRecoveryInfo,
    val currentSignature: String, val restoredRows: Int, val removedRows: Int)

/** Values are restored by document identity into current managed columns. No sheet/row is deleted. */
internal object SheetsRecoveryPlan {
    data class Plan(val requests: List<Request>, val restoredRows: Int, val removedRows: Int)

    fun signature(book: Spreadsheet): String = MessageDigest.getInstance("SHA-256")
        .digest(GsonFactory.getDefaultInstance().toString(book).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /**
     * The saved snapshot does not carry Drive appProperties. If the current profile is GENERIC but
     * the saved headers still contain the complete fiscal set, the previous profile was ES and the
     * generic plan must prefer the managed fiscal canonical columns.
     */
    fun preferFiscalAliases(saved: Spreadsheet, locale: SheetsSchema.LocaleCode,
        currentProfile: SheetsFiscalProfile): Boolean {
        if (currentProfile != SheetsFiscalProfile.GENERIC) return false
        val fiscalDefinitions = managedSheetDefinitions(locale, SheetsFiscalProfile.ES_AUTONOMO)
        val genericDefinitions = managedSheetDefinitions(locale, SheetsFiscalProfile.GENERIC)
        val headers = saved.sheets.orEmpty().mapNotNull { rows(it).firstOrNull()?.map { value -> value.toString() } }
        return fiscalDefinitions.zip(genericDefinitions).any { (fiscal, generic) ->
            val markers = fiscal.headers.drop(generic.headers.size).map { it.toString() }.toSet()
            markers.isNotEmpty() && headers.any { row -> markers.all { it in row } }
        }
    }

    fun buildResolvingProfile(saved: Spreadsheet, current: Spreadsheet, locale: SheetsSchema.LocaleCode,
        profile: SheetsFiscalProfile = SheetsFiscalProfile.GENERIC): Plan =
        build(saved, current, locale, profile, preferFiscalAliases(saved, locale, profile))

    fun build(saved: Spreadsheet, current: Spreadsheet, locale: SheetsSchema.LocaleCode,
        profile: SheetsFiscalProfile = SheetsFiscalProfile.GENERIC,
        preferFiscalAliases: Boolean = false): Plan {
        check(saved.spreadsheetId == current.spreadsheetId) { "SHEETS_RECOVERY_WRONG_BOOK" }
        val requests = mutableListOf<Request>()
        var restored = 0
        var removed = 0
        for (definition in managedSheetDefinitions(locale, profile)) {
            val beforeSheet = SheetMetadata.find(saved, definition.key, definition.title, definition.headers,
                legacyHeaderSets = definition.legacyHeaderSets) {
                rows(it).firstOrNull()
            }
            if (beforeSheet == null) {
                if (definition.key == SheetMetadata.TRIMESTRES || definition.key == SheetMetadata.NOTAS) continue
                error("SHEETS_RECOVERY_INCOMPATIBLE")
            }
            val nowSheet = SheetMetadata.find(current, definition.key, definition.title, definition.headers,
                legacyHeaderSets = definition.legacyHeaderSets) {
                rows(it).firstOrNull()
            }
            if (nowSheet == null) {
                if (definition.key == SheetMetadata.TRIMESTRES || definition.key == SheetMetadata.NOTAS) continue
                error("SHEETS_RECOVERY_INCOMPATIBLE")
            }
            val beforeDefinition = if (definition.key.isBlank()) definition else definition.copy(title = beforeSheet.properties.title)
            val nowDefinition = if (definition.key.isBlank()) definition else definition.copy(title = nowSheet.properties.title)
            val sourceRows = rows(beforeSheet)
            val targetRows = rows(nowSheet)
            val source = SheetsWorkbookPlan(beforeDefinition, snapshot(beforeSheet, sourceRows), preferFiscalAliases)
            check(sourceRows.isNotEmpty()) { "SHEETS_RECOVERY_INCOMPATIBLE" }
            val target = SheetsWorkbookPlan(nowDefinition, snapshot(nowSheet, targetRows), preferFiscalAliases)
            check(targetRows.isNotEmpty()) { "SHEETS_RECOVERY_INCOMPATIBLE" }
            // Generated blocks have repeated labels instead of UUIDs. Restore their managed
            // values in order, preserving personal columns even if they have moved.
            if (definition.key == SheetMetadata.TRIMESTRES || definition.key == SheetMetadata.NOTAS) {
                val rows = sourceRows.drop(1).map { raw -> source.columns.map { raw.getOrNull(it) ?: "" } }
                    .dropLastWhile { row -> row.all { it.toString().isBlank() } }
                requests += target.replaceReport(rows)
                restored += rows.count { row -> row.any { it.toString().isNotBlank() } }
                removed += targetRows.drop(rows.size + 1).count { raw ->
                    target.columns.any { raw.getOrNull(it)?.toString().orEmpty().isNotBlank() }
                }
                continue
            }
            val keys = mutableSetOf<String>()
            sourceRows.drop(1).forEach { raw ->
                val row = source.columns.map { raw.getOrNull(it) ?: "" }
                val key = row[definition.keyIndex].toString()
                if (ownedKey(key)) {
                    check(keys.add(key)) { "SHEETS_DUPLICATE_UUID" }
                    target.upsert(ManagedRecord(row))
                    restored++
                }
            }
            target.clearWhere { row ->
                val key = row[definition.keyIndex].toString()
                (ownedKey(key) && key !in keys).also { if (it) removed++ }
            }
            requests += target.finish()
        }
        return Plan(requests, restored, removed)
    }

    private fun ownedKey(key: String): Boolean = key.length >= 36 && runCatching {
        java.util.UUID.fromString(key.take(36)).toString().equals(key.take(36), ignoreCase = true)
    }.getOrDefault(false)

    private fun snapshot(sheet: Sheet, rows: List<List<Any>>) = SheetSnapshot(sheet.properties.sheetId,
        sheet.properties.title, rows, sheet.properties.gridProperties.rowCount, sheet.properties.gridProperties.columnCount)

    private fun rows(sheet: Sheet): List<List<Any>> {
        val rows = mutableListOf<MutableList<Any>>()
        sheet.data.orEmpty().forEach { grid ->
            grid.rowData.orEmpty().forEachIndexed { index, data ->
                val rowIndex = (grid.startRow ?: 0) + index
                while (rows.size <= rowIndex) rows.add(mutableListOf())
                data.getValues().orEmpty().forEachIndexed { column, cell ->
                    val col = (grid.startColumn ?: 0) + column
                    while (rows[rowIndex].size <= col) rows[rowIndex].add("")
                    val value = cell.userEnteredValue
                    rows[rowIndex][col] = when {
                        value?.formulaValue != null -> SheetFormula(value.formulaValue)
                        value?.numberValue != null -> value.numberValue
                        value?.boolValue != null -> value.boolValue
                        else -> value?.stringValue.orEmpty()
                    }
                }
            }
        }
        return rows
    }
}
