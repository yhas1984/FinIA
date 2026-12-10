package com.gastos.feature.backup

import com.google.api.services.sheets.v4.model.*

/**
 * Stable identity for the sheets FinAI manages.
 *
 * The title is a label the user may rename. The developer metadata key is the identity the app
 * follows, so a rename never creates a second managed tab or leaves the old one orphaned. A
 * title-only sheet is adopted only when its header/structure proves it is the managed sheet.
 */
internal object SheetMetadata {
    const val KEY = "finaiSheetKey"
    const val EXPENSES = "expenses"
    const val INCOMES = "incomes"
    const val PRODUCTS = "products"
    const val TAXES = "taxes"
    const val SUMMARY = "summary"
    const val PERSONAL = "personal"
    const val TRIMESTRES = "trimestres"
    const val NOTAS = "notas"

    fun keyOf(book: Spreadsheet, sheet: Sheet): String? {
        val direct = sheet.developerMetadata.orEmpty()
            .firstOrNull { it.metadataKey == KEY }?.metadataValue
        if (!direct.isNullOrBlank()) return direct
        return book.developerMetadata.orEmpty().firstOrNull {
            it.metadataKey == KEY && it.location?.sheetId == sheet.properties.sheetId
        }?.metadataValue?.takeIf { it.isNotBlank() }
    }

    fun keyed(book: Spreadsheet, key: String): Sheet? {
        if (key.isBlank()) return null
        val matches = book.sheets.orEmpty().filter { keyOf(book, it) == key }
        check(matches.size <= 1) { "SHEETS_AMBIGUOUS_SHEET: $key" }
        return matches.singleOrNull()
    }

    fun titleCandidate(book: Spreadsheet, expectedTitle: String): Sheet? =
        book.sheets.orEmpty().singleOrNull {
            it.properties.title == expectedTitle && keyOf(book, it).isNullOrBlank()
        }

    /**
     * A header row is trusted only when it contains the expected headers in order (extra user
     * columns are allowed), one of the accepted legacy header sets, or matches the expected first
     * cell. A v10 GENERIC table is a valid legacy structure for the ES fiscal profile: the
     * workbook plan then appends the new fiscal columns at the end. An empty summary/personal
     * sheet is accepted because it is the placeholder FinAI fills; an empty managed table is not.
     */
    fun matches(
        headerRow: List<Any>?,
        expectedHeaders: List<Any>,
        expectedFirstCell: String?,
        legacyHeaderSets: List<List<Any>> = emptyList()
    ): Boolean {
        if (headerRow.isNullOrEmpty()) {
            return expectedHeaders.isEmpty() && expectedFirstCell != null
        }
        if (expectedHeaders.isNotEmpty()) {
            if (orderedHeadersMatch(headerRow, expectedHeaders)) return true
            return legacyHeaderSets.any { orderedHeadersMatch(headerRow, it) }
        }
        return expectedFirstCell != null && headerRow.firstOrNull()?.toString() == expectedFirstCell
    }

    private fun orderedHeadersMatch(actualRow: List<Any>, expectedHeaders: List<Any>): Boolean {
        if (expectedHeaders.isEmpty()) return false
        val actual = actualRow.map { it.toString() }
        val expected = expectedHeaders.map { it.toString() }
        var cursor = 0
        for (value in actual) {
            if (cursor < expected.size && SheetsSchema.columnAliases(expected[cursor]).contains(value)) cursor++
        }
        return cursor == expected.size
    }

    /**
     * Finds by stable key first. The title fallback is validated with the caller's header row:
     * a user sheet that merely reused the old title is never adopted.
     */
    fun find(
        book: Spreadsheet,
        key: String,
        expectedTitle: String,
        expectedHeaders: List<Any> = emptyList(),
        expectedFirstCell: String? = null,
        legacyHeaderSets: List<List<Any>> = emptyList(),
        headerRowOf: (Sheet) -> List<Any>? = { null }
    ): Sheet? {
        keyed(book, key)?.let { return it }
        val candidate = titleCandidate(book, expectedTitle) ?: return null
        return candidate.takeIf { matches(headerRowOf(it), expectedHeaders, expectedFirstCell, legacyHeaderSets) }
    }

    fun tagRequest(sheetId: Int, key: String): Request = Request().setCreateDeveloperMetadata(
        CreateDeveloperMetadataRequest().setDeveloperMetadata(
            DeveloperMetadata().setMetadataKey(KEY).setMetadataValue(key).setVisibility("DOCUMENT")
                .setLocation(DeveloperMetadataLocation().setSheetId(sheetId))))
}

internal data class SheetSlot(
    val key: String,
    val expectedTitle: String,
    val expectedHeaders: List<Any> = emptyList(),
    val expectedFirstCell: String? = null,
    val legacyHeaderSets: List<List<Any>> = emptyList()
)

internal data class SheetIdentityResolution(
    val sheets: Map<String, SheetProperties>,
    val requests: List<Request>
)

/** Resolves, tags or creates the managed sheets without relying on their titles. */
internal object SheetIdentityPlan {
    fun resolve(
        book: Spreadsheet,
        slots: List<SheetSlot>,
        headerRows: Map<Int, List<Any>> = emptyMap(),
        allowEmptyHeaders: Set<String> = emptySet()
    ): SheetIdentityResolution {
        val requests: MutableList<Request> = mutableListOf()
        var nextSheetId: Int = (book.sheets.orEmpty().maxOfOrNull { it.properties.sheetId } ?: 0) + 1
        val resolved: MutableMap<String, SheetProperties> = linkedMapOf()
        for (slot in slots) {
            val byKey = SheetMetadata.keyed(book, slot.key)
            if (byKey != null) {
                resolved[slot.key] = byKey.properties
                continue
            }
            val candidate = SheetMetadata.titleCandidate(book, slot.expectedTitle)
            if (candidate != null) {
                val header = headerRows[candidate.properties.sheetId]
                val structurallyValid = SheetMetadata.matches(
                    header,
                    slot.expectedHeaders,
                    slot.expectedFirstCell,
                    slot.legacyHeaderSets
                ) || (slot.key in allowEmptyHeaders && header.isNullOrEmpty())
                check(structurallyValid) { "SHEETS_SHEET_TITLE_CONFLICT: ${slot.expectedTitle}" }
                resolved[slot.key] = candidate.properties
                requests += SheetMetadata.tagRequest(candidate.properties.sheetId, slot.key)
                continue
            }
            check(book.sheets.orEmpty().none { it.properties.title == slot.expectedTitle }) {
                "SHEETS_SHEET_TITLE_CONFLICT: ${slot.expectedTitle}"
            }
            val properties: SheetProperties = SheetProperties().setTitle(slot.expectedTitle)
                .setSheetId(nextSheetId++)
                .setGridProperties(GridProperties().setRowCount(1000).setColumnCount(26).setFrozenRowCount(1))
            requests += Request().setAddSheet(AddSheetRequest().setProperties(properties))
            requests += SheetMetadata.tagRequest(properties.sheetId, slot.key)
            resolved[slot.key] = properties
        }
        return SheetIdentityResolution(resolved, requests)
    }
}
