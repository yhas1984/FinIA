package com.gastos.feature.incomes

import androidx.lifecycle.SavedStateHandle
import android.content.Context
import com.gastos.domain.model.listEntry
import app.cash.turbine.test
import com.gastos.domain.model.Income
import com.gastos.feature.backup.SheetsSyncManager
import com.gastos.repository.CurrencyPreference
import com.gastos.repository.ExchangeRateProvider
import com.gastos.repository.IncomeRepository
import com.gastos.storage.InvoiceImageStorage
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class IncomesViewModelTest {

    private fun income(id: Long, monto: Double, moneda: String) =
        Income(
            id = id,
            fecha = 1L,
            concepto = "C$id",
            monto = monto,
            moneda = moneda
        )

    private fun newViewModel(
        incomes: List<Income>,
        rates: Map<String, Double> = mapOf("EUR" to 1.0),
        defaultCurrency: String = "EUR"
    ): IncomesViewModel {
        val repo = mockk<IncomeRepository>()
        every { repo.getAllIncomes() } returns flowOf(incomes)
        every { repo.observeListEntries() } returns flowOf(incomes.map { it.listEntry() })
        val exchange = mockk<ExchangeRateProvider>()
        every { exchange.rates } returns MutableStateFlow(rates)
        every { exchange.lastUpdated } returns MutableStateFlow<Long?>(null)
        every { exchange.convert(any(), any(), any()) } answers {
            val amount = firstArg<Double>()
            val from = secondArg<String>().uppercase()
            val to = thirdArg<String>().uppercase()
            val rFrom = rates[from] ?: return@answers null
            val rTo = rates[to] ?: return@answers null
            amount * rTo / rFrom
        }
        val currency = mockk<CurrencyPreference>()
        every { currency.defaultCurrency } returns MutableStateFlow(defaultCurrency)
        val sync = mockk<SheetsSyncManager>(relaxed = true)
        val imageStorage = mockk<InvoiceImageStorage>(relaxed = true)
        val context = mockk<Context>()
        return IncomesViewModel(context, repo, sync, exchange, currency, mockk(relaxed = true), imageStorage, savedStateHandle = SavedStateHandle())
    }

    @Test
    fun `recomputeTotal excluye ingresos sin tasa`() = runTest(UnconfinedTestDispatcher()) {
        val incomes = listOf(
            income(1, 100.0, "EUR"),
            income(2, 50.0, "USD")
        )
        val vm = newViewModel(incomes, rates = mapOf("EUR" to 1.0))

        vm.uiState.test {
            var state = awaitItem()
            while (state.isLoading || state.incomes.isEmpty()) {
                state = awaitItem()
            }
            assertEquals(100.0, state.totalIngresosConvertido!!, 0.001)
            cancelAndConsumeRemainingEvents()
        }
    }

    @Test
    fun `recomputeTotal convierte cuando hay tasas`() = runTest(UnconfinedTestDispatcher()) {
        val incomes = listOf(
            income(1, 100.0, "EUR"),
            income(2, 100.0, "USD")
        )
        val vm = newViewModel(incomes, rates = mapOf("EUR" to 1.0, "USD" to 0.5))

        vm.uiState.test {
            var state = awaitItem()
            while (state.isLoading || state.incomes.isEmpty()) {
                state = awaitItem()
            }
            // Tasas: 1 USD = 1 EUR y 1 USD = 0.5 USD-test.
            // 100 USD-test = 200 EUR; total = 300 EUR.
            assertEquals(300.0, state.totalIngresosConvertido!!, 0.001)
            cancelAndConsumeRemainingEvents()
        }
    }

    @Test
    fun `recomputeTotal devuelve null si TODOS los ingresos carecen de tasa`() =
        runTest(UnconfinedTestDispatcher()) {
            val incomes = listOf(income(1, 50.0, "USD"))
            val vm = newViewModel(incomes, rates = mapOf("EUR" to 1.0))

            vm.uiState.test {
                var state = awaitItem()
                while (state.isLoading || state.incomes.isEmpty()) {
                    state = awaitItem()
                }
                assertNull(state.totalIngresosConvertido)
                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `filterByCategory keeps only matching incomes`() = runTest(UnconfinedTestDispatcher()) {
        val incomes = listOf(
            income(1, 100.0, "EUR").copy(categoria = "Nómina"),
            income(2, 50.0, "EUR").copy(categoria = "nomina"),
            income(3, 20.0, "EUR").copy(categoria = null)
        )
        val vm = newViewModel(incomes)

        vm.filterByCategory("Nómina")

        vm.uiState.test {
            var state = awaitItem()
            while (state.isLoading || state.incomes.size != 2) {
                state = awaitItem()
            }
            assertEquals(150.0, state.totalIngresosConvertido!!, 0.001)
            assertEquals(true, state.hasAnyIncomes)
            cancelAndConsumeRemainingEvents()
        }
    }

    @Test
    fun `empty category filter keeps controls available without loading`() = runTest(UnconfinedTestDispatcher()) {
        val incomes = listOf(
            income(1, 100.0, "EUR").copy(categoria = "Nómina")
        )
        val vm = newViewModel(incomes)

        vm.filterByCategory("Honorarios")

        vm.uiState.test {
            var state = awaitItem()
            while (
                state.selectedCategoryFilter != "Honorarios" ||
                state.incomes.isNotEmpty() ||
                state.totalIngresosConvertido != 0.0
            ) {
                state = awaitItem()
            }
            assertEquals(true, state.hasAnyIncomes)
            assertEquals(false, state.isLoading)
            assertEquals(true, state.availableCategories.contains("Honorarios"))
            cancelAndConsumeRemainingEvents()
        }
    }

    @Test fun `search pages all matching transactions while total includes offscreen rows`() = runTest(UnconfinedTestDispatcher()) {
        val rows = (1L..125L).map { income(it, 1.0, "EUR").copy(concepto = "Café Example $it", notas = "Trabajo", documentUuid = "row-$it") }
        val vm = newViewModel(rows)
        vm.uiState.test {
            var state = awaitItem()
            while (state.isLoading) state = awaitItem()
            assertEquals(50, state.incomes.size)
            assertEquals(125, state.matchingCount)
            assertEquals(125.0, state.totalIngresosConvertido!!, .001)
            vm.search("CAFE trabajo")
            do { state = awaitItem() } while (state.query != "CAFE trabajo" || state.matchingCount != 125)
            vm.loadMore()
            do { state = awaitItem() } while (state.incomes.size != 100)
            assertEquals(125.0, state.totalIngresosConvertido!!, .001)
            vm.search("does not exist")
            do { state = awaitItem() } while (state.query != "does not exist" || state.matchingCount != 0)
            assertEquals(0.0, state.totalIngresosConvertido!!, .001)
            vm.clearFilters()
            do { state = awaitItem() } while (state.matchingCount != 125 || state.incomes.size != 50)
            cancelAndConsumeRemainingEvents()
        }
    }
}
