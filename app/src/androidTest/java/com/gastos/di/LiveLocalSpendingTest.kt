package com.gastos.di

import android.content.Context
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gastos.domain.model.ChatMessageRecord
import com.gastos.domain.model.Invoice
import com.gastos.domain.model.InvoiceType
import com.gastos.domain.model.Product
import com.gastos.feature.chatbot.ChatMessage
import com.gastos.feature.chatbot.ChatbotViewModel
import com.gastos.feature.chatbot.R
import com.gastos.repository.BackupDataset
import java.text.NumberFormat
import java.time.YearMonth
import java.time.ZoneId
import java.util.Currency
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real chat and Room repositories in the existing independent workbook, without a model key. */
@RunWith(AndroidJUnit4::class)
class LiveLocalSpendingTest : OptionalDeviceTest() {
    @Test fun monthlyAndItemAmountsComeFromReceipts(): Unit = runBlocking(Dispatchers.IO) {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("liveSheetsAudit") == "true" && args.getString("existingOnly") == "true")
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        testApp(context)
        val ledger: IndependentLedger = checkNotNull(isolated)
        val original: BackupDataset = ledger.snapshots().snapshot()
        val transfer: PlaySpendingFixture? = args.getString("playFixtureId")?.let { id ->
            PlaySpendingFixture(ledger, id).also { it.verifyBaseline(original) }
        }
        val owner: ViewModelStoreOwner = object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore = ViewModelStore()
        }
        try {
            ledger.snapshots().replaceAll(receipts(original))
            ledger.export()
            transfer?.writeVerifiedArchive()
            val before: BackupDataset = ledger.snapshots().financialSnapshot()
            check(!ledger.reader().isConfigured())
            val chat: ChatbotViewModel = withContext(Dispatchers.Main) {
                ledger.models(owner)[ChatbotViewModel::class.java]
            }
            withTimeout(10_000) { chat.uiState.first { !it.isProcessing && !it.isRestoringHistory } }
            val money: NumberFormat = NumberFormat.getCurrencyInstance(context.resources.configuration.locales[0])
                .apply { currency = Currency.getInstance("EUR") }
            suspend fun ask(text: String, expected: Double) {
                withContext(Dispatchers.Main) { chat.sendMessage(text) }
                val result: ChatMessage.AI = withTimeout(10_000) {
                    chat.uiState.first { !it.isProcessing }.messages.last() as ChatMessage.AI
                }
                check(context.getString(R.string.chatbot_report_total_line, money.format(expected)) in result.text) {
                    "Unexpected synthetic expense total for $text"
                }
                withTimeout(10_000) {
                    while (ledger.snapshots().snapshot().commandOperations.any { it.status == "PENDING" }) {
                        kotlinx.coroutines.delay(25)
                    }
                }
            }
            ask("cuanto he gastado este mes?", 9.40)
            ask("mi gasto de este mes", 9.40)
            ask("¿Cuál es el total de mis gastos este mes?", 9.40)
            ask("cuanto gaste en banana este mes.", 3.35)
            ask("¿Cuánto he gastado este mes en bananas?", 3.35)
            ask("¿Cuánto gasté en banana el mes pasado?", 40.0)
            check(before == ledger.snapshots().financialSnapshot())
            val messages: List<ChatMessageRecord> = ledger.snapshots().snapshot().chatMessages
            check(messages.count { it.role == "model" && !it.includeInContext } == 6)
            ledger.verifyDestination()
        } finally {
            withContext(Dispatchers.Main) { owner.viewModelStore.clear() }
            ledger.verifyDestination()
            ledger.snapshots().replaceAll(original)
            ledger.export()
            ledger.verifyDestination()
            transfer?.verifyBaseline(original)
        }
    }

    private fun receipts(original: BackupDataset): BackupDataset {
        val start: Long = YearMonth.now().atDay(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val first: Invoice = Invoice(id = 1, fecha = start, proveedor = "QA A", tipo = InvoiceType.GASTO, total = 6.20)
        val second: Invoice = Invoice(id = 3, fecha = System.currentTimeMillis(), proveedor = "QA B", tipo = InvoiceType.GASTO, total = 3.20)
        val previous: Invoice = Invoice(id = 4, fecha = start - 1, proveedor = "QA A", tipo = InvoiceType.GASTO, total = 40.0)
        return original.copy(invoices = listOf(first, second, previous), products = listOf(
            Product(id = 1, invoiceId = 1, descripcion = "BANANA", precioUnitario = 1.99, cantidad = 0.58, subtotal = 1.15),
            Product(id = 2, invoiceId = 1, descripcion = "Batido de banana", precioUnitario = 5.05),
            Product(id = 3, invoiceId = 3, descripcion = "Banana KG", precioUnitario = 2.0, pricesIncludeTax = false,
                ivaPercent = 10.0, ivaAmount = 0.20),
            Product(id = 4, invoiceId = 3, descripcion = "Pan", precioUnitario = 1.0),
            Product(id = 5, invoiceId = 4, descripcion = "BANANA", precioUnitario = 40.0)
        ), chatMessages = listOf(ChatMessageRecord(role = "user", visibleText = "Gasté 900 € en un ejemplo ficticio")))
    }
}
