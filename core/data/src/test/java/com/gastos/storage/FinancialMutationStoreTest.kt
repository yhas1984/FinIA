package com.gastos.storage

import android.content.Context
import android.content.SharedPreferences
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import com.gastos.data.local.entity.AutomationRecordEntity
import com.gastos.data.local.entity.InvoiceEntity
import com.gastos.data.local.entity.toDomain
import com.gastos.data.local.entity.toEntity
import com.gastos.domain.model.DocumentTax
import com.gastos.domain.model.Invoice
import com.gastos.domain.model.InvoiceType
import com.gastos.domain.model.MovementPatch
import com.gastos.domain.model.TaxTreatment
import com.gastos.local.dao.AutomationDao
import com.gastos.local.dao.ChatMessageDao
import com.gastos.local.dao.CommandOperationDao
import com.gastos.local.dao.IncomeDao
import com.gastos.local.dao.InvoiceDao
import com.gastos.local.database.AppDatabase
import io.mockk.coEvery
import io.mockk.coJustRun
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FinancialMutationStoreTest {
    private val context = mockk<Context>(relaxed = true)
    private val prefs = mockk<SharedPreferences>(relaxed = true)
    private val db = mockk<AppDatabase>(relaxed = true)
    private val invoiceDao = mockk<InvoiceDao>(relaxed = true)
    private val incomeDao = mockk<IncomeDao>(relaxed = true)
    private val automationDao = mockk<AutomationDao>(relaxed = true)
    private val chatDao = mockk<ChatMessageDao>(relaxed = true)
    private val commandDao = mockk<CommandOperationDao>(relaxed = true)

    @Before
    fun setup() {
        every { context.getSharedPreferences(any(), any()) } returns prefs
        every { context.getString(any()) } returns "ok"
        every { db.invoiceDao() } returns invoiceDao
        every { db.incomeDao() } returns incomeDao
        every { db.automationDao() } returns automationDao
        every { db.chatMessageDao() } returns chatDao
        every { db.commandOperationDao() } returns commandDao
        coEvery { automationDao.record(any()) } returns null
        coEvery { automationDao.categories() } returns emptyList()
        coEvery { incomeDao.documentRecords() } returns emptyList()
        coJustRun { chatDao.insertAndTrim(any()) }
        coEvery { commandDao.get(any()) } returns null
        mockkStatic("androidx.room.RoomDatabaseKt")
        coEvery { db.withTransaction<Any?>(any()) } coAnswers {
            @Suppress("UNCHECKED_CAST")
            val block = secondArg<suspend () -> Any?>()
            block.invoke()
        }
    }

    @After
    fun teardown() {
        unmockkStatic("androidx.room.RoomDatabaseKt")
    }

    @Test
    fun `chat amount edit recalculates single-rate base quota and taxes`() = runTest {
        val original = Invoice(
            id = 10L,
            documentUuid = "uuid-10",
            fecha = 1000L,
            proveedor = "Cafetería",
            tipo = InvoiceType.GASTO,
            total = 110.0,
            baseImponible = 100.0,
            cuotaIva = 10.0,
            ivaPercent = 10.0,
            taxes = listOf(DocumentTax("IVA", 10.0, 100.0, 10.0, TaxTreatment.TAXABLE))
        )
        coEvery { invoiceDao.documentRecords() } returns listOf(original.toEntity())
        val updatedSlot = slot<InvoiceEntity>()
        coJustRun { invoiceDao.updatePreservingImageState(capture(updatedSlot)) }

        val store = FinancialMutationStore(context, db)
        store.update("op-1", "uuid-10", MovementPatch(amount = 120.0))

        val saved = updatedSlot.captured.toDomain()
        assertEquals(120.0, saved.total, 0.001)
        assertEquals(109.09, saved.baseImponible ?: 0.0, 0.001)
        assertEquals(10.91, saved.cuotaIva ?: 0.0, 0.001)
        assertEquals(listOf(DocumentTax("IVA", 10.0, 109.09, 10.91, TaxTreatment.TAXABLE)), saved.taxes)
        assertTrue(saved.manualAmountAdjusted)
        coVerify(exactly = 1) { invoiceDao.updatePreservingImageState(any()) }
    }

    @Test
    fun `chat amount edit clears multi-rate breakdown instead of keeping stale taxes`() = runTest {
        val multiRate = Invoice(
            id = 11L,
            documentUuid = "uuid-11",
            fecha = 1000L,
            proveedor = "Super",
            tipo = InvoiceType.GASTO,
            total = 141.0,
            baseImponible = 120.0,
            cuotaIva = 21.0,
            ivaPercent = null,
            taxes = listOf(
                DocumentTax("IVA", 21.0, 100.0, 21.0, TaxTreatment.TAXABLE),
                DocumentTax("IVA", 0.0, 20.0, 0.0, TaxTreatment.ZERO_RATED)
            )
        )
        coEvery { invoiceDao.documentRecords() } returns listOf(multiRate.toEntity())
        val updatedSlot = slot<InvoiceEntity>()
        coJustRun { invoiceDao.updatePreservingImageState(capture(updatedSlot)) }

        val store = FinancialMutationStore(context, db)
        store.update("op-2", "uuid-11", MovementPatch(amount = 160.0))

        val saved = updatedSlot.captured.toDomain()
        assertEquals(160.0, saved.total, 0.001)
        assertNull(saved.baseImponible)
        assertNull(saved.cuotaIva)
        assertTrue(saved.taxes.isEmpty())
        assertTrue(saved.manualAmountAdjusted)
    }
}
