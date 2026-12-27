package com.gastos.feature.incomes

import androidx.lifecycle.SavedStateHandle
import android.content.Context
import com.gastos.common.SaveState
import com.gastos.common.TaxFormRow
import com.gastos.domain.model.*
import com.gastos.repository.IncomeRepository
import com.gastos.feature.backup.SheetsSyncManager
import io.mockk.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
import java.util.Locale

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class EditIncomeSaveRegressionTest {
    private val dispatcher = StandardTestDispatcher()
    private val context = mockk<Context> {
        every { getString(any()) } returns "Validation failed"
        every { getString(any(), any()) } returns "Save failed"
    }
    private val repo = mockk<IncomeRepository>(relaxed = true) {
        every { getAllIncomes() } returns flowOf(emptyList())
    }
    private val sync = mockk<SheetsSyncManager>(relaxed = true)
    private val es = Locale.forLanguageTag("es-ES")
    @Before fun before() { Dispatchers.setMain(dispatcher) }
    @After fun after() { Dispatchers.resetMain() }
    @Test fun `issued invoice editing preserves multiple taxes and blocks inconsistent totals`() = runTest(dispatcher) {
        val taxes = listOf(DocumentTax("GST", 5.0, 100.0, 5.0, TaxTreatment.TAXABLE), DocumentTax("PST", 7.0, 100.0, 7.0, TaxTreatment.TAXABLE))
        val original = Income(id = 1, fecha = 1, concepto = "Synthetic", monto = 112.0, moneda = "CAD", taxes = taxes, ivaPercent = null,
            evidence = DocumentEvidence(ScannedDocument(kind = "factura_emitida", taxBase = 100.0, vatAmount = 12.0, taxes = taxes)))
        coEvery { repo.getIncomeById(1) } returns original
        val vm = EditIncomeViewModel(context, repo, sync, savedStateHandle = SavedStateHandle())
        vm.loadIncome(1, es); advanceUntilIdle()
        assertEquals("", vm.form.value.ivaPercent)
        vm.updateActivityScope(FiscalActivity.BUSINESS)
        vm.updateMonto("100")
        vm.updateTaxes(listOf(TaxFormRow(name = "GST", rate = "5", base = "100", amount = "99")))
        vm.saveIncome(es); advanceUntilIdle()
        assertTrue(vm.uiState.value.saveState is SaveState.Error)
        coVerify(exactly = 0) { repo.updateIncome(any()) }
        vm.updateTaxes(taxes.map { TaxFormRow.from(it, es) })
        vm.updateConcepto("Edited"); vm.saveIncome(es); advanceUntilIdle()
        assertEquals(SaveState.Success, vm.uiState.value.saveState)
        coVerify { repo.updateIncome(match { it.taxes == taxes && it.ivaPercent == null && it.evidence!!.document.vatAmount == 12.0 }) }
    }

    @Test fun `invalid percentage and database failure preserve entered values`() = runTest(dispatcher) {
        val vm=EditIncomeViewModel(context,repo,sync, savedStateHandle = SavedStateHandle())
        vm.updateConcepto("Synthetic")
        vm.updateMonto("12,50")
        vm.updateIvaPercent("150")
        vm.saveIncome(es)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.saveState is SaveState.Error)
        assertEquals("12,50",vm.form.value.monto)
        coVerify(exactly=0) { repo.insertIncome(any()) }
        vm.updateIvaPercent("4")
        coEvery { repo.insertIncome(any()) } throws java.io.IOException("disk failure")
        vm.saveIncome(es)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.saveState is SaveState.Error)
        assertEquals("Synthetic",vm.form.value.concepto)
        assertEquals("4",vm.form.value.ivaPercent)
    }
    @Test fun `comma amount is persisted once even after double tap and remote failure`() = runTest(dispatcher) {
        coEvery { repo.insertIncome(any()) } returns 4L
        coEvery { sync.upsertIncome(any()) } throws java.io.IOException("offline")
        val vm=EditIncomeViewModel(context,repo,sync, savedStateHandle = SavedStateHandle())
        vm.updateConcepto("Synthetic"); vm.updateMonto("1.234,50")
        vm.saveIncome(es); vm.saveIncome(es)
        advanceUntilIdle()
        assertEquals(SaveState.Success,vm.uiState.value.saveState)
        coVerify(exactly=1) { repo.insertIncome(match { it.monto==1234.5 && it.ivaPercent==0.0 }) }
        vm.saveIncome(es)
        coVerify(exactly=1) { repo.insertIncome(any()) }
    }
    @Test fun `editing preserves image identity and actual tax`() = runTest(dispatcher) {
        val original=Income(id=1,fecha=1,concepto="Synthetic",monto=110.5,ivaPercent=10.0,
            driveFileId="file",driveAccountId="account",imagenUri="local")
        coEvery { repo.getIncomeById(1) } returns original
        val vm=EditIncomeViewModel(context,repo,sync, savedStateHandle = SavedStateHandle())
        vm.loadIncome(1,es); advanceUntilIdle()
        assertEquals("110,5",vm.form.value.monto)
        assertEquals("10",vm.form.value.ivaPercent)
        vm.updateConcepto("Edited"); vm.saveIncome(es); advanceUntilIdle()
        coVerify { repo.updateIncome(match { it.documentUuid==original.documentUuid && it.driveFileId=="file" && it.ivaPercent==10.0 }) }
    }

    @Test fun `all setters ignore edits while local save is pending`() = runTest(dispatcher) {
        val stored = kotlinx.coroutines.CompletableDeferred<Long>()
        coEvery { repo.insertIncome(any()) } coAnswers { stored.await() }
        val vm = EditIncomeViewModel(context, repo, sync, savedStateHandle = SavedStateHandle())
        vm.updateConcepto("Initial"); vm.updateMonto("20")
        vm.saveIncome(es); runCurrent()
        assertTrue(vm.uiState.value.isSaving)
        vm.updateConcepto("Lost edit"); vm.updateMonto("999"); vm.updateDocumentField("kind", "nomina")
        vm.selectCategory("Changed", true); vm.addTax(es)
        assertEquals("Initial", vm.form.value.concepto)
        assertEquals("20", vm.form.value.monto)
        assertTrue(vm.form.value.taxes.isEmpty())
        stored.complete(7L); advanceUntilIdle()
        coVerify(exactly = 1) { repo.insertIncome(match { it.concepto == "Initial" && it.monto == 20.0 }) }
    }
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class EditIncomeFiscalBaseTest {
    private val dispatcher = StandardTestDispatcher()
    private val context = mockk<Context> {
        every { getString(any()) } returns "Validation failed"
        every { getString(any(), any()) } returns "Save failed"
    }
    private val repo = mockk<IncomeRepository>(relaxed = true) {
        every { getAllIncomes() } returns flowOf(emptyList())
    }
    private val sync = mockk<SheetsSyncManager>(relaxed = true)
    private val es = Locale.forLanguageTag("es-ES")
    @Before fun before() { Dispatchers.setMain(dispatcher) }
    @After fun after() { Dispatchers.resetMain() }

    @Test fun `T1 autonomo income saves base VAT and withholding and feeds 130 correctly`() = runTest(dispatcher) {
        coEvery { repo.insertIncome(any()) } returns 1L
        val vm = EditIncomeViewModel(context, repo, sync, savedStateHandle = SavedStateHandle())
        vm.updateConcepto("Cliente")
        vm.updateActivityScope(com.gastos.domain.model.FiscalActivity.BUSINESS)
        vm.updateMonto("1000")
        vm.updateIvaPercent("21")
        vm.updateIrpfPercent("15")
        vm.saveIncome(es)
        advanceUntilIdle()
        assertEquals(SaveState.Success, vm.uiState.value.saveState)
        val saved = slot<Income>()
        coVerify { repo.insertIncome(capture(saved)) }
        val income = saved.captured
        assertEquals(TaxTreatment.TAXABLE, income.vatTreatment)
        assertEquals(1_060.0, income.monto, 0.001)
        assertEquals(1_000.0, income.evidence!!.document.taxBase!!, 0.001)
        assertEquals(210.0, income.evidence!!.document.vatAmount!!, 0.001)
        assertEquals(150.0, income.evidence!!.document.withholdingAmount!!, 0.001)
        assertFalse(income.needsBaseReview)

        val result = com.gastos.feature.backup.SpanishFiscalEngine.calculate(
            2026, 1, emptyList(), listOf(income.copy(fecha = 1_767_225_600_000L))
        )
        assertEquals(java.math.BigDecimal("1000.00"), result.v130.income01)
        assertEquals(java.math.BigDecimal("150.00"), result.v130.withholdings06)
        assertEquals(java.math.BigDecimal("50.00"), result.v130.result07)
    }

    private fun legacyPendingIncome() = Income(
        id = 1, fecha = 1, concepto = "Ingreso antiguo", monto = 121.0, ivaPercent = 21.0,
        activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
        withholdingState = WithholdingState.KNOWN, needsBaseReview = true
    )

    @Test fun `pending legacy income keeps review until base is confirmed and then stores it`() = runTest(dispatcher) {
        val original = legacyPendingIncome()
        coEvery { repo.getIncomeById(1) } returns original
        val vm = EditIncomeViewModel(context, repo, sync, savedStateHandle = SavedStateHandle())
        vm.loadIncome(1, es); advanceUntilIdle()
        assertTrue(vm.uiState.value.needsBaseReview)
        assertEquals("121", vm.form.value.monto)

        vm.updateConcepto("Revisado"); vm.saveIncome(es); advanceUntilIdle()
        assertEquals(SaveState.Success, vm.uiState.value.saveState)

        val reopened = EditIncomeViewModel(context, repo, sync, savedStateHandle = SavedStateHandle())
        reopened.loadIncome(1, es); advanceUntilIdle()
        assertTrue(reopened.uiState.value.needsBaseReview)
        reopened.updateTaxBase("100"); reopened.saveIncome(es); advanceUntilIdle()
        assertEquals(SaveState.Success, reopened.uiState.value.saveState)

        val updated = mutableListOf<Income>()
        coVerify(exactly = 2) { repo.updateIncome(capture(updated)) }
        assertTrue(updated[0].needsBaseReview)
        assertNull(updated[0].evidence?.document?.taxBase)
        assertFalse(updated[1].needsBaseReview)
        assertEquals(100.0, updated[1].evidence!!.document.taxBase!!, 0.001)
        assertEquals(121.0, updated[1].monto, 0.001)
        assertFalse(reopened.uiState.value.needsBaseReview)
    }

    @Test fun `tax breakdown confirms the base and clears review`() = runTest(dispatcher) {
        coEvery { repo.getIncomeById(1) } returns legacyPendingIncome()
        val vm = EditIncomeViewModel(context, repo, sync, savedStateHandle = SavedStateHandle())
        vm.loadIncome(1, es); advanceUntilIdle()
        vm.updateTaxes(listOf(TaxFormRow(name = "IVA", rate = "21", base = "100", amount = "21", effect = TaxEffect.CHARGE)))
        vm.saveIncome(es); advanceUntilIdle()
        assertEquals(SaveState.Success, vm.uiState.value.saveState)
        val saved = slot<Income>()
        coVerify { repo.updateIncome(capture(saved)) }
        assertFalse(saved.captured.needsBaseReview)
        assertEquals(100.0, saved.captured.evidence!!.document.taxBase!!, 0.001)
    }

    @Test fun `business income with tax breakdown treats the main amount as base and computes the total`() = runTest(dispatcher) {
        coEvery { repo.insertIncome(any()) } returns 9L
        val vm = EditIncomeViewModel(context, repo, sync, savedStateHandle = SavedStateHandle())
        vm.updateConcepto("Cliente con IVA")
        vm.updateActivityScope(FiscalActivity.BUSINESS)
        vm.updateMonto("1000")
        vm.updateTaxes(listOf(TaxFormRow(name = "IVA", rate = "21", base = "1000", amount = "210", effect = TaxEffect.CHARGE)))
        vm.saveIncome(es); advanceUntilIdle()
        assertEquals(SaveState.Success, vm.uiState.value.saveState)
        val saved = slot<Income>()
        coVerify { repo.insertIncome(capture(saved)) }
        assertEquals(1_210.0, saved.captured.monto, 0.001)
        assertEquals(1_000.0, saved.captured.evidence!!.document.taxBase!!, 0.001)
    }

    @Test fun `unknown fiscal classifications survive a round trip through the editor`() = runTest(dispatcher) {
        val original = legacyPendingIncome().copy(
            activityScope = FiscalActivity.UNKNOWN,
            vatTreatment = TaxTreatment.UNKNOWN,
            withholdingState = WithholdingState.UNKNOWN
        )
        coEvery { repo.getIncomeById(1) } returns original
        val vm = EditIncomeViewModel(context, repo, sync, savedStateHandle = SavedStateHandle())
        vm.loadIncome(1, es); advanceUntilIdle()
        assertEquals(FiscalActivity.UNKNOWN.name, vm.form.value.activityScope)
        assertEquals(TaxTreatment.UNKNOWN.name, vm.form.value.vatTreatment)
        assertEquals(WithholdingState.UNKNOWN.name, vm.form.value.withholdingState)
        vm.saveIncome(es); advanceUntilIdle()
        val saved = slot<Income>()
        coVerify { repo.updateIncome(capture(saved)) }
        assertEquals(FiscalActivity.UNKNOWN, saved.captured.activityScope)
        assertEquals(TaxTreatment.UNKNOWN, saved.captured.vatTreatment)
        assertEquals(WithholdingState.UNKNOWN, saved.captured.withholdingState)
        assertTrue(saved.captured.needsBaseReview)
    }

    @Test fun `pending legacy income with tax breakdown keeps primary field as collected monto`() = runTest(dispatcher) {
        coEvery { repo.getIncomeById(1) } returns legacyPendingIncome()
        val vm = EditIncomeViewModel(context, repo, sync, savedStateHandle = SavedStateHandle())
        vm.loadIncome(1, es); advanceUntilIdle()
        assertTrue(vm.uiState.value.needsBaseReview)
        vm.updateTaxes(listOf(TaxFormRow(name = "IVA", rate = "21", base = "200", amount = "42", effect = TaxEffect.CHARGE)))
        vm.updateMonto("242")
        vm.saveIncome(es); advanceUntilIdle()
        assertEquals(SaveState.Success, vm.uiState.value.saveState)
        val saved = slot<Income>()
        coVerify { repo.updateIncome(capture(saved)) }
        assertEquals(242.0, saved.captured.monto, 0.001)
        assertEquals(200.0, saved.captured.evidence!!.document.taxBase!!, 0.001)
        assertFalse(saved.captured.needsBaseReview)
    }
}
