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

    @Test fun `title conflict maps to the identity message`() {
        val context = mockk<Context>()
        every { context.getString(any()) } answers { "res:${firstArg<Int>()}" }
        assertEquals(
            "res:${R.string.sheets_error_identity}",
            sheetsErrorMessage(context, "SHEETS_SHEET_TITLE_CONFLICT: Facturas Recibidas")
        )
    }
}
