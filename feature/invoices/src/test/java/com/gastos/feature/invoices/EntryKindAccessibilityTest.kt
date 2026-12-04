package com.gastos.feature.invoices

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EntryKindAccessibilityTest {

    private val source = File("src/main/java/com/gastos/feature/invoices/EditInvoiceScreen.kt").readText()

    @Test
    fun `large font entry kind selector keeps a visible selected state`() {
        val choice = source.substringAfter("private fun EntryKindChoice", missingDelimiterValue = "")
        assertTrue(choice.contains("BorderStroke(if (selected) 2.dp"))
        assertTrue(choice.contains("Icons.Default.CheckCircle"))
        assertTrue(choice.contains("Icons.Default.RadioButtonUnchecked"))
        assertTrue(choice.contains("primaryContainer"))
        assertTrue(choice.contains("role = Role.RadioButton"))
        assertTrue(choice.contains("selectable(selected = selected"))
    }

    @Test
    fun `large font branch renders the selector with state instead of plain buttons`() {
        val largeBranch = source.substringAfter("if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.5f)", missingDelimiterValue = "")
            .substringBefore("} else {", missingDelimiterValue = "")
        assertTrue(largeBranch.contains("EntryKindChoice("))
        assertTrue(largeBranch.contains("selected = form.entryKind == ExpenseEntryKind.FACTURA_RECIBIDA"))
        assertTrue(largeBranch.contains("selected = form.entryKind == ExpenseEntryKind.TICKET"))
        assertFalse(largeBranch.contains("OutlinedButton("))
    }

    @Test
    fun `form leaves clearance below the last field above the fixed save bar`() {
        assertTrue(source.contains("Spacer(Modifier.height(32.dp))"))
    }
}
