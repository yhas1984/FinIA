package com.gastos.feature.invoices

import androidx.lifecycle.SavedStateHandle
import android.content.Context
import com.gastos.domain.model.DocumentEvidence
import com.gastos.domain.model.Invoice
import com.gastos.domain.model.InvoiceType
import com.gastos.domain.model.ScannedDocument
import com.gastos.domain.model.TaxTreatment
import com.gastos.feature.backup.SheetsSyncManager
import com.gastos.repository.InvoiceRepository
import com.gastos.repository.ProductRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale

/**
 * Regresión del P1 de la E2E vc44: al editar el total de una factura manual
 * con IVA/IRPF, el importe leído al abrir la factura no debe congelar la
 * retención anterior. Base, cuota y retención se recalculan con los
 * porcentajes seleccionados.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EditInvoiceFiscalEditTest {

    private val dispatcher = StandardTestDispatcher()
    private val es: Locale = Locale.forLanguageTag("es-ES")

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun invoice100(): Invoice = Invoice(
        id = 7L,
        fecha = 1_700_000_000_000L,
        proveedor = "Tax QA",
        tipo = InvoiceType.GASTO,
        moneda = "EUR",
        total = 100.0,
        baseImponible = 94.34,
        cuotaIva = 19.81,
        ivaPercent = 21.0,
        irpfPercent = 15.0,
        evidence = DocumentEvidence(
            ScannedDocument(
                total = 100.0,
                taxBase = 94.34,
                vatAmount = 19.81,
                vatPercent = 21.0,
                withholdingAmount = 14.15,
                withholdingPercent = 15.0
            )
        )
    )

    private fun createVm(
        repo: InvoiceRepository = mockk<InvoiceRepository>(relaxed = true).also {
            every { it.getAllInvoices() } returns flowOf(listOf(invoice100()))
            coEvery { it.getInvoiceById(7L) } returns invoice100()
            coEvery { it.updateInvoice(any()) } returns Unit
        }
    ): EditInvoiceViewModel {
        val context = mockk<Context>(relaxed = true)
        val productRepo = mockk<ProductRepository>(relaxed = true)
        every { productRepo.getProductsByInvoiceId(any()) } returns flowOf(emptyList())
        return EditInvoiceViewModel(
            context = context,
            invoiceRepository = repo,
            productRepository = productRepo,
            sheetsSyncManager = mockk<SheetsSyncManager>(relaxed = true),
            savedStateHandle = SavedStateHandle()
        )
    }

    @Test
    fun `editar total de 100 a 121 recalcula base cuota y retencion`() = runTest(dispatcher) {
        val vm = createVm()
        vm.loadInvoice(7L, es)
        advanceUntilIdle()

        assertEquals("100", vm.form.value.total)
        vm.updateTotal("121", es)

        val form = vm.form.value
        assertNull(form.withheldAmountRead)
        assertNull(form.withheldRateRead)
        assertEquals("114,15", form.baseImponible)
        assertEquals("23,97", form.cuotaIva)

        val fiscal = form.recalcFiscal(es)!!
        assertEquals(114.15, fiscal.baseImponible!!, 0.01)
        assertEquals(23.97, fiscal.ivaAmount!!, 0.01)
        assertEquals(17.12, fiscal.irpfAmount, 0.01)
        assertEquals(121.0, fiscal.totalNeto, 0.01)
    }

    @Test
    fun `cambiar IVA e IRPF despues del total mantiene el desglose coherente`() = runTest(dispatcher) {
        val vm = createVm()
        vm.loadInvoice(7L, es)
        advanceUntilIdle()
        vm.updateTotal("121", es)

        vm.selectVatPreset(10.0, es)
        val withVat10 = vm.form.value.recalcFiscal(es)!!
        assertEquals(127.37, withVat10.baseImponible!!, 0.01)
        assertEquals(12.74, withVat10.ivaAmount!!, 0.01)
        assertEquals(19.11, withVat10.irpfAmount, 0.01)

        vm.selectIrpfPreset(0.0, es)
        val withIrpf0 = vm.form.value.recalcFiscal(es)!!
        assertEquals(110.0, withIrpf0.baseImponible!!, 0.01)
        assertEquals(11.0, withIrpf0.ivaAmount!!, 0.01)
        assertEquals(0.0, withIrpf0.irpfAmount, 0.01)
        assertEquals(121.0, withIrpf0.totalNeto, 0.01)
    }

    @Test
    fun `IVA sin identificar limpia la cuota sin inventar un residuo`() = runTest(dispatcher) {
        val vm = createVm()
        vm.loadInvoice(7L, es)
        advanceUntilIdle()
        vm.updateTotal("121", es)

        vm.selectVatTreatment(TaxTreatment.UNKNOWN, es)

        val form = vm.form.value
        assertFalse(form.vatEnabled)
        assertEquals("", form.ivaPercent)
        assertEquals("", form.cuotaIva)
        assertTrue(form.baseImponible.isNotBlank())
        val fiscal = form.recalcFiscal(es)!!
        assertNull(fiscal.ivaAmount)
        assertEquals(17.12, fiscal.irpfAmount, 0.01)
    }

    @Test
    fun `guardar tras editar el total persiste base cuota y retencion nuevas`() = runTest(dispatcher) {
        val saved = slot<Invoice>()
        val repo = mockk<InvoiceRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(listOf(invoice100()))
        coEvery { repo.getInvoiceById(7L) } returns invoice100()
        coEvery { repo.updateInvoice(capture(saved)) } returns Unit
        val vm = createVm(repo)
        vm.loadInvoice(7L, es)
        advanceUntilIdle()
        vm.updateTotal("121", es)

        vm.saveInvoice(es)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.saveState is com.gastos.common.SaveState.Success)
        coVerify(exactly = 1) { repo.updateInvoice(any()) }
        assertEquals(121.0, saved.captured.total, 0.01)
        assertEquals(114.15, saved.captured.baseImponible!!, 0.01)
        assertEquals(23.97, saved.captured.cuotaIva!!, 0.01)
        assertEquals(15.0, saved.captured.irpfPercent, 0.01)
        assertEquals(17.12, saved.captured.evidence?.document?.withholdingAmount!!, 0.01)
    }
}
