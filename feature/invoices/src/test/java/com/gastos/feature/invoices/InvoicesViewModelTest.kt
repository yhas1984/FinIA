package com.gastos.feature.invoices

import androidx.lifecycle.SavedStateHandle
import android.content.Context
import com.gastos.domain.model.listEntry
import app.cash.turbine.test
import com.gastos.domain.model.Invoice
import com.gastos.domain.model.InvoiceType
import com.gastos.feature.backup.SheetsSyncManager
import com.gastos.feature.backup.InvoiceDriveService
import com.gastos.repository.CurrencyPreference
import com.gastos.repository.ExchangeRateProvider
import com.gastos.repository.InvoiceRepository
import com.gastos.repository.PremiumStatusProvider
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
class InvoicesViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()

    private fun invoice(id: Long, total: Double, moneda: String, tipo: InvoiceType = InvoiceType.GASTO) =
        Invoice(
            id = id,
            fecha = 1L,
            proveedor = "P$id",
            tipo = tipo,
            moneda = moneda,
            total = total
        )

    private fun newViewModel(
        invoices: List<Invoice>,
        rates: Map<String, Double> = mapOf("EUR" to 1.0),
        defaultCurrency: String = "EUR"
    ): InvoicesViewModel {
        val repo = mockk<InvoiceRepository>()
        every { repo.getAllInvoices() } returns flowOf(invoices)
        every { repo.observeListEntries() } returns flowOf(invoices.map { it.listEntry() })
        every { repo.getInvoicesByType(any()) } returns flowOf(invoices)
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
        val drive = mockk<InvoiceDriveService>(relaxed = true)
        val imageStorage = mockk<InvoiceImageStorage>(relaxed = true)
        val premium = mockk<PremiumStatusProvider>()
        every { premium.isPremium } returns MutableStateFlow(false)
        val context = mockk<Context>()
        return InvoicesViewModel(context, repo, sync, exchange, currency, drive, imageStorage, premium, savedStateHandle = SavedStateHandle())
    }

    @Test fun `selecting the active type does not start an endless loading state`() = runTest(dispatcher) {
        val vm = newViewModel(listOf(invoice(1, 10.0, "EUR")))
        vm.uiState.test {
            var state = awaitItem()
            while (state.isLoading) state = awaitItem()
            vm.filterByType(null)
            org.junit.Assert.assertFalse(vm.uiState.value.isLoading)
            vm.filterByType(InvoiceType.GASTO)
            while (vm.uiState.value.isLoading) awaitItem()
            vm.filterByType(InvoiceType.GASTO)
            org.junit.Assert.assertFalse(vm.uiState.value.isLoading)
            cancelAndConsumeRemainingEvents()
        }
    }

    @Test
    fun `recomputeTotal excluye gastos sin tasa`() = runTest(dispatcher) {
        val invoices = listOf(
            invoice(1, 100.0, "EUR"),
            invoice(2, 50.0, "USD")
        )
        val vm = newViewModel(invoices, rates = mapOf("EUR" to 1.0))

        vm.uiState.test {
            // Se omite el state inicial (isLoading=true) y se esperan las
            // actualizaciones hasta llegar al estado estable con totales.
            var state = awaitItem()
            while (state.isLoading || state.invoices.isEmpty()) {
                state = awaitItem()
            }
            // USD no tiene tasa → no se suma.
            assertEquals(100.0, state.totalGastosConvertido!!, 0.001)
            assertEquals("EUR", state.defaultCurrency)
            cancelAndConsumeRemainingEvents()
        }
    }

    @Test
    fun `filterByCategory keeps visible total and uncategorized option`() = runTest(dispatcher) {
        val invoices = listOf(
            invoice(1, 100.0, "EUR").copy(categoria = "Alimentación"),
            invoice(2, 50.0, "EUR").copy(categoria = null),
            invoice(3, 25.0, "EUR").copy(categoria = "alimentacion")
        )
        val vm = newViewModel(invoices)

        vm.filterByCategory("Alimentación")

        vm.uiState.test {
            var state = awaitItem()
            while (state.isLoading || state.invoices.size != 2) {
                state = awaitItem()
            }
            assertEquals(125.0, state.totalGastosConvertido!!, 0.001)
            assertEquals(true, state.hasAnyInvoices)
            assertEquals(true, state.availableCategories.contains("Alimentación"))
            cancelAndConsumeRemainingEvents()
        }
    }

    @Test
    fun `empty category filter keeps controls available without loading`() = runTest(dispatcher) {
        val invoices = listOf(
            invoice(1, 100.0, "EUR").copy(categoria = "Alimentación")
        )
        val vm = newViewModel(invoices)

        vm.filterByCategory("Transporte")

        vm.uiState.test {
            var state = awaitItem()
            while (
                state.selectedCategoryFilter != "Transporte" ||
                state.invoices.isNotEmpty() ||
                state.totalGastosConvertido != 0.0
            ) {
                state = awaitItem()
            }
            assertEquals(true, state.hasAnyInvoices)
            assertEquals(false, state.isLoading)
            assertEquals(true, state.availableCategories.contains("Transporte"))
            cancelAndConsumeRemainingEvents()
        }
    }

    @Test
    fun `recomputeTotal convierte cuando hay tasas`() = runTest(dispatcher) {
        val invoices = listOf(
            invoice(1, 100.0, "EUR"),
            invoice(2, 100.0, "USD")
        )
        val vm = newViewModel(invoices, rates = mapOf("EUR" to 1.0, "USD" to 0.9))

        vm.uiState.test {
            var state = awaitItem()
            while (state.isLoading || state.invoices.isEmpty()) {
                state = awaitItem()
            }
            // Tasas: 1 USD = 1 EUR y 1 USD = 0.9 USD-test.
            // 100 USD-test = 111.11 EUR; total = 211.11 EUR.
            assertEquals(211.111, state.totalGastosConvertido!!, 0.001)
            cancelAndConsumeRemainingEvents()
        }
    }

    @Test
    fun `recomputeTotal devuelve null si TODOS los gastos carecen de tasa`() = runTest(dispatcher) {
        val invoices = listOf(invoice(1, 50.0, "USD"))
        val vm = newViewModel(invoices, rates = mapOf("EUR" to 1.0))

        vm.uiState.test {
            var state = awaitItem()
            while (state.isLoading || state.invoices.isEmpty()) {
                state = awaitItem()
            }
            assertNull(state.totalGastosConvertido)
            cancelAndConsumeRemainingEvents()
        }
    }

    @Test
    fun `recomputeTotal suma cero cuando no hay gastos`() = runTest(dispatcher) {
        val invoices = listOf(
            invoice(1, 50.0, "EUR", tipo = InvoiceType.INGRESO)
        )
        val vm = newViewModel(invoices)

        vm.uiState.test {
            var state = awaitItem()
            while (state.isLoading || state.invoices.isEmpty()) {
                state = awaitItem()
            }
            assertEquals(0.0, state.totalGastosConvertido!!, 0.001)
            cancelAndConsumeRemainingEvents()
        }
    }
    @Test fun `period selection uses the same rows for partial total and reset restores all rows`() = runTest(dispatcher) {
        val jan = java.time.LocalDate.parse("2026-01-15").atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val feb = java.time.LocalDate.parse("2026-02-15").atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val vm = newViewModel(listOf(invoice(1, 10.0, "EUR").copy(fecha = jan), invoice(2, 20.0, "EUR").copy(fecha = feb), invoice(3, 30.0, "USD").copy(fecha = feb)))
        vm.filterByPeriod(feb, feb)
        vm.uiState.test {
            var state = awaitItem()
            while (state.isLoading || state.invoices.size != 2) state = awaitItem()
            assertEquals(20.0, state.totalGastosConvertido!!, 0.001)
            assertEquals(2, state.conversion!!.recordCount)
            assertEquals(1, state.conversion.excluded.size)
            vm.filterByPeriod(null, null)
            while (vm.uiState.value.invoices.size != 3) awaitItem()
            assertEquals(30.0, vm.uiState.value.totalGastosConvertido!!, 0.001)
            cancelAndConsumeRemainingEvents()
        }
    }


    @Test fun `search pages all matching transactions while total includes offscreen rows`() = runTest(UnconfinedTestDispatcher()) {
        val rows = (1L..125L).map { invoice(it, 1.0, "EUR").copy(proveedor = "Café Example $it", notas = "Trabajo", documentUuid = "row-$it") }
        val vm = newViewModel(rows)
        vm.uiState.test {
            var state = awaitItem()
            while (state.isLoading) state = awaitItem()
            assertEquals(50, state.invoices.size)
            assertEquals(125, state.matchingCount)
            assertEquals(125.0, state.totalGastosConvertido!!, .001)
            vm.search("CAFE trabajo")
            do { state = awaitItem() } while (state.query != "CAFE trabajo" || state.matchingCount != 125)
            vm.loadMore()
            do { state = awaitItem() } while (state.invoices.size != 100)
            assertEquals(125.0, state.totalGastosConvertido!!, .001)
            vm.search("does not exist")
            do { state = awaitItem() } while (state.query != "does not exist" || state.matchingCount != 0)
            assertEquals(0.0, state.totalGastosConvertido!!, .001)
            vm.clearFilters()
            do { state = awaitItem() } while (state.matchingCount != 125 || state.invoices.size != 50)
            cancelAndConsumeRemainingEvents()
        }
    }
}
