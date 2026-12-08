package com.gastos.feature.backup

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test

class SheetsErrorMessagesTest {
    @Test fun `ambiguous creation tells the user to remove one workbook in Drive`() {
        val context = mockk<Context>()
        every { context.getString(any()) } answers { "res:${firstArg<Int>()}" }
        assertEquals(
            "res:${R.string.sheets_error_ambiguous_creation}",
            sheetsErrorMessage(context, "SHEETS_AMBIGUOUS_CREATION")
        )
    }

    @Test fun `extra sheet content names the affected tab`() {
        val context = mockk<Context>()
        every { context.getString(any(), any()) } answers {
            "res:${firstArg<Int>()}:${secondArg<Array<*>>().first()}"
        }
        assertEquals(
            "res:${R.string.sheets_error_extra_sheet_content}:Hoja 2",
            sheetsErrorMessage(context, "SHEETS_EXTRA_SHEET_CONTENT|Hoja 2")
        )
    }

    @Test fun `title conflict maps to the identity message`() {
        val context = mockk<Context>()
        every { context.getString(any()) } answers { "res:${firstArg<Int>()}" }
        assertEquals(
            "res:${R.string.sheets_error_identity}",
            sheetsErrorMessage(context, "SHEETS_SHEET_TITLE_CONFLICT: Facturas Recibidas")
        )
    }
}
