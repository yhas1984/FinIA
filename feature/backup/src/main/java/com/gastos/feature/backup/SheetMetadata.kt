package com.gastos.feature.backup

import com.google.api.services.sheets.v4.model.*

/**
 * Stable identity for the sheets FinAI manages.
 *
 * The title is a label the user may rename. The developer metadata key is the identity the app
 * follows, so a rename never creates a second managed tab or leaves the old one orphaned.
 */
internal object SheetMetadata {
    const val KEY = "finaiSheetKey"
    const val EXPENSES = "expenses"
    const val INCOMES = "incomes"
    const val PRODUCTS = "products"
    const val TAXES = "taxes"
    const val SUMMARY = "summary"
    const val PERSONAL = "personal"

    fun keyOf(book: Spreadsheet, sheet: Sheet): String? {
        val direct = sheet.developerMetadata.orEmpty()
            .firstOrNull { it.metadataKey == KEY }?.metadataValue
        if (!direct.isNullOrBlank()) return direct
        return book.developerMetadata.orEmpty().firstOrNull {
            it.metadataKey == KEY && it.location?.sheetId == sheet.properties.sheetId
        }?.metadataValue?.takeIf { it.isNotBlank() }
    }

    /**
     * Finds the sheet by stable key first, then by expected title only when the title sheet has no
     * different key. A user-owned sheet with the old title is never adopted over a tagged sheet.
     */
    fun find(book: Spreadsheet, key: String, expectedTitle: String): Sheet? {
        if (key.isBlank()) return book.sheets.orEmpty().singleOrNull { it.properties.title == expectedTitle }
        val byKey = book.sheets.orEmpty().filter { keyOf(book, it) == key }
        check(byKey.size <= 1) { "SHEETS_AMBIGUOUS_SHEET: $key" }
        if (byKey.size == 1) return byKey.single()
        return book.sheets.orEmpty().singleOrNull {
            it.properties.title == expectedTitle && keyOf(book, it).isNullOrBlank()
        }
    }

    fun tagRequest(sheetId: Int, key: String): Request = Request().setCreateDeveloperMetadata(
        CreateDeveloperMetadataRequest().setDeveloperMetadata(
            DeveloperMetadata().setMetadataKey(KEY).setMetadataValue(key).setVisibility("DOCUMENT")
                .setLocation(DeveloperMetadataLocation().setSheetId(sheetId))))
}

internal data class SheetSlot(val key: String, val expectedTitle: String)

internal data class SheetIdentityResolution(
    val sheets: Map<String, SheetProperties>,
    val requests: List<Request>
)

/** Resolves, tags or creates the managed sheets without relying on their titles. */
internal object SheetIdentityPlan {
    fun resolve(book: Spreadsheet, slots: List<SheetSlot>): SheetIdentityResolution {
        val requests: MutableList<Request> = mutableListOf()
        var nextSheetId: Int = (book.sheets.orEmpty().maxOfOrNull { it.properties.sheetId } ?: 0) + 1
        val resolved: MutableMap<String, SheetProperties> = linkedMapOf()
        for (slot in slots) {
            val existing: Sheet? = SheetMetadata.find(book, slot.key, slot.expectedTitle)
            if (existing != null) {
                resolved[slot.key] = existing.properties
                if (SheetMetadata.keyOf(book, existing) == null) {
                    requests += SheetMetadata.tagRequest(existing.properties.sheetId, slot.key)
                }
            } else {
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
        }
        return SheetIdentityResolution(resolved, requests)
    }
}
