package com.gastos.feature.incomes

import androidx.lifecycle.SavedStateHandle
import android.content.Context
import com.gastos.domain.model.DocumentEvidence
import com.gastos.domain.model.DocumentTax
import com.gastos.domain.model.Income
import com.gastos.domain.model.ScannedDocument
import com.gastos.domain.model.TaxEffect
import com.gastos.domain.model.TaxTreatment
import com.gastos.feature.backup.SheetsSyncManager
import com.gastos.repository.IncomeRepository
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
import org.junit.Before
import org.junit.Test
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class EditIncomeIrpfChipTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `selecting 0 percent IRPF chip clears stale withholding tax rows and amount`() = runTest(dispatcher) {
        val existing = Income(
            id = 5L,
            fecha = 1_700_000_000_000L,
            concepto = "Cliente A",
            monto = 1000.0,
            moneda = "EUR",
            taxes = listOf(
                DocumentTax("IRPF", 15.0, 1000.0, 150.0, TaxTreatment.TAXABLE, TaxEffect.WITHHOLDING)
            ),
            evidence = DocumentEvidence(
                ScannedDocument(
                    total = 1000.0,
                    taxBase = 1000.0,
                    withholdingAmount = 150.0,
                    withholdingPercent = 15.0
                )
            )
        )
        val context = mockk<Context>(relaxed = true)
        val repo = mockk<IncomeRepository>(relaxed = true)
        every { repo.getAllIncomes() } returns flowOf(listOf(existing))
        coEvery { repo.getIncomeById(5L) } returns existing
        val sheets = mockk<SheetsSyncManager>(relaxed = true)

        val vm = EditIncomeViewModel(context, repo, sheets, savedStateHandle = SavedStateHandle())
        val es = Locale.forLanguageTag("es-ES")
        vm.loadIncome(5L, es)
        advanceUntilIdle()

        vm.selectIrpfPreset(0.0)
        vm.saveIncome(es)
        advanceUntilIdle()

        coVerify(exactly = 1) {
            repo.updateIncome(match {
                it.taxes.none { t -> t.effect == TaxEffect.WITHHOLDING } &&
                    it.evidence?.document?.withholdingPercent == 0.0 &&
                    it.evidence?.document?.withholdingAmount == null
            })
        }
    }
}
