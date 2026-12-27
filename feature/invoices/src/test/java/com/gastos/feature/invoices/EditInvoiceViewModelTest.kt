package com.gastos.feature.invoices

import androidx.lifecycle.SavedStateHandle
import android.content.Context
import com.gastos.feature.invoices.R
import com.gastos.domain.model.FiscalActivity
import com.gastos.domain.model.Invoice
import com.gastos.domain.model.InvoiceType
import com.gastos.domain.model.TaxTreatment
import com.gastos.domain.model.TransactionCategories
import com.gastos.domain.model.VatDeductible
import com.gastos.domain.model.WithholdingState
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import io.mockk.slot

@OptIn(ExperimentalCoroutinesApi::class)
class EditInvoiceViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()

    private fun mockContext(): Context = mockk {
        every { getString(R.string.validation_total_percentages) } returns "Revisa el total y los porcentajes (deben estar entre 0 y 100)"
        every { getString(R.string.validation_provider_required) } returns "El proveedor es obligatorio"
        every { getString(R.string.validation_base_vat_mismatch) } returns "La base y la cuota IVA no coinciden con el total y el porcentaje"
        every { getString(R.string.validation_currency_not_supported) } returns "La moneda seleccionada no está soportada"
        every { getString(R.string.saved_ok) } returns "Factura guardada correctamente"
        every { getString(R.string.invoice_not_found) } returns "Factura no encontrada"
        every { getString(R.string.load_invoice_error) } returns "Error al cargar factura"
        every { getString(R.string.save_invoice_error_prefix, any()) } answers { "Error al guardar: ${secondArg<Any?>()?.toString().orEmpty()}" }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `saveInvoice preserva imagenUri y ocrRawText del registro original`() =
        runTest(dispatcher) {
            val repo = mockk<com.gastos.repository.InvoiceRepository>()
            val productRepo = mockk<com.gastos.repository.ProductRepository>()
            val sync = mockk<com.gastos.feature.backup.SheetsSyncManager>(relaxed = true)
            val context = mockContext()
            val original = Invoice(
                id = 5L,
                fecha = 1L,
                proveedor = "Acme",
                tipo = InvoiceType.GASTO,
                total = 121.0,
                ivaPercent = 21.0,
                irpfPercent = 0.0,
                imagenUri = "content://scan/5",
                driveFileId = "drive-5",
                driveWebViewLink = "https://drive.google.com/file/d/drive-5/view",
                driveUploadPending = true,
                ocrRawText = """{"numero_factura":"F-9"}""",
                createdAt = 100L
            )
            coEvery { repo.getInvoiceById(5L) } returns original
            coEvery { repo.updateInvoice(any()) } returns Unit
            every { repo.getAllInvoices() } returns flowOf(listOf(original))
            every { productRepo.getProductsByInvoiceId(5L) } returns kotlinx.coroutines.flow.flowOf(emptyList())

            val vm = EditInvoiceViewModel(context, repo, productRepo, sync, savedStateHandle = SavedStateHandle())
            vm.loadInvoice(5L)
            advanceUntilIdle()
            vm.updateProveedor("Acme Editado")
            vm.saveInvoice()
            advanceUntilIdle()

            coVerify {
                repo.updateInvoice(match {
                    it.id == 5L &&
                        it.proveedor == "Acme Editado" &&
                        it.imagenUri == "content://scan/5" &&
                        it.driveFileId == "drive-5" &&
                        it.driveWebViewLink == "https://drive.google.com/file/d/drive-5/view" &&
                        it.driveUploadPending &&
                        it.categoria == null &&
                        it.baseImponible == null &&
                        it.cuotaIva == null &&
                        it.ocrRawText == original.ocrRawText &&
                        it.createdAt == 100L
                })
            }
        }

    @Test
    fun `saveInvoice persists fiscal classification flags`() = runTest(dispatcher) {
        val repo = mockk<com.gastos.repository.InvoiceRepository>()
        val productRepo = mockk<com.gastos.repository.ProductRepository>()
        val sync = mockk<com.gastos.feature.backup.SheetsSyncManager>(relaxed = true)
        val context = mockContext()
        val original = Invoice(
            id = 8L, fecha = 1L, proveedor = "Acme", tipo = InvoiceType.GASTO, total = 100.0,
            ivaPercent = 0.0, irpfPercent = 0.0, activityScope = FiscalActivity.PERSONAL,
            vatTreatment = TaxTreatment.EXEMPT, withholdingState = WithholdingState.UNKNOWN,
            vatDeductible = VatDeductible.NO
        )
        coEvery { repo.getInvoiceById(8L) } returns original
        coEvery { repo.updateInvoice(any()) } returns Unit
        every { repo.getAllInvoices() } returns flowOf(listOf(original))
        every { productRepo.getProductsByInvoiceId(8L) } returns kotlinx.coroutines.flow.flowOf(emptyList())
        val vm = EditInvoiceViewModel(context, repo, productRepo, sync, savedStateHandle = SavedStateHandle())
        vm.loadInvoice(8L)
        advanceUntilIdle()
        vm.saveInvoice()
        advanceUntilIdle()
        coVerify {
            repo.updateInvoice(match {
                it.activityScope == FiscalActivity.PERSONAL &&
                    it.vatTreatment == TaxTreatment.EXEMPT &&
                    it.withholdingState == WithholdingState.UNKNOWN &&
                    it.vatDeductible == VatDeductible.NO
            })
        }
    }

    @Test
    fun `saveInvoice persiste subcategoria normalizada`() = runTest(dispatcher) {
        val repo = mockk<com.gastos.repository.InvoiceRepository>()
        val productRepo = mockk<com.gastos.repository.ProductRepository>()
        val sync = mockk<com.gastos.feature.backup.SheetsSyncManager>(relaxed = true)
        val context = mockContext()
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        coEvery { repo.insertInvoice(any()) } returns 10L

        val vm = EditInvoiceViewModel(context, repo, productRepo, sync, savedStateHandle = SavedStateHandle())
        vm.updateProveedor("Acme")
        vm.updateTotal("121")
        vm.selectCategory("Alimentación", isCustomCategory = false)
        vm.selectSubcategory("  supermercado  ", isCustom = true)
        vm.saveInvoice()
        advanceUntilIdle()

        coVerify {
            repo.insertInvoice(match {
                it.subcategoria == "supermercado" &&
                    it.categoria == "Alimentación" &&
                    it.tipo == InvoiceType.GASTO
            })
        }
    }

    @Test
    fun `saveInvoice rechaza un desglose fiscal inconsistente`() = runTest(dispatcher) {
        val repo = mockk<com.gastos.repository.InvoiceRepository>()
        val productRepo = mockk<com.gastos.repository.ProductRepository>()
        val sync = mockk<com.gastos.feature.backup.SheetsSyncManager>(relaxed = true)
        val context = mockContext()
        every { repo.getAllInvoices() } returns flowOf(emptyList())

        val vm = EditInvoiceViewModel(context, repo, productRepo, sync, savedStateHandle = SavedStateHandle())
        vm.updateProveedor("Acme")
        vm.updateTotal("121")
        vm.updateBaseImponible("90")
        vm.updateCuotaIva("21")
        vm.saveInvoice()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.saveResult?.contains("no coinciden") == true)
        coVerify(exactly = 0) { repo.insertInvoice(any()) }
    }

    @Test
    fun `loadInvoice restaura subcategoria`() = runTest(dispatcher) {
        val repo = mockk<com.gastos.repository.InvoiceRepository>()
        val productRepo = mockk<com.gastos.repository.ProductRepository>()
        val sync = mockk<com.gastos.feature.backup.SheetsSyncManager>(relaxed = true)
        val context = mockContext()
        val original = Invoice(
            id = 7L,
            fecha = 1L,
            proveedor = "Acme",
            tipo = InvoiceType.GASTO,
            categoria = "Alimentación",
            subcategoria = "Supermercado",
            total = 121.0,
            ivaPercent = 21.0,
            irpfPercent = 0.0
        )
        coEvery { repo.getInvoiceById(7L) } returns original
        every { repo.getAllInvoices() } returns flowOf(listOf(original))

        val vm = EditInvoiceViewModel(context, repo, productRepo, sync, savedStateHandle = SavedStateHandle())
        vm.loadInvoice(7L)
        advanceUntilIdle()

        assert(vm.form.value.subcategoria == "Supermercado")
        assert(vm.form.value.isCustomSubcategory.not())
    }

    @Test
    fun `selectCategory actualiza availableSubcategories`() = runTest(dispatcher) {
        val repo = mockk<com.gastos.repository.InvoiceRepository>()
        val productRepo = mockk<com.gastos.repository.ProductRepository>()
        val sync = mockk<com.gastos.feature.backup.SheetsSyncManager>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(listOf(Invoice(id = 1L, fecha = 1L, proveedor = "A", tipo = InvoiceType.GASTO, total = 1.0, ivaPercent = 0.0, irpfPercent = 0.0, subcategoria = "Supermercado")))

        val context = mockk<Context>()
        val vm = EditInvoiceViewModel(context, repo, productRepo, sync, savedStateHandle = SavedStateHandle())
        vm.selectCategory("Alimentación", isCustomCategory = false)
        advanceUntilIdle()

        assert(vm.uiState.value.availableSubcategories.containsAll(
            TransactionCategories.suggestedSubcategories("Alimentación", isIncome = false)
        ))
        assert(vm.uiState.value.availableSubcategories.contains("Supermercado"))
    }
    @Test fun `invalid VAT preserves fields and never succeeds`() = runTest(dispatcher) {
        val repo = mockk<com.gastos.repository.InvoiceRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        val vm = EditInvoiceViewModel(mockContext(), repo, mockk(relaxed = true), mockk(relaxed = true), savedStateHandle = SavedStateHandle())
        vm.updateProveedor("Acme")
        vm.updateTotal("12,50")
        vm.updateIvaPercent("150")
        vm.saveInvoice(java.util.Locale.forLanguageTag("es-ES"))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.saveState is com.gastos.common.SaveState.Error)
        assertTrue(vm.form.value.total == "12,50" && vm.form.value.ivaPercent == "150")
        coVerify(exactly = 0) { repo.insertInvoice(any()) }
    }

    @Test fun `local success survives sync failure and a second save does not duplicate it`() = runTest(dispatcher) {
        val repo = mockk<com.gastos.repository.InvoiceRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        coEvery { repo.insertInvoice(any()) } returns 8L
        val products = mockk<com.gastos.repository.ProductRepository>()
        every { products.getProductsByInvoiceId(8L) } returns flowOf(emptyList())
        val sync = mockk<com.gastos.feature.backup.SheetsSyncManager>()
        coEvery { sync.syncExpense(any(), any()) } throws java.io.IOException("offline")
        val vm = EditInvoiceViewModel(mockContext(), repo, products, sync, savedStateHandle = SavedStateHandle())
        vm.updateProveedor("Acme")
        vm.updateTotal("12,50")
        vm.updateIvaPercent("")
        vm.saveInvoice(java.util.Locale.forLanguageTag("es-ES"))
        vm.saveInvoice()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.saveState == com.gastos.common.SaveState.Success)
        coVerify(exactly = 1) { repo.insertInvoice(match { it.total == 12.5 && it.ivaPercent == null && it.baseImponible == null && it.cuotaIva == null }) }
    }

    @Test fun `changing stored VAT recalculates base and retains manual choice on reload`() = runTest(dispatcher) {
        val original = Invoice(id = 9, fecha = 1, proveedor = "A", tipo = InvoiceType.GASTO,
            total = 104.0, ivaPercent = 10.0, baseImponible = 94.55, cuotaIva = 9.45)
        val repo = mockk<com.gastos.repository.InvoiceRepository>()
        every { repo.getAllInvoices() } returns flowOf(listOf(original))
        coEvery { repo.getInvoiceById(9) } returns original
        val vm = EditInvoiceViewModel(mockContext(), repo, mockk(relaxed = true), mockk(relaxed = true), savedStateHandle = SavedStateHandle())
        vm.loadInvoice(9)
        assertTrue(vm.form.value.recalcFiscal()!!.ivaPercent == 10.0)
        vm.updateIvaPercent("4")
        vm.loadInvoice(9)
        val fiscal = vm.form.value.recalcFiscal()!!
        assertTrue(fiscal.ivaPercent == 4.0 && fiscal.baseImponible == 100.0 && fiscal.ivaAmount == 4.0)
    }

    @Test fun `draft survives recreation without replacing identity or original tax data`() = runTest(dispatcher) {
        val state = androidx.lifecycle.SavedStateHandle()
        val repo = mockk<com.gastos.repository.InvoiceRepository>()
        val sync = mockk<com.gastos.feature.backup.SheetsSyncManager>(relaxed = true)
        val products = mockk<com.gastos.repository.ProductRepository>(relaxed = true)
        val original = Invoice(id = 8, documentUuid = "stable-expense", fecha = 1, proveedor = "Original", tipo = InvoiceType.GASTO, total = 110.0, ivaPercent = 10.0, driveFileId = "remote", financialRevision = 4)
        every { repo.getAllInvoices() } returns flowOf(listOf(original))
        coEvery { repo.getInvoiceById(8) } returns original
        coEvery { repo.updateInvoice(any()) } returns Unit
        val first = EditInvoiceViewModel(mockContext(), repo, products, sync, savedStateHandle = state)
        first.loadInvoice(8, java.util.Locale.US)
        advanceUntilIdle()
        org.junit.Assert.assertFalse(first.hasChanges)
        first.updateProveedor("Changed")
        advanceUntilIdle()
        val restored = androidx.lifecycle.SavedStateHandle(state.keys().associateWith { state.get<Any?>(it) })
        val second = EditInvoiceViewModel(mockContext(), repo, products, sync, savedStateHandle = restored)
        second.loadInvoice(8, java.util.Locale.US)
        advanceUntilIdle()
        org.junit.Assert.assertEquals("Changed", second.form.value.proveedor)
        org.junit.Assert.assertTrue(second.hasChanges)
        second.saveInvoice(java.util.Locale.US)
        advanceUntilIdle()
        coVerify(exactly = 1) { repo.updateInvoice(match { it.documentUuid == "stable-expense" && it.ivaPercent == 10.0 && it.driveFileId == "remote" && it.financialRevision == 4L && it.proveedor == "Changed" }) }
    }


    @Test fun `new form waits for saved preferences once and restored draft takes precedence`() = runTest(dispatcher) {
        val context = mockContext()
        val repo = mockk<com.gastos.repository.InvoiceRepository>(relaxed=true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        val products = mockk<com.gastos.repository.ProductRepository>(relaxed=true)
        val sync = mockk<com.gastos.feature.backup.SheetsSyncManager>(relaxed=true)
        val preferences = mockk<com.gastos.repository.ManualEntryDefaultsProvider>()
        coEvery { preferences.manualEntryDefaults() } returns com.gastos.repository.ManualEntryDefaults("USD","US")
        val state = androidx.lifecycle.SavedStateHandle()
        val model = EditInvoiceViewModel(context, repo, products, sync, savedStateHandle=state, entryDefaults=preferences)
        assertTrue(!model.uiState.value.defaultsReady)
        model.saveInvoice()
        coVerify(exactly=0) { repo.insertInvoice(any()) }
        model.prepareDefaults(); advanceUntilIdle()
        model.prepareDefaults(); advanceUntilIdle()
        assertEquals("USD",model.form.value.moneda)
        assertEquals("US",model.form.value.paisCodigo)
        assertTrue(!model.hasChanges)
        model.updateMoneda("GBP")
        val recreated = EditInvoiceViewModel(context, repo, products, sync, savedStateHandle=state, entryDefaults=preferences)
        recreated.prepareDefaults(); advanceUntilIdle()
        assertEquals("GBP",recreated.form.value.moneda)
        coVerify(exactly=1) { preferences.manualEntryDefaults() }
    }
    @Test fun `validation exposes field errors only after save and preserves all values`() = runTest(dispatcher) {
        val context = mockContext()
        val repo = mockk<com.gastos.repository.InvoiceRepository>(relaxed=true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        val products = mockk<com.gastos.repository.ProductRepository>(relaxed=true)
        val sync = mockk<com.gastos.feature.backup.SheetsSyncManager>(relaxed=true)
        val model = EditInvoiceViewModel(context, repo, products, sync, savedStateHandle = SavedStateHandle())
        assertTrue(model.uiState.value.fieldErrors.isEmpty())
        model.updateTotal("12,50")
        model.updateIvaPercent("150")
        model.saveInvoice(java.util.Locale.forLanguageTag("es-ES")); advanceUntilIdle()
        assertEquals(setOf(com.gastos.common.ManualField.CONCEPT,com.gastos.common.ManualField.VAT),model.uiState.value.fieldErrors.keys)
        assertEquals("12,50",model.form.value.total)
        assertEquals("150",model.form.value.ivaPercent)
        coVerify(exactly=0) { repo.insertInvoice(any()) }
    }

    @Test fun `double save waits for local persistence and storage failure retains the draft`() = runTest(dispatcher) {
        val context = mockContext()
        val repo = mockk<com.gastos.repository.InvoiceRepository>(relaxed=true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        val products = mockk<com.gastos.repository.ProductRepository>(relaxed=true)
        val sync = mockk<com.gastos.feature.backup.SheetsSyncManager>(relaxed=true)
        val commit = kotlinx.coroutines.CompletableDeferred<Long>()
        coEvery { repo.insertInvoice(any()) } coAnswers { commit.await() }
        val model = EditInvoiceViewModel(context,repo,products,sync, savedStateHandle = SavedStateHandle())
        model.updateProveedor("Never committed")
        model.updateTotal("12.50")
        model.saveInvoice(java.util.Locale.US)
        model.saveInvoice(java.util.Locale.US)
        assertTrue(model.uiState.value.isSaving)
        coVerify(exactly=1) { repo.insertInvoice(any()) }
        commit.completeExceptionally(java.io.IOException("synthetic disk failure"))
        advanceUntilIdle()
        assertTrue(model.uiState.value.saveState is com.gastos.common.SaveState.Error)
        assertTrue(model.uiState.value.fieldErrors.isEmpty())
        assertEquals("Never committed",model.form.value.proveedor)
        assertEquals("12.50",model.form.value.total)
        coVerify(exactly=1) { repo.insertInvoice(any()) }
    }

    @Test fun `fields remain frozen while local persistence is suspended`() = runTest(dispatcher) {
        val stored = kotlinx.coroutines.CompletableDeferred<Long>()
        val repo = mockk<com.gastos.repository.InvoiceRepository> {
            every { getAllInvoices() } returns flowOf(emptyList())
            coEvery { insertInvoice(any()) } coAnswers { stored.await() }
        }
        val products = mockk<com.gastos.repository.ProductRepository>(relaxed = true)
        val vm = EditInvoiceViewModel(mockContext(), repo, products, mockk(relaxed = true), savedStateHandle = SavedStateHandle())
        vm.updateProveedor("Initial"); vm.updateTotal("20")
        vm.saveInvoice(java.util.Locale.US)
        assertTrue(vm.uiState.value.isSaving)
        vm.updateProveedor("Lost edit"); vm.updateTotal("999"); vm.selectCategory("Changed", true)
        vm.addTax(java.util.Locale.US); vm.updateTaxes(emptyList())
        assertEquals("Initial", vm.form.value.proveedor)
        assertEquals("20", vm.form.value.total)
        assertTrue(vm.form.value.taxes.isEmpty())
        stored.complete(7L); advanceUntilIdle()
        coVerify(exactly = 1) { repo.insertInvoice(match { it.proveedor == "Initial" && it.total == 20.0 }) }
    }

    @Test fun `la retencion escrita se persiste al anadir la fila de IVA y sobrevive a la reapertura`() = runTest(dispatcher) {
        val locale = java.util.Locale.forLanguageTag("es-ES")
        val repo = mockk<com.gastos.repository.InvoiceRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        val captured = slot<Invoice>()
        coEvery { repo.insertInvoice(capture(captured)) } returns 11L
        val products = mockk<com.gastos.repository.ProductRepository>(relaxed = true)
        every { products.getProductsByInvoiceId(11L) } returns flowOf(emptyList())
        val sync = mockk<com.gastos.feature.backup.SheetsSyncManager>(relaxed = true)

        val vm = EditInvoiceViewModel(mockContext(), repo, products, sync, savedStateHandle = SavedStateHandle())
        vm.updateProveedor("Acme")
        vm.updateTotal("106")
        vm.updateIvaPercent("21")
        vm.updateIrpfPercent("15")
        assertEquals(15.0, vm.form.value.recalcFiscal(locale)!!.irpfAmount, 0.001)
        vm.addTax(locale)
        assertNotNull(vm.form.value.recalcFiscal(locale))
        assertEquals(15.0, vm.form.value.recalcFiscal(locale)!!.irpfAmount, 0.001)
        vm.saveInvoice(locale)
        advanceUntilIdle()

        coVerify(exactly = 1) { repo.insertInvoice(any()) }
        val saved = captured.captured
        assertEquals(15.0, saved.irpfPercent, 0.001)
        assertEquals(15.0, saved.evidence?.document?.withholdingAmount ?: 0.0, 0.001)
        assertEquals(100.0, saved.baseImponible ?: 0.0, 0.001)

        // Reabrir lo guardado no debe perder la retención ni rechazar el desglose.
        val stored = saved.copy(id = 11L)
        val repo2 = mockk<com.gastos.repository.InvoiceRepository>()
        every { repo2.getAllInvoices() } returns flowOf(listOf(stored))
        coEvery { repo2.getInvoiceById(11L) } returns stored
        val reopened = EditInvoiceViewModel(mockContext(), repo2, mockk(relaxed = true), mockk(relaxed = true), savedStateHandle = SavedStateHandle())
        reopened.loadInvoice(11L, locale)
        advanceUntilIdle()
        val fiscal = reopened.form.value.recalcFiscal(locale)
        assertNotNull(fiscal)
        assertEquals(100.0, fiscal!!.baseImponible!!, 0.001)
        assertEquals(15.0, fiscal.irpfAmount, 0.001)
    }

    @Test fun `la retencion escrita sin filas tambien se guarda como importe`() = runTest(dispatcher) {
        val locale = java.util.Locale.forLanguageTag("es-ES")
        val repo = mockk<com.gastos.repository.InvoiceRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        val captured = slot<Invoice>()
        coEvery { repo.insertInvoice(capture(captured)) } returns 12L
        val products = mockk<com.gastos.repository.ProductRepository>(relaxed = true)
        every { products.getProductsByInvoiceId(12L) } returns flowOf(emptyList())

        val vm = EditInvoiceViewModel(mockContext(), repo, products, mockk(relaxed = true), savedStateHandle = SavedStateHandle())
        vm.updateProveedor("Acme")
        vm.updateTotal("106")
        vm.updateIvaPercent("21")
        vm.updateIrpfPercent("15")
        vm.saveInvoice(locale)
        advanceUntilIdle()

        val saved = captured.captured
        assertEquals(15.0, saved.irpfPercent, 0.001)
        assertEquals(15.0, saved.evidence?.document?.withholdingAmount ?: 0.0, 0.001)
        assertEquals(100.0, saved.baseImponible ?: 0.0, 0.001)
    }

    @Test
    fun `editar el total de una factura existente recalcula base y cuota sin bloquear guardado`() = runTest {
        val repo = mockk<com.gastos.repository.InvoiceRepository>()
        val existing = Invoice(
            id = 55L,
            fecha = 1_700_000_000_000L,
            proveedor = "Proveedor QA",
            tipo = InvoiceType.GASTO,
            moneda = "EUR",
            total = 121.0,
            baseImponible = 100.0,
            cuotaIva = 21.0,
            ivaPercent = 21.0,
            irpfPercent = 0.0
        )
        coEvery { repo.getInvoiceById(55L) } returns existing
        every { repo.getAllInvoices() } returns flowOf(listOf(existing))
        val captured = slot<Invoice>()
        io.mockk.coJustRun { repo.updateInvoice(capture(captured)) }
        val products = mockk<com.gastos.repository.ProductRepository>(relaxed = true)
        every { products.getProductsByInvoiceId(55L) } returns flowOf(emptyList())

        val vm = EditInvoiceViewModel(mockContext(), repo, products, mockk(relaxed = true), savedStateHandle = SavedStateHandle())
        val esLocale = java.util.Locale.forLanguageTag("es-ES")
        vm.loadInvoice(55L, esLocale)
        advanceUntilIdle()
        vm.updateTotal("242")
        vm.saveInvoice(esLocale)
        advanceUntilIdle()

        assertEquals(com.gastos.common.SaveState.Success, vm.uiState.value.saveState)
        assertEquals(242.0, captured.captured.total, 0.001)
        assertEquals(200.0, captured.captured.baseImponible ?: 0.0, 0.001)
        assertEquals(42.0, captured.captured.cuotaIva ?: 0.0, 0.001)
    }

    @Test
    fun `guardar factura manual con retencion IRPF y total neto 106 permite guardar y persiste desglose`() = runTest(dispatcher) {
        val locale = java.util.Locale.forLanguageTag("es-ES")
        val repo = mockk<com.gastos.repository.InvoiceRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        val captured = slot<Invoice>()
        coEvery { repo.insertInvoice(capture(captured)) } returns 77L
        val products = mockk<com.gastos.repository.ProductRepository>(relaxed = true)
        every { products.getProductsByInvoiceId(77L) } returns flowOf(emptyList())

        val vm = EditInvoiceViewModel(mockContext(), repo, products, mockk(relaxed = true), savedStateHandle = SavedStateHandle())
        vm.updateProveedor("Proveedor IRPF Neto")
        vm.updateTotal("106")
        vm.updateIvaPercent("21")
        vm.updateIrpfPercent("15")
        vm.updateBaseImponible("100")
        vm.updateCuotaIva("21")
        vm.saveInvoice(locale)
        advanceUntilIdle()

        assertEquals(com.gastos.common.SaveState.Success, vm.uiState.value.saveState)
        val saved = captured.captured
        assertEquals(106.0, saved.total, 0.001)
        assertEquals(100.0, saved.baseImponible ?: 0.0, 0.001)
        assertEquals(21.0, saved.cuotaIva ?: 0.0, 0.001)
        assertEquals(15.0, saved.irpfPercent, 0.001)
        assertEquals(15.0, saved.evidence?.document?.withholdingAmount ?: 0.0, 0.001)
    }

    @Test
    fun `guardar factura manual con IRPF y total inconsistente sigue rechazandose`() = runTest(dispatcher) {
        val locale = java.util.Locale.forLanguageTag("es-ES")
        val repo = mockk<com.gastos.repository.InvoiceRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        val products = mockk<com.gastos.repository.ProductRepository>(relaxed = true)

        val vm = EditInvoiceViewModel(mockContext(), repo, products, mockk(relaxed = true), savedStateHandle = SavedStateHandle())
        vm.updateProveedor("Proveedor Invalido")
        vm.updateTotal("999")
        vm.updateIvaPercent("21")
        vm.updateIrpfPercent("15")
        vm.updateBaseImponible("100")
        vm.updateCuotaIva("21")
        vm.saveInvoice(locale)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.saveState is com.gastos.common.SaveState.Error)
    }

    @Test
    fun `personal activity forces VAT deductible no`() = runTest(dispatcher) {
        val repo = mockk<com.gastos.repository.InvoiceRepository>(relaxed = true)
        val products = mockk<com.gastos.repository.ProductRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        val vm = EditInvoiceViewModel(mockContext(), repo, products, mockk(relaxed = true), savedStateHandle = SavedStateHandle())
        vm.updateActivityScope(FiscalActivity.PERSONAL)
        assertEquals(VatDeductible.NO.name, vm.form.value.vatDeductible)
        vm.updateVatDeductible(VatDeductible.YES)
        assertEquals(VatDeductible.NO.name, vm.form.value.vatDeductible)
    }

    @Test
    fun `business taxable suggests deductible yes and exempt forces no without losing base`() = runTest(dispatcher) {
        val repo = mockk<com.gastos.repository.InvoiceRepository>(relaxed = true)
        val products = mockk<com.gastos.repository.ProductRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        val vm = EditInvoiceViewModel(mockContext(), repo, products, mockk(relaxed = true), savedStateHandle = SavedStateHandle())
        val es = java.util.Locale.forLanguageTag("es-ES")
        vm.updateActivityScope(FiscalActivity.BUSINESS)
        vm.selectVatTreatment(TaxTreatment.TAXABLE, es)
        assertEquals(VatDeductible.YES.name, vm.form.value.vatDeductible)
        assertEquals("21", vm.form.value.ivaPercent)
        vm.updateTotal("100")
        vm.updateBaseImponible("100")
        vm.selectVatTreatment(TaxTreatment.EXEMPT, es)
        assertEquals(VatDeductible.NO.name, vm.form.value.vatDeductible)
        assertEquals("100", vm.form.value.baseImponible)
        assertEquals("", vm.form.value.ivaPercent)
    }

    @Test
    fun `exempt invoice saves informative base and zero quota`() = runTest(dispatcher) {
        val locale = java.util.Locale.forLanguageTag("es-ES")
        val repo = mockk<com.gastos.repository.InvoiceRepository>()
        val products = mockk<com.gastos.repository.ProductRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        coEvery { repo.insertInvoice(any()) } returns 12L
        val vm = EditInvoiceViewModel(mockContext(), repo, products, mockk(relaxed = true), savedStateHandle = SavedStateHandle())
        vm.updateProveedor("Proveedor")
        vm.updateTotal("100")
        vm.updateBaseImponible("100")
        vm.selectVatTreatment(TaxTreatment.EXEMPT, locale)
        vm.saveInvoice(locale)
        advanceUntilIdle()
        coVerify {
            repo.insertInvoice(match {
                it.vatTreatment == TaxTreatment.EXEMPT &&
                    it.baseImponible == 100.0 &&
                    it.cuotaIva == 0.0 &&
                    it.ivaPercent == null &&
                    it.vatDeductible == VatDeductible.NO
            })
        }
    }

    @Test
    fun `cambiar IRPF en factura exenta conserva la base informativa y la cuota cero`() = runTest(dispatcher) {
        val locale = java.util.Locale.forLanguageTag("es-ES")
        val repo = mockk<com.gastos.repository.InvoiceRepository>()
        val products = mockk<com.gastos.repository.ProductRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        val original = Invoice(
            id = 61L, fecha = 1L, proveedor = "Proveedor Exento", tipo = InvoiceType.GASTO,
            total = 100.0, baseImponible = 100.0, cuotaIva = 0.0, ivaPercent = null,
            irpfPercent = 0.0, vatTreatment = TaxTreatment.EXEMPT, vatDeductible = VatDeductible.NO
        )
        coEvery { repo.getInvoiceById(61L) } returns original
        val captured = slot<Invoice>()
        coEvery { repo.updateInvoice(capture(captured)) } returns Unit
        every { products.getProductsByInvoiceId(61L) } returns flowOf(emptyList())

        val vm = EditInvoiceViewModel(mockContext(), repo, products, mockk(relaxed = true), savedStateHandle = SavedStateHandle())
        vm.loadInvoice(61L, locale)
        advanceUntilIdle()
        assertEquals("100", vm.form.value.baseImponible)
        vm.updateIrpfPercent("15", locale)
        vm.saveInvoice(locale)
        advanceUntilIdle()

        assertEquals(com.gastos.common.SaveState.Success, vm.uiState.value.saveState)
        assertEquals(100.0, captured.captured.baseImponible ?: 0.0, 0.001)
        assertEquals(0.0, captured.captured.cuotaIva ?: 0.0, 0.001)
    }

    @Test
    fun `simplified and unknown entry kinds save documentKind and blank receptor NIF forces vatDeductible NO`() = runTest(dispatcher) {
        val locale = java.util.Locale.forLanguageTag("es-ES")
        val repo = mockk<com.gastos.repository.InvoiceRepository>(relaxed = true)
        val products = mockk<com.gastos.repository.ProductRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        val saved = mutableListOf<Invoice>()
        coEvery { repo.insertInvoice(capture(saved)) } returns 21L

        val vm = EditInvoiceViewModel(mockContext(), repo, products, mockk(relaxed = true), savedStateHandle = SavedStateHandle())
        vm.updateProveedor("Estación")
        vm.selectEntryKind(ExpenseEntryKind.FACTURA_SIMPLIFICADA, locale)
        vm.updateActivityScope(FiscalActivity.BUSINESS)
        vm.selectVatTreatment(TaxTreatment.TAXABLE, locale)
        vm.updateTotal("121")
        vm.updateNifReceptor("")
        vm.saveInvoice(locale)
        advanceUntilIdle()
        assertEquals(com.gastos.domain.model.InvoiceDocumentKind.SIMPLIFICADA_CON_NIF, saved.last().documentKind)
        assertEquals(VatDeductible.NO, saved.last().vatDeductible)

        val vmUnknown = EditInvoiceViewModel(mockContext(), repo, products, mockk(relaxed = true), savedStateHandle = SavedStateHandle())
        vmUnknown.updateProveedor("Antiguo")
        vmUnknown.selectEntryKind(ExpenseEntryKind.DESCONOCIDA, locale)
        vmUnknown.updateActivityScope(FiscalActivity.BUSINESS)
        vmUnknown.selectVatTreatment(TaxTreatment.TAXABLE, locale)
        vmUnknown.updateTotal("121")
        vmUnknown.updateNifReceptor("12345678Z")
        vmUnknown.saveInvoice(locale)
        advanceUntilIdle()
        assertEquals(com.gastos.domain.model.InvoiceDocumentKind.UNKNOWN, saved.last().documentKind)
        assertEquals(VatDeductible.NO, saved.last().vatDeductible)
    }

    @Test
    fun `loading invoice with documentKind UNKNOWN preserves DESCONOCIDA`() = runTest(dispatcher) {
        val locale = java.util.Locale.forLanguageTag("es-ES")
        val repo = mockk<com.gastos.repository.InvoiceRepository>()
        val products = mockk<com.gastos.repository.ProductRepository>(relaxed = true)
        val original = Invoice(
            id = 33L, fecha = 1L, proveedor = "Legacy", tipo = InvoiceType.GASTO,
            total = 121.0, ivaPercent = 21.0, irpfPercent = 0.0,
            documentKind = com.gastos.domain.model.InvoiceDocumentKind.UNKNOWN
        )
        coEvery { repo.getInvoiceById(33L) } returns original
        every { repo.getAllInvoices() } returns flowOf(listOf(original))
        coEvery { repo.updateInvoice(any()) } returns Unit
        val vm = EditInvoiceViewModel(mockContext(), repo, products, mockk(relaxed = true), savedStateHandle = SavedStateHandle())
        vm.loadInvoice(33L, locale)
        advanceUntilIdle()
        assertEquals(ExpenseEntryKind.DESCONOCIDA, vm.form.value.entryKind)
        vm.saveInvoice(locale)
        advanceUntilIdle()
        coVerify { repo.updateInvoice(match { it.documentKind == com.gastos.domain.model.InvoiceDocumentKind.UNKNOWN }) }
    }

    @Test
    fun `selecting vehicle category preselects 50 vat and 0 irpf unless manually overridden`() = runTest(dispatcher) {
        val locale = java.util.Locale.forLanguageTag("es-ES")
        val repo = mockk<com.gastos.repository.InvoiceRepository>(relaxed = true)
        val products = mockk<com.gastos.repository.ProductRepository>(relaxed = true)
        every { repo.getAllInvoices() } returns flowOf(emptyList())
        val saved = mutableListOf<Invoice>()
        coEvery { repo.insertInvoice(capture(saved)) } returns 44L

        val vm = EditInvoiceViewModel(mockContext(), repo, products, mockk(relaxed = true), savedStateHandle = SavedStateHandle())
        vm.selectCategory("Transporte", isCustomCategory = false)
        vm.selectSubcategory("Combustible", isCustom = false)
        assertEquals("50", vm.form.value.vatDeductiblePct)
        assertEquals("0", vm.form.value.irpfDeductiblePct)

        vm.selectSubcategory("Transporte público", isCustom = false)
        assertEquals("100", vm.form.value.vatDeductiblePct)
        assertEquals("100", vm.form.value.irpfDeductiblePct)

        vm.selectSubcategory("Combustible", isCustom = false)
        assertEquals("50", vm.form.value.vatDeductiblePct)
        assertEquals("0", vm.form.value.irpfDeductiblePct)

        vm.updateProveedor("Gasolinera")
        vm.updateTotal("60.50")
        vm.saveInvoice(locale)
        advanceUntilIdle()
        assertEquals(50, saved.last().vatDeductiblePct)
        assertEquals(0, saved.last().irpfDeductiblePct)

        val vmManual = EditInvoiceViewModel(mockContext(), repo, products, mockk(relaxed = true), savedStateHandle = SavedStateHandle())
        vmManual.updateDeductiblePercentages(100, 100)
        vmManual.selectCategory("Transporte", isCustomCategory = false)
        vmManual.selectSubcategory("Combustible", isCustom = false)
        assertEquals("100", vmManual.form.value.vatDeductiblePct)
        assertEquals("100", vmManual.form.value.irpfDeductiblePct)
    }
}
