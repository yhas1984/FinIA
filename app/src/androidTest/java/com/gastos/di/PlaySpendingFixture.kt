package com.gastos.di

import com.gastos.domain.model.Invoice
import com.gastos.domain.model.Product
import com.gastos.feature.backup.BackupPreview
import com.gastos.repository.BackupDataset
import com.google.api.client.googleapis.extensions.android.gms.auth.GoogleAccountCredential
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import com.google.api.services.drive.DriveScopes
import com.google.api.services.sheets.v4.Sheets
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID

/** Opt-in transfer of the synthetic receipt rows to a clean Play installation. */
internal class PlaySpendingFixture(private val ledger: IndependentLedger, private val id: String) {
    private val sheets: Sheets = Sheets.Builder(
        NetHttpTransport(), GsonFactory.getDefaultInstance(),
        GoogleAccountCredential.usingOAuth2(ledger.context, listOf(DriveScopes.DRIVE_FILE))
            .setSelectedAccount(ledger.account.account)
    ).setApplicationName("FinAI QA").build()

    fun verifyBaseline(original: BackupDataset) {
        require(UUID.fromString(id).toString() == id)
        val invoice: Invoice = original.invoices.single()
        val expense: List<Any> = rows("Facturas Recibidas", "UUID", 1).getValue(invoice.documentUuid)
        val item: List<Any> = rows("Productos", "Product UUID", 1).values.single()
        val income: List<Any> = rows("Ingresos", "UUID", 1).getValue(original.incomes.single().documentUuid)
        check(expense[4] == invoice.proveedor && (expense[10] as Number).toDouble() == invoice.total)
        check(item[7] == invoice.documentUuid && item[0] == original.products.single().descripcion)
        check((income[2] as Number).toDouble() == original.incomes.single().monto)
    }

    suspend fun writeVerifiedArchive() {
        ledger.verifyDestination()
        val original: BackupDataset = ledger.snapshots().snapshot()
        val invoices: List<Invoice> = readInvoices(original.invoices)
        val products: List<Product> = readProducts(original.products, invoices)
        verifySums(invoices, products)
        ledger.verifyDestination()
        try {
            ledger.snapshots().replaceAll(BackupDataset(invoices, products, emptyList(), emptyList(), emptyList()))
            writeArchive()
        } finally {
            ledger.snapshots().replaceAll(original)
        }
    }

    private fun rows(title: String, key: String, size: Int): Map<String, List<Any>> {
        val data: List<List<Any>> = sheets.spreadsheets().values().get(ledger.book, "'$title'!A:Z")
            .setValueRenderOption("UNFORMATTED_VALUE").execute().getValues()
        val column: Int = data.first().indexOf(key)
        check(column >= 0)
        val entries: List<List<Any>> = data.drop(1).filter { !it.getOrNull(column)?.toString().isNullOrBlank() }
        check(entries.size == size)
        return entries.associateBy { it[column].toString() }.also { check(it.size == size) }
    }

    private fun readInvoices(expected: List<Invoice>): List<Invoice> {
        val records: Map<String, List<Any>> = rows("Facturas Recibidas", "UUID", 3)
        return expected.map { invoice ->
            val row: List<Any> = records.getValue(invoice.documentUuid)
            val date: LocalDate = LocalDate.of(1899, 12, 30).plusDays((row[1] as Number).toLong())
            check(date == Instant.ofEpochMilli(invoice.fecha).atZone(ZoneId.systemDefault()).toLocalDate())
            check(row[4] == invoice.proveedor && row[11] == "EUR")
            val total: Double = (row[10] as Number).toDouble()
            check(total == invoice.total)
            invoice.copy(total = total, fecha = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli())
        }
    }

    private fun readProducts(expected: List<Product>, invoices: List<Invoice>): List<Product> {
        val records: Map<String, List<Any>> = rows("Productos", "Product UUID", 5)
        return expected.map { product ->
            val parent: String = invoices.single { it.id == product.invoiceId }.documentUuid
            val row: List<Any> = records.getValue("$parent:product:${product.id}")
            check(row[7] == parent && row[0] == product.descripcion && row[12] == "EUR")
            val line: Product = product.copy(cantidad = (row[1] as Number).toDouble(),
                precioUnitario = (row[2] as Number).toDouble(), subtotal = (row[3] as Number).toDouble())
            check(line == product && line.totalIncludingTax == (row[5] as Number).toDouble())
            line
        }
    }

    private fun verifySums(invoices: List<Invoice>, products: List<Product>) {
        val month: YearMonth = YearMonth.now()
        val current: List<Invoice> = invoices.filter {
            YearMonth.from(Instant.ofEpochMilli(it.fecha).atZone(ZoneId.systemDefault())) == month
        }
        check(current.size == 2 && current.sumOf { it.total.toBigDecimal() }.toDouble() == 9.40)
        val lines: List<Product> = products.filter { line ->
            current.any { it.id == line.invoiceId } && line.descripcion in setOf("BANANA", "Banana KG")
        }
        check(lines.size == 2 && lines.sumOf { requireNotNull(it.totalIncludingTax).toBigDecimal() }.toDouble() == 3.35)
    }

    private suspend fun writeArchive() {
        val output: File = File(ledger.context.cacheDir, "$id.finai")
        val key: File = File(ledger.context.cacheDir, "$id.password")
        check(!output.exists() && !key.exists())
        val password: CharArray = UUID.randomUUID().toString().replace("-", "").toCharArray()
        try {
            ledger.archive.configurePassword(password.copyOf())
            val preview: BackupPreview = ledger.archive.createArchive(output)
            check(preview.invoiceCount == 3 && preview.productCount == 5 && preview.incomeCount == 0 && preview.imageCount == 0)
            key.writer().use { it.write(password) }
        } finally {
            password.fill(' ')
            if (!key.exists()) output.delete()
        }
    }
}
