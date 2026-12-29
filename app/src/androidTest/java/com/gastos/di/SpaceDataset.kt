package com.gastos.di

import com.gastos.domain.model.ChatMessageRecord
import com.gastos.domain.model.Income
import com.gastos.domain.model.Invoice
import com.gastos.domain.model.InvoiceType
import com.gastos.domain.model.Product
import com.gastos.repository.BackupDataset

/** Same numeric keys across ledgers to catch accidental joins and overwrites. */
internal fun spaceDataset(business: Boolean): BackupDataset {
    val name = if (business) "QA local B" else "QA local P"
    val amount = if (business) 37.25 else 14.75
    val currency = if (business) "USD" else "VES"
    val time = System.currentTimeMillis()
    return BackupDataset(
        invoices = listOf(Invoice(id = 1, fecha = time, proveedor = name, tipo = InvoiceType.GASTO,
            moneda = currency, total = amount)),
        products = listOf(Product(id = 1, invoiceId = 1, descripcion = "Item $name", precioUnitario = amount)),
        incomes = listOf(Income(id = 1, fecha = time, concepto = "Venta $name", moneda = currency, monto = amount * 2)),
        fiscalConfigs = emptyList(),
        chatMessages = listOf(ChatMessageRecord(id = 1, role = "user", visibleText = "Chat $name"))
    )
}

internal fun checkSpaceDataset(data: BackupDataset, business: Boolean) {
    val expected = spaceDataset(business)
    val invoice = expected.invoices.single()
    val income = expected.incomes.single()
    with(data.invoices.single()) {
        check(id == invoice.id && proveedor == invoice.proveedor && moneda == invoice.moneda && total == invoice.total)
    }
    with(data.incomes.single()) {
        check(id == income.id && concepto == income.concepto && moneda == income.moneda && monto == income.monto)
    }
    check(data.products.single().descripcion == expected.products.single().descripcion)
    check(data.chatMessages.single().visibleText == expected.chatMessages.single().visibleText)
}
