package com.gastos.feature.invoices

import androidx.lifecycle.SavedStateHandle
import android.content.Context
import com.gastos.domain.model.DocumentEvidence
import com.gastos.domain.model.DocumentTax
import com.gastos.domain.model.Invoice
import com.gastos.domain.model.InvoiceType
import com.gastos.domain.model.ProfileMode
import com.gastos.domain.model.ScannedDocument
import com.gastos.domain.model.TaxEffect
import com.gastos.domain.model.TaxTreatment
import com.gastos.feature.backup.SheetsSyncManager
import com.gastos.repository.InvoiceRepository
import com.gastos.repository.ManualEntryDefaults
import com.gastos.repository.ManualEntryDefaultsProvider
import com.gastos.repository.ProductRepository
import io.mockk.coEvery
import io.mockk.coVerify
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
import org.junit.Assert.assertNull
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

    private fun createVm(
        profileMode: ProfileMode,
        invoiceRepo: InvoiceRepository = mockk<InvoiceRepository>(relaxed = true).also {
            every { it.getAllInvoices() } returns flowOf(emptyList())
        }
    ): EditInvoiceViewModel {
        val context = mockk<Context>(relaxed = true)
        val productRepo = mockk<ProductRepository>(relaxed = true)
        every { productRepo.getProductsByInvoiceId(any()) } returns flowOf(emptyList())
        val sheets = mockk<SheetsSyncManager>(relaxed = true)
        val defaultsProvider = mockk<ManualEntryDefaultsProvider>()
        coEvery { defaultsProvider.manualEntryDefaults() } returns ManualEntryDefaults("EUR", "ES", profileMode)
        return EditInvoiceViewModel(
            context = context,
            invoiceRepository = invoiceRepo,
            productRepository = productRepo,
            sheetsSyncManager = sheets,
            entryDefaults = defaultsProvider,
            savedStateHandle = SavedStateHandle()
        )
    }

    @Test
    fun `autonomo profile defaults to Factura recibida without preselecting VAT`() = runTest(dispatcher) {
        val vm = createVm(ProfileMode.AUTONOMO)
        vm.prepareDefaults()
        advanceUntilIdle()

        assertEquals(ExpenseEntryKind.FACTURA_RECIBIDA, vm.form.value.entryKind)
        assertTrue(vm.form.value.vatEnabled)
        assertEquals("", vm.form.value.ivaPercent)
        assertEquals(TaxTreatment.UNKNOWN.name, vm.form.value.vatTreatment)
    }

    @Test
    fun `switching back to factura does not preselect VAT`() = runTest(dispatcher) {
        val es = Locale.forLanguageTag("es-ES")
        val vm = createVm(ProfileMode.AUTONOMO)
        vm.prepareDefaults()
        advanceUntilIdle()
        vm.selectEntryKind(ExpenseEntryKind.TICKET, es)
        vm.selectEntryKind(ExpenseEntryKind.FACTURA_RECIBIDA, es)
        assertEquals("", vm.form.value.ivaPercent)
        assertEquals(TaxTreatment.UNKNOWN.name, vm.form.value.vatTreatment)
    }

    @Test
    fun `ticket resets a taxable VAT treatment`() = runTest(dispatcher) {
        val es = Locale.forLanguageTag("es-ES")
        val vm = createVm(ProfileMode.AUTONOMO)
        vm.prepareDefaults()
        advanceUntilIdle()
        vm.selectVatPreset(21.0, es)
        assertEquals(TaxTreatment.TAXABLE.name, vm.form.value.vatTreatment)
        vm.selectEntryKind(ExpenseEntryKind.TICKET, es)
        assertFalse(vm.form.value.vatEnabled)
        assertEquals("", vm.form.value.ivaPercent)
        assertEquals(TaxTreatment.UNKNOWN.name, vm.form.value.vatTreatment)
    }

    @Test
    fun `new invoice without VAT saves no derived base or quota`() = runTest(dispatcher) {
        val es = Locale.forLanguageTag("es-ES")
        val repo = mockk<InvoiceRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        coEvery { repo.insertInvoice(any()) } returns 11L
        val vm = createVm(ProfileMode.AUTONOMO, repo)
        vm.prepareDefaults()
        advanceUntilIdle()
        vm.updateProveedor("Proveedor")
        vm.updateTotal("100")
        vm.saveInvoice(es)
        advanceUntilIdle()
        coVerify {
            repo.insertInvoice(match {
                it.vatTreatment == TaxTreatment.UNKNOWN &&
                    it.baseImponible == null && it.cuotaIva == null && it.ivaPercent == null
            })
        }
    }

    @Test
    fun `manual base and quota are kept when VAT percent is blank`() = runTest(dispatcher) {
        val es = Locale.forLanguageTag("es-ES")
        val repo = mockk<InvoiceRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        coEvery { repo.insertInvoice(any()) } returns 12L
        val vm = createVm(ProfileMode.AUTONOMO, repo)
        vm.prepareDefaults()
        advanceUntilIdle()
        vm.updateProveedor("Proveedor")
        vm.updateTotal("121")
        vm.updateBaseImponible("100")
        vm.updateCuotaIva("21")
        vm.saveInvoice(es)
        advanceUntilIdle()
        coVerify {
            repo.insertInvoice(match {
                it.vatTreatment == TaxTreatment.UNKNOWN && it.baseImponible == 100.0 &&
                    it.cuotaIva == 21.0 && it.ivaPercent == null
            })
        }
    }

    @Test
    fun `explicit zero VAT with manual base and quota is kept`() = runTest(dispatcher) {
        val es = Locale.forLanguageTag("es-ES")
        val repo = mockk<InvoiceRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        coEvery { repo.insertInvoice(any()) } returns 13L
        val vm = createVm(ProfileMode.AUTONOMO, repo)
        vm.prepareDefaults()
        advanceUntilIdle()
        vm.updateProveedor("Proveedor")
        vm.updateTotal("100")
        vm.updateIvaPercent("0")
        vm.updateBaseImponible("100")
        vm.updateCuotaIva("0")
        vm.saveInvoice(es)
        advanceUntilIdle()
        coVerify {
            repo.insertInvoice(match {
                it.vatTreatment == TaxTreatment.UNKNOWN && it.baseImponible == 100.0 &&
                    it.cuotaIva == 0.0 && it.ivaPercent == 0.0
            })
        }
    }

    @Test
    fun `base alone without VAT does not derive a zero quota`() = runTest(dispatcher) {
        val es = Locale.forLanguageTag("es-ES")
        val repo = mockk<InvoiceRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        coEvery { repo.insertInvoice(any()) } returns 14L
        val vm = createVm(ProfileMode.AUTONOMO, repo)
        vm.prepareDefaults()
        advanceUntilIdle()
        vm.updateProveedor("Proveedor")
        vm.updateTotal("100")
        vm.updateBaseImponible("100")
        vm.saveInvoice(es)
        advanceUntilIdle()
        coVerify {
            repo.insertInvoice(match {
                it.vatTreatment == TaxTreatment.UNKNOWN && it.baseImponible == 100.0 &&
                    it.cuotaIva == null && it.ivaPercent == null
            })
        }
    }

    @Test
    fun `quota zero alone without VAT does not derive a base`() = runTest(dispatcher) {
        val es = Locale.forLanguageTag("es-ES")
        val repo = mockk<InvoiceRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        coEvery { repo.insertInvoice(any()) } returns 15L
        val vm = createVm(ProfileMode.AUTONOMO, repo)
        vm.prepareDefaults()
        advanceUntilIdle()
        vm.updateProveedor("Proveedor")
        vm.updateTotal("100")
        vm.updateCuotaIva("0")
        vm.saveInvoice(es)
        advanceUntilIdle()
        coVerify {
            repo.insertInvoice(match {
                it.vatTreatment == TaxTreatment.UNKNOWN && it.baseImponible == null &&
                    it.cuotaIva == 0.0 && it.ivaPercent == null
            })
        }
    }

    @Test
    fun `positive quota alone without VAT is not persisted orphaned`() = runTest(dispatcher) {
        val es = Locale.forLanguageTag("es-ES")
        val repo = mockk<InvoiceRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        coEvery { repo.insertInvoice(any()) } returns 16L
        val vm = createVm(ProfileMode.AUTONOMO, repo)
        vm.prepareDefaults()
        advanceUntilIdle()
        vm.updateProveedor("Proveedor")
        vm.updateTotal("100")
        vm.updateCuotaIva("21")
        vm.saveInvoice(es)
        advanceUntilIdle()
        coVerify {
            repo.insertInvoice(match {
                it.vatTreatment == TaxTreatment.UNKNOWN && it.baseImponible == null &&
                    it.cuotaIva == null && it.ivaPercent == null
            })
        }
    }

    @Test
    fun `zero base with positive quota does not persist the orphan quota`() = runTest(dispatcher) {
        val es = Locale.forLanguageTag("es-ES")
        val repo = mockk<InvoiceRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        coEvery { repo.insertInvoice(any()) } returns 17L
        val vm = createVm(ProfileMode.AUTONOMO, repo)
        vm.prepareDefaults()
        advanceUntilIdle()
        vm.updateProveedor("Proveedor")
        vm.updateTotal("21")
        vm.updateBaseImponible("0")
        vm.updateCuotaIva("21")
        vm.saveInvoice(es)
        advanceUntilIdle()
        coVerify {
            repo.insertInvoice(match {
                it.vatTreatment == TaxTreatment.UNKNOWN && it.baseImponible == 0.0 &&
                    it.cuotaIva == null && it.ivaPercent == null
            })
        }
    }

    @Test
    fun `manual zero base and quota are not saved as a derived zero percent`() = runTest(dispatcher) {
        val es = Locale.forLanguageTag("es-ES")
        val repo = mockk<InvoiceRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        val vm = createVm(ProfileMode.AUTONOMO, repo)
        vm.prepareDefaults()
        advanceUntilIdle()
        vm.updateProveedor("Proveedor")
        vm.updateTotal("100")
        vm.updateBaseImponible("0")
        vm.updateCuotaIva("0")
        vm.saveInvoice(es)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.saveState is com.gastos.common.SaveState.Error)
        coVerify(exactly = 0) { repo.insertInvoice(any()) }
    }

    @Test
    fun `personal profile defaults to Ticket without VAT and saves null VAT`() = runTest(dispatcher) {
        val repo = mockk<InvoiceRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        coEvery { repo.insertInvoice(any()) } returns 42L

        val vm = createVm(ProfileMode.PERSONAL, repo)
        vm.prepareDefaults()
        advanceUntilIdle()

        assertEquals(ExpenseEntryKind.TICKET, vm.form.value.entryKind)
        assertFalse(vm.form.value.vatEnabled)
        assertEquals("", vm.form.value.ivaPercent)

        vm.updateTotal("50")
        vm.updateProveedor("Parking")
        vm.saveInvoice(Locale.forLanguageTag("es-ES"))
        advanceUntilIdle()

        coVerify(exactly = 1) {
            repo.insertInvoice(match {
                it.ivaPercent == null &&
                    it.baseImponible == null &&
                    it.cuotaIva == null &&
                    it.taxes.isEmpty() &&
                    it.total == 50.0
            })
        }
    }

    @Test
    fun `selecting VAT and IRPF chips clears stale tax rows on existing invoice`() = runTest(dispatcher) {
        val existing = Invoice(
            id = 7L,
            fecha = 1_700_000_000_000L,
            proveedor = "Gestoria",
            tipo = InvoiceType.GASTO,
            moneda = "EUR",
            total = 106.0,
            baseImponible = 100.0,
            cuotaIva = 21.0,
            ivaPercent = 21.0,
            irpfPercent = 15.0,
            taxes = listOf(
                DocumentTax("IVA", 21.0, 100.0, 21.0, TaxTreatment.TAXABLE, TaxEffect.CHARGE),
                DocumentTax("IRPF", 15.0, 100.0, 15.0, TaxTreatment.TAXABLE, TaxEffect.WITHHOLDING)
            ),
            evidence = DocumentEvidence(
                ScannedDocument(
                    total = 106.0,
                    taxBase = 100.0,
                    vatAmount = 21.0,
                    vatPercent = 21.0,
                    withholdingAmount = 15.0,
                    withholdingPercent = 15.0
                )
            )
        )
        val repo = mockk<InvoiceRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(listOf(existing))
        coEvery { repo.getInvoiceById(7L) } returns existing

        val vm = createVm(ProfileMode.AUTONOMO, repo)
        val es = Locale.forLanguageTag("es-ES")
        vm.loadInvoice(7L, es)
        advanceUntilIdle()

        vm.selectVatPreset(10.0, es)
        vm.selectIrpfPreset(0.0, es)
        vm.saveInvoice(es)
        advanceUntilIdle()

        coVerify(exactly = 1) {
            repo.updateInvoice(match {
                it.taxes.isEmpty() &&
                    it.ivaPercent == 10.0 &&
                    it.irpfPercent == 0.0 &&
                    it.evidence?.document?.withholdingAmount == null
            })
        }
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
        assertEquals("", vm.form.value.ivaPercent)
        assertNull(vm.form.value.recalcFiscal(Locale.forLanguageTag("es-ES"))?.ivaPercent)
    }

    @Test
    fun `selecting IRPF preset on multi-rate invoice preserves VAT charge rows`() = runTest(dispatcher) {
        val repo = mockk<InvoiceRepository>(relaxed = true)
        val es = Locale.forLanguageTag("es-ES")
        val vatRows = listOf(
            DocumentTax(name = "IVA", rate = 21.0, base = 100.0, amount = 21.0, treatment = TaxTreatment.TAXABLE, effect = TaxEffect.CHARGE),
            DocumentTax(name = "IVA", rate = 10.0, base = 50.0, amount = 5.0, treatment = TaxTreatment.TAXABLE, effect = TaxEffect.CHARGE),
            DocumentTax(name = "IVA", rate = 4.0, base = 25.0, amount = 1.0, treatment = TaxTreatment.TAXABLE, effect = TaxEffect.CHARGE)
        )
        val existing = Invoice(
            id = 8L,
            fecha = 1_700_000_000_000L,
            proveedor = "Multi",
            tipo = InvoiceType.GASTO,
            total = 202.0,
            baseImponible = 175.0,
            cuotaIva = 27.0,
            ivaPercent = null,
            irpfPercent = 0.0,
            taxes = vatRows + DocumentTax(
                name = "IRPF",
                rate = 7.0,
                base = 175.0,
                amount = 12.25,
                treatment = TaxTreatment.TAXABLE,
                effect = TaxEffect.WITHHOLDING
            )
        )
        every { repo.getAllInvoices() } returns flowOf(listOf(existing))
        coEvery { repo.getInvoiceById(8L) } returns existing

        val vm = createVm(ProfileMode.AUTONOMO, repo)
        vm.loadInvoice(8L, es)
        advanceUntilIdle()

        vm.selectIrpfPreset(15.0, es)
        assertEquals("15", vm.form.value.irpfPercent)
        assertEquals(3, vm.form.value.taxes.size)
        assertTrue(vm.form.value.taxes.all { it.effect == TaxEffect.CHARGE })

        vm.saveInvoice(es)
        advanceUntilIdle()

        coVerify(exactly = 1) {
            repo.updateInvoice(match {
                it.taxes.size == 3 &&
                    it.taxes.all { row -> row.effect == TaxEffect.CHARGE } &&
                    it.irpfPercent == 15.0 &&
                    it.baseImponible == 175.0 &&
                    it.cuotaIva == 27.0
            })
        }
    }

    @Test
    fun `quick entry total 106 with IVA 21 and IRPF 15 chips computes and saves base 100, IVA 21, IRPF 15`() = runTest(dispatcher) {
        val repo = mockk<InvoiceRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        val es = Locale.forLanguageTag("es-ES")

        val vm = createVm(ProfileMode.AUTONOMO, repo)
        vm.prepareDefaults()
        advanceUntilIdle()

        vm.updateTotal("106")
        vm.selectVatPreset(21.0, es)
        vm.selectIrpfPreset(15.0, es)
        vm.updateProveedor("Gestoria")

        val preview = vm.form.value.recalcFiscal(es)!!
        assertEquals(100.0, preview.baseImponible!!, 0.01)
        assertEquals(21.0, preview.ivaAmount!!, 0.01)
        assertEquals(15.0, preview.irpfAmount, 0.01)

        vm.saveInvoice(es)
        advanceUntilIdle()

        coVerify(exactly = 1) {
            repo.insertInvoice(match {
                it.total == 106.0 &&
                    it.ivaPercent == 21.0 &&
                    it.irpfPercent == 15.0 &&
                    kotlin.math.abs((it.baseImponible ?: 0.0) - 100.0) <= 0.01 &&
                    kotlin.math.abs((it.cuotaIva ?: 0.0) - 21.0) <= 0.01
            })
        }
    }

    @Test
    fun `UserProfileModePreference hides fiscal layer in PARTICULAR and restores it in AUTONOMO`() = runTest(dispatcher) {
        val repo = mockk<InvoiceRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        val defaultsProvider = mockk<ManualEntryDefaultsProvider>()
        coEvery { defaultsProvider.manualEntryDefaults() } returns ManualEntryDefaults("EUR", "ES", ProfileMode.PERSONAL)
        val modeFlow = kotlinx.coroutines.flow.MutableStateFlow<com.gastos.domain.model.UserProfileMode?>(
            com.gastos.domain.model.UserProfileMode.PARTICULAR
        )
        val pref = object : com.gastos.repository.UserProfileModePreference {
            override val userProfileMode = modeFlow
        }

        val vm = EditInvoiceViewModel(
            context = mockk(relaxed = true),
            invoiceRepository = repo,
            productRepository = mockk(relaxed = true),
            sheetsSyncManager = mockk(relaxed = true),
            catalog = null,
            savedStateHandle = androidx.lifecycle.SavedStateHandle(),
            entryDefaults = defaultsProvider,
            userProfileModePreference = pref
        )
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isAutonomo)

        modeFlow.value = com.gastos.domain.model.UserProfileMode.AUTONOMO
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isAutonomo)
    }

    @Test
    fun `editing Autonomo invoice total in PARTICULAR mode clears stale fiscal breakdown`() = runTest(dispatcher) {
        val existing = com.gastos.domain.model.Invoice(
            id = 42L,
            fecha = 1_700_000_000_000L,
            proveedor = "Proveedor Autonomo",
            tipo = com.gastos.domain.model.InvoiceType.GASTO,
            categoria = "Servicios",
            moneda = "EUR",
            total = 121.0,
            baseImponible = 100.0,
            cuotaIva = 21.0,
            ivaPercent = 21.0,
            irpfPercent = 15.0,
            taxes = listOf(
                com.gastos.domain.model.DocumentTax(
                    name = "IVA",
                    rate = 21.0,
                    base = 100.0,
                    amount = 21.0,
                    effect = com.gastos.domain.model.TaxEffect.CHARGE
                )
            )
        )
        val repo = mockk<InvoiceRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(listOf(existing))
        coEvery { repo.getInvoiceById(42L) } returns existing

        val modeFlow = kotlinx.coroutines.flow.MutableStateFlow<com.gastos.domain.model.UserProfileMode?>(
            com.gastos.domain.model.UserProfileMode.PARTICULAR
        )
        val pref = object : com.gastos.repository.UserProfileModePreference {
            override val userProfileMode = modeFlow
        }
        val vm = EditInvoiceViewModel(
            context = mockk(relaxed = true),
            invoiceRepository = repo,
            productRepository = mockk(relaxed = true),
            sheetsSyncManager = mockk(relaxed = true),
            catalog = null,
            savedStateHandle = androidx.lifecycle.SavedStateHandle(),
            entryDefaults = null,
            userProfileModePreference = pref
        )
        val es = Locale.forLanguageTag("es-ES")
        vm.loadInvoice(42L, es)
        advanceUntilIdle()

        // User changes only total while in PARTICULAR mode (IVA/IRPF hidden)
        vm.updateTotal("150")
        vm.saveInvoice(es)
        advanceUntilIdle()

        coVerify(exactly = 1) {
            repo.updateInvoice(match {
                it.id == 42L &&
                    it.total == 150.0 &&
                    it.taxes.isEmpty() &&
                    it.baseImponible == null &&
                    it.cuotaIva == null &&
                    it.ivaPercent == null &&
                    it.irpfPercent == 0.0
            })
        }
    }
}
