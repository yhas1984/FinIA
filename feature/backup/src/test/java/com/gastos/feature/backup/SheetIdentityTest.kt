package com.gastos.feature.backup

import com.google.api.services.sheets.v4.model.*
import org.junit.Assert.*
import org.junit.Test

class SheetIdentityTest {
    private fun sheet(id: Int, title: String, key: String? = null, rows: Int = 1000): Sheet =
        Sheet().setProperties(SheetProperties().setSheetId(id).setTitle(title)
            .setGridProperties(GridProperties().setRowCount(rows).setColumnCount(26)))
            .setDeveloperMetadata(key?.let {
                listOf(DeveloperMetadata().setMetadataKey(SheetMetadata.KEY).setMetadataValue(it).setVisibility("DOCUMENT"))
            }.orEmpty())

    private fun book(vararg sheets: Sheet): Spreadsheet = Spreadsheet().setSheets(sheets.toList())

    private val expenses = SheetSlot(SheetMetadata.EXPENSES, "Facturas Recibidas")

    @Test fun `renamed managed tab is followed by metadata instead of creating a duplicate`() {
        val renamed = sheet(7, "Gastos 2026", SheetMetadata.EXPENSES)
        val resolution = SheetIdentityPlan.resolve(book(renamed), listOf(expenses))
        assertEquals("Gastos 2026", resolution.sheets.getValue(SheetMetadata.EXPENSES).title)
        assertTrue(resolution.requests.none { it.addSheet != null || it.createDeveloperMetadata != null })
    }

    @Test fun `title-only managed tab is tagged in place without a new sheet`() {
        val old = sheet(3, "Facturas Recibidas")
        val resolution = SheetIdentityPlan.resolve(book(old), listOf(expenses))
        assertEquals(3, resolution.sheets.getValue(SheetMetadata.EXPENSES).sheetId)
        assertTrue(resolution.requests.none { it.addSheet != null })
        val tag = resolution.requests.single { it.createDeveloperMetadata != null }.createDeveloperMetadata.developerMetadata
        assertEquals(SheetMetadata.KEY, tag.metadataKey)
        assertEquals(SheetMetadata.EXPENSES, tag.metadataValue)
        assertEquals(3, tag.location.sheetId)
    }

    @Test fun `deleted managed tab is recreated with its key`() {
        val resolution = SheetIdentityPlan.resolve(book(), listOf(expenses))
        val add = resolution.requests.single { it.addSheet != null }.addSheet.properties
        assertEquals("Facturas Recibidas", add.title)
        val tag = resolution.requests.single { it.createDeveloperMetadata != null }.createDeveloperMetadata.developerMetadata
        assertEquals(add.sheetId, tag.location.sheetId)
        assertEquals(SheetMetadata.EXPENSES, tag.metadataValue)
    }

    @Test fun `a user sheet with the old title is not adopted over the tagged sheet`() {
        val oldTitle = sheet(4, "Facturas Recibidas")
        val tagged = sheet(5, "Gastos", SheetMetadata.EXPENSES)
        val resolution = SheetIdentityPlan.resolve(book(oldTitle, tagged), listOf(expenses))
        assertEquals(5, resolution.sheets.getValue(SheetMetadata.EXPENSES).sheetId)
        assertTrue(resolution.requests.none { it.addSheet != null || it.createDeveloperMetadata != null })
    }

    @Test fun `duplicate managed keys are rejected instead of writing to a guess`() {
        val first = sheet(1, "Gastos A", SheetMetadata.EXPENSES)
        val second = sheet(2, "Gastos B", SheetMetadata.EXPENSES)
        assertTrue(runCatching { SheetIdentityPlan.resolve(book(first, second), listOf(expenses)) }.isFailure)
    }

    @Test fun `title fallback only accepts a sheet without another key`() {
        val other = sheet(1, "Facturas Recibidas", SheetMetadata.INCOMES)
        assertNull(SheetMetadata.find(book(other), SheetMetadata.EXPENSES, "Facturas Recibidas"))
    }

    @Test fun `created sheet gets its key after the add sheet request`() {
        val requests = SheetIdentityPlan.resolve(book(), listOf(expenses)).requests
        assertTrue(requests.indexOfFirst { it.addSheet != null } < requests.indexOfFirst { it.createDeveloperMetadata != null })
    }

    @Test fun `a conflicting title with another key is rejected instead of creating a duplicate title`() {
        val other = sheet(1, "Facturas Recibidas", SheetMetadata.INCOMES)
        assertTrue(runCatching { SheetIdentityPlan.resolve(book(other), listOf(expenses)) }.isFailure)
    }
}
