package com.gastos.feature.invoices

import android.content.Context
import com.gastos.domain.model.ProfileMode
import com.gastos.feature.backup.SheetsSyncManager
import com.gastos.repository.InvoiceRepository
import com.gastos.repository.ManualEntryDefaults
import com.gastos.repository.ManualEntryDefaultsProvider
import com.gastos.repository.ProductRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class EditInvoiceProfileModeTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createVm(profileMode: ProfileMode): EditInvoiceViewModel {
        val context = mockk<Context>(relaxed = true)
        val invoiceRepo = mockk<InvoiceRepository>(relaxed = true)
        every { invoiceRepo.getAllInvoices() } returns flowOf(emptyList())
        val productRepo = mockk<ProductRepository>(relaxed = true)
        val sheets = mockk<SheetsSyncManager>(relaxed = true)
        val defaultsProvider = mockk<ManualEntryDefaultsProvider>()
        coEvery { defaultsProvider.manualEntryDefaults() } returns ManualEntryDefaults("EUR", "ES", profileMode)
        return EditInvoiceViewModel(
            context = context,
            invoiceRepository = invoiceRepo,
            productRepository = productRepo,
            sheetsSyncManager = sheets,
            entryDefaults = defaultsProvider
        )
    }

    @Test
    fun `autonomo profile defaults to Factura recibida with 21 percent VAT`() = runTest(dispatcher) {
        val vm = createVm(ProfileMode.AUTONOMO)
        vm.prepareDefaults()
        advanceUntilIdle()

        assertEquals(ExpenseEntryKind.FACTURA_RECIBIDA, vm.form.value.entryKind)
        assertTrue(vm.form.value.vatEnabled)
        assertEquals("21", vm.form.value.ivaPercent)
    }

    @Test
    fun `personal profile defaults to Ticket without VAT`() = runTest(dispatcher) {
        val vm = createVm(ProfileMode.PERSONAL)
        vm.prepareDefaults()
        advanceUntilIdle()

        assertEquals(ExpenseEntryKind.TICKET, vm.form.value.entryKind)
        assertFalse(vm.form.value.vatEnabled)
        assertEquals("0", vm.form.value.ivaPercent)
    }

    @Test
    fun `selecting entry kind and VAT presets updates form state`() = runTest(dispatcher) {
        val vm = createVm(ProfileMode.AUTONOMO)
        vm.prepareDefaults()
        advanceUntilIdle()

        vm.updateTotal("121")
        vm.selectVatPreset(10.0, Locale.forLanguageTag("es-ES"))
        assertTrue(vm.form.value.vatEnabled)
        assertEquals("10", vm.form.value.ivaPercent)

        vm.selectEntryKind(ExpenseEntryKind.TICKET, Locale.forLanguageTag("es-ES"))
        assertEquals(ExpenseEntryKind.TICKET, vm.form.value.entryKind)
        assertFalse(vm.form.value.vatEnabled)
    }
}
