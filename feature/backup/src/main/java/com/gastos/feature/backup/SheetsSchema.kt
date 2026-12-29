package com.gastos.feature.backup

import com.gastos.domain.model.fiscalCharges
import com.gastos.domain.model.isSurcharge

import com.gastos.domain.model.sumAvailable
import com.gastos.domain.model.DocumentTaxCodec
import com.gastos.domain.model.DocumentTax
import com.gastos.domain.model.FiscalActivity
import com.gastos.domain.model.Income
import com.gastos.domain.model.Invoice
import com.gastos.domain.model.Product
import com.gastos.domain.model.TaxEffect
import com.gastos.domain.model.TaxTreatment
import com.gastos.domain.model.TransactionCategories
import com.gastos.domain.model.VatDeductible
import com.gastos.domain.model.WithholdingState
import com.gastos.repository.ExchangeRateProvider
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal object SheetsSchema {
    const val SCHEMA_VERSION = 11
    const val RENDER_REVISION = 3 // Re-render previously synced tax amounts and report tabs.
    const val SCHEMA_LOCALE_ES = "es"
    const val SCHEMA_LOCALE_EN = "en"
    const val LEGACY_NOMINAS = "Nóminas"
    private const val CONVERSION_OK = "OK"
    private val MADRID = TimeZone.getTimeZone("Europe/Madrid")

    enum class LocaleCode(val code: String) { ES(SCHEMA_LOCALE_ES), EN(SCHEMA_LOCALE_EN) }

    data class Descriptor(
        val locale: LocaleCode,
        val recibidasTitle: String,
        val ingresosTitle: String,
        val productosTitle: String,
        val resumenTitle: String,
        val recibidasHeaders: List<Any>,
        val productosHeaders: List<Any>,
        val ingresosHeaders: List<Any>,
        val summaryTitle: String,
        val summaryUpdatedLabel: String,
        val summaryCurrencyLabel: String,
        val summaryExpensesLabel: String,
        val summaryIncomeLabel: String,
        val summaryBalanceLabel: String,
        val summaryPendingLabel: String,
        val conversionOkLabel: String,
        val conversionLocalLabel: String,
        val conversionPendingLabel: String,
    )

    val es = Descriptor(
        locale = LocaleCode.ES,
        recibidasTitle = "Facturas Recibidas",
        ingresosTitle = "Ingresos",
        productosTitle = "Productos",
        resumenTitle = "Resumen",
        recibidasHeaders = listOf("Nº Factura", "Fecha", "NIF País", "NIF Emisor", "Emisor (Razón Social)", "Base Imponible", "Impuesto %", "Cuota de impuestos", "Recargo Eq.", "IRPF %", "Total del documento", "Moneda", "Categoría", "Notas", "UUID", "Foto Drive", "Total Original", "Moneda Original", "Tasa Aplicada", "Fecha Tasa", "Estado Conversión", "Desglose de impuestos (JSON, moneda original)") + periodHeaders(LocaleCode.ES) + automationHeaders(LocaleCode.ES),
        productosHeaders = listOf("Descripción", "Cantidad", "Precio Unitario", "Subtotal", "Impuesto %", "Total (IVA incluido)", "Factura (Proveedor)", "Document UUID", "Product UUID", "Precio Unitario Original", "Subtotal Original", "Total Original (IVA incluido)", "Moneda Original", "Tasa Aplicada", "Fecha Tasa", "Estado Conversión", "Desglose de impuestos (JSON, moneda original)") + listOf("Fecha") + periodHeaders(LocaleCode.ES),
        ingresosHeaders = listOf("Concepto", "Fecha", "Importe", "Devengado", "Líquido", "IRPF %", "Moneda", "Fuente", "Categoría", "Notas", "UUID", "Importe Original", "Devengado Original", "Líquido Original", "Moneda Original", "Tasa Aplicada", "Fecha Tasa", "Estado Conversión", "Desglose de impuestos (JSON, moneda original)") + periodHeaders(LocaleCode.ES) + listOf("Foto Drive") + automationHeaders(LocaleCode.ES),
        summaryTitle = "Resumen Financiero", summaryUpdatedLabel = "Fecha actualización", summaryCurrencyLabel = "Moneda informe", summaryExpensesLabel = "Total Gastos", summaryIncomeLabel = "Total Ingresos", summaryBalanceLabel = "Balance", summaryPendingLabel = "Conversiones pendientes", conversionOkLabel = "OK", conversionLocalLabel = "Moneda local", conversionPendingLabel = "Tasa pendiente"
    )
    val en = Descriptor(
        locale = LocaleCode.EN,
        recibidasTitle = "Received Invoices",
        ingresosTitle = "Income",
        productosTitle = "Products",
        resumenTitle = "Summary",
        recibidasHeaders = listOf("Invoice No.", "Date", "Country VAT ID", "Issuer VAT ID", "Issuer (Legal Name)", "Tax Base", "Tax %", "Tax Amount", "Surcharge", "Withholding %", "Document total", "Currency", "Category", "Notes", "UUID", "Drive Photo", "Original Total", "Original Currency", "Applied Rate", "Rate Date", "Conversion Status", "Tax breakdown (JSON, original currency)") + periodHeaders(LocaleCode.EN) + automationHeaders(LocaleCode.EN),
        productosHeaders = listOf("Description", "Quantity", "Unit Price", "Subtotal", "Tax %", "Total (VAT included)", "Invoice (Supplier)", "Document UUID", "Product UUID", "Original Unit Price", "Original Subtotal", "Original Total (VAT included)", "Original Currency", "Applied Rate", "Rate Date", "Conversion Status", "Tax breakdown (JSON, original currency)") + listOf("Date") + periodHeaders(LocaleCode.EN),
        ingresosHeaders = listOf("Concept", "Date", "Amount", "Accrued", "Net", "Withholding %", "Currency", "Source", "Category", "Notes", "UUID", "Original Amount", "Original Accrued", "Original Net", "Original Currency", "Applied Rate", "Rate Date", "Conversion Status", "Tax breakdown (JSON, original currency)") + periodHeaders(LocaleCode.EN) + listOf("Drive Photo") + automationHeaders(LocaleCode.EN),
        summaryTitle = "Financial Summary", summaryUpdatedLabel = "Updated", summaryCurrencyLabel = "Report currency", summaryExpensesLabel = "Total expenses", summaryIncomeLabel = "Total income", summaryBalanceLabel = "Balance", summaryPendingLabel = "Pending conversions", conversionOkLabel = CONVERSION_OK, conversionLocalLabel = "local currency", conversionPendingLabel = "pending rate"
    )

    val RECIBIDAS: String get() = es.recibidasTitle
    val INGRESOS: String get() = es.ingresosTitle
    val PRODUCTOS: String get() = es.productosTitle
    val RESUMEN: String get() = es.resumenTitle

    val recibidasHeaders: List<Any> get() = es.recibidasHeaders
    val productosHeaders: List<Any> get() = es.productosHeaders
    val ingresosHeaders: List<Any> get() = es.ingresosHeaders
    val trimestresHeaders: List<Any> get() = listOf("Bloque", "Concepto", "Importe", "Detalle")
    val notasHeaders: List<Any> get() = listOf("Sección", "Detalle")

    fun recibidasHeaders(locale: LocaleCode, profile: SheetsFiscalProfile): List<Any> {
        if (profile != SheetsFiscalProfile.ES_AUTONOMO) return descriptor(locale).recibidasHeaders
        val headers = descriptor(locale).recibidasHeaders.toMutableList()
        headers[10] = if (locale == LocaleCode.ES) "Total del documento (a pagar)" else "Document total (to pay)"
        return headers + fiscalRecibidasHeaders(locale)
    }

    fun ingresosHeaders(locale: LocaleCode, profile: SheetsFiscalProfile): List<Any> {
        if (profile != SheetsFiscalProfile.ES_AUTONOMO) return descriptor(locale).ingresosHeaders
        val headers = descriptor(locale).ingresosHeaders.toMutableList()
        headers[2] = if (locale == LocaleCode.ES) "Importe cobrado" else "Amount received"
        return headers + fiscalIngresosHeaders(locale)
    }

    private fun fiscalRecibidasHeaders(locale: LocaleCode): List<Any> = if (locale == LocaleCode.ES)
        listOf("Retención IRPF (€)", "Actividad o personal", "IVA deducible (sí/no)", "Trimestre",
            "Justificante", "Deducción IVA %", "Deducción IRPF %", "IVA deducible (€)", "Gasto IRPF (€)")
    else listOf("IRPF withholding (€)", "Activity or personal", "VAT deductible (yes/no)", "Quarter",
        "Document kind", "VAT deductible %", "IRPF deductible %", "Deductible VAT (€)", "IRPF expense (€)")

    private fun fiscalIngresosHeaders(locale: LocaleCode): List<Any> = if (locale == LocaleCode.ES)
        listOf("Base imponible", "IVA %", "Cuota IVA", "Retención IRPF (€)", "NIF cliente",
            "Número de factura emitida", "Actividad o personal", "Ingreso IRPF (€)", "Tratamiento IVA")
    else listOf("Tax base", "VAT %", "VAT amount", "IRPF withholding (€)", "Customer VAT ID",
        "Issued invoice number", "Activity or personal", "IRPF income (€)", "VAT treatment")

    fun columnAliases(header: String): Set<String> = when (header) {
        "UUID" -> setOf("UUID", "ID")
        "Document UUID" -> setOf("Document UUID", "InvoiceID")
        "Product UUID" -> setOf("Product UUID", "ProductID")
        "Amount", "Amount received" -> setOf("Amount", "Amount received")
        "Document total", "Document total (to pay)" -> setOf("Document total", "Document total (to pay)")
        "Importe cobrado" -> setOf("Importe", "Importe cobrado")
        "Importe" -> setOf("Importe", "Importe cobrado")
        "Total del documento (a pagar)" -> setOf("Total del documento", "Total del documento (a pagar)", "Total antes de retención")
        "Total del documento" -> setOf("Total del documento", "Total del documento (a pagar)", "Total antes de retención")
        "NIF cliente" -> setOf("NIF cliente", "NIF Cliente", "Customer VAT ID")
        "Retención IRPF (€)" -> setOf("Retención IRPF (€)", "Retención IRPF", "IRPF withholding (€)")
        "Actividad o personal" -> setOf("Actividad o personal", "Activity or personal")
        "IVA deducible (sí/no)" -> setOf("IVA deducible (sí/no)", "IVA deducible", "VAT deductible (yes/no)")
        "Trimestre" -> setOf("Trimestre", "Quarter")
        else -> setOf(header)
    }

    const val RECIBIDAS_KEY_COLUMN = "O"
    const val RECIBIDAS_LAST_COLUMN = "AD"
    const val INGRESOS_KEY_COLUMN = "K"
    const val INGRESOS_LAST_COLUMN = "AB"
    const val PRODUCTOS_PARENT_COLUMN = "H"
    const val PRODUCTOS_LAST_COLUMN = "T"

    private fun automationHeaders(locale: LocaleCode): List<String> = if (locale == LocaleCode.ES)
        listOf("Categoría separada", "Subcategoría", "Origen", "Importe ajustado manualmente", "Category UUID", "Subcategory UUID")
        else listOf("Separate Category", "Subcategory", "Origin", "Manually adjusted amount", "Category UUID", "Subcategory UUID")

    fun descriptor(locale: LocaleCode): Descriptor = if (locale == LocaleCode.EN) en else es

    fun localeFromCode(code: String?): LocaleCode = when (code?.lowercase(Locale.ROOT)) { SCHEMA_LOCALE_EN -> LocaleCode.EN else -> LocaleCode.ES }

    fun detectLocale(appProperties: Map<String, String>?, sheetTitles: List<String>?, headers: List<String>?): LocaleCode {
        val fromMeta = localeFromCode(appProperties?.get("finaiSchemaLocale"))
        if (appProperties?.get("finaiSchemaLocale") in listOf(SCHEMA_LOCALE_ES, SCHEMA_LOCALE_EN)) return fromMeta
        val titles = sheetTitles.orEmpty().toSet()
        if (titles.intersect(setOf(en.recibidasTitle, en.ingresosTitle, en.productosTitle, en.resumenTitle)).isNotEmpty()) return LocaleCode.EN
        if (titles.intersect(setOf(es.recibidasTitle, es.ingresosTitle, es.productosTitle, es.resumenTitle)).isNotEmpty()) return LocaleCode.ES
        val h = headers.orEmpty().toSet()
        if (h.intersect(setOf(en.recibidasHeaders.first().toString(), en.ingresosHeaders.first().toString(), en.productosHeaders.first().toString(), en.summaryTitle)).isNotEmpty()) return LocaleCode.EN
        return LocaleCode.ES
    }

    data class ConversionSnapshot(
        val targetCurrency: String,
        val locale: LocaleCode = LocaleCode.ES,
        private val exchangeRateProvider: ExchangeRateProvider
    ) {
        fun convert(amount: Double, originalCurrency: String): ConvertedAmount {
            val normalizedCurrency = originalCurrency.uppercase()
            val meta = exchangeRateProvider.convertWithMeta(amount, normalizedCurrency, targetCurrency)
            return when {
                meta == null -> ConvertedAmount(
                    convertedAmount = null,
                    originalAmount = round2(amount),
                    originalCurrency = normalizedCurrency,
                    appliedRate = null,
                    rateTimestampLabel = "",
                    status = descriptor(locale).conversionPendingLabel
                )
                meta.wasNative -> ConvertedAmount(
                    convertedAmount = round2(meta.amount),
                    originalAmount = round2(amount),
                    originalCurrency = normalizedCurrency,
                    appliedRate = 1.0,
                    rateTimestampLabel = "",
                    status = descriptor(locale).conversionLocalLabel
                )
                else -> ConvertedAmount(
                    convertedAmount = round2(meta.amount),
                    originalAmount = round2(amount),
                    originalCurrency = normalizedCurrency,
                    appliedRate = round6(meta.rateApplied),
                    rateTimestampLabel = meta.asOf?.let { formatTimestamp(it, locale) }.orEmpty(),
                    status = descriptor(locale).conversionOkLabel
                )
            }
        }
    }

    data class ConvertedAmount(
        val convertedAmount: Double?,
        val originalAmount: Double,
        val originalCurrency: String,
        val appliedRate: Double?,
        val rateTimestampLabel: String,
        val status: String
    )

    data class SummaryTotals(
        val totalExpenses: Double?,
        val totalIncomes: Double?,
        val balance: Double?,
        val pendingConversions: Int,
        val excluded: List<ConvertedAmount> = emptyList()
    )

    fun taxKindLabel(kind: String, locale: LocaleCode): String = when (kind) {
        "EXPENSE" -> if (locale == LocaleCode.ES) "Gasto" else "Expense"
        "INCOME" -> if (locale == LocaleCode.ES) "Ingreso" else "Income"
        else -> kind
    }

    fun taxKindMatches(value: String, kind: String, locale: LocaleCode): Boolean =
        value == kind || value == taxKindLabel(kind, locale) ||
            value == taxKindLabel(kind, LocaleCode.ES) || value == taxKindLabel(kind, LocaleCode.EN)

    fun taxScopeLabel(scope: String, locale: LocaleCode): String = when {
        scope == "DOCUMENT" -> if (locale == LocaleCode.ES) "Documento" else "Document"
        scope.startsWith("PRODUCT:") -> {
            val id = scope.substringAfter(':')
            if (locale == LocaleCode.ES) "Producto $id" else "Product $id"
        }
        else -> scope
    }

    fun taxTreatmentLabel(treatment: TaxTreatment, locale: LocaleCode): String = when (treatment) {
        TaxTreatment.TAXABLE -> if (locale == LocaleCode.ES) "Sujeta" else "Taxable"
        TaxTreatment.ZERO_RATED -> "0 %"
        TaxTreatment.EXEMPT -> if (locale == LocaleCode.ES) "Exenta" else "Exempt"
        TaxTreatment.OUT_OF_SCOPE -> if (locale == LocaleCode.ES) "No sujeta" else "Out of scope"
        TaxTreatment.UNKNOWN -> if (locale == LocaleCode.ES) "Sin identificar" else "Unidentified"
    }

    fun taxEffectLabel(effect: TaxEffect, locale: LocaleCode): String = when (effect) {
        TaxEffect.CHARGE -> if (locale == LocaleCode.ES) "Cargo" else "Charge"
        TaxEffect.WITHHOLDING -> if (locale == LocaleCode.ES) "Retención" else "Withholding"
    }

    fun summaryTotals(
        invoices: List<Invoice>,
        incomes: List<Income>,
        conversion: ConversionSnapshot
    ): SummaryTotals {
        val expenseAmounts = invoices
            .filter { it.tipo == com.gastos.domain.model.InvoiceType.GASTO }
            .map { conversion.convert(it.total, it.moneda) }
        val invoiceIncomeAmounts = emptyList<ConvertedAmount>()
        val incomeAmounts = com.gastos.domain.model.mergeIncomes(invoices, incomes).map { conversion.convert(it.monto, it.moneda) }
        val totalExpenses = expenseAmounts.sumAvailable { it.convertedAmount }
        val totalIncomes = (invoiceIncomeAmounts + incomeAmounts)
            .sumAvailable { it.convertedAmount }
        val pending = (expenseAmounts + invoiceIncomeAmounts + incomeAmounts)
            .count { it.convertedAmount == null }
        return SummaryTotals(
            totalExpenses = totalExpenses?.let(::round2),
            totalIncomes = totalIncomes?.let(::round2),
            balance = (expenseAmounts.map { it.convertedAmount?.unaryMinus() } +
                (invoiceIncomeAmounts + incomeAmounts).map { it.convertedAmount }).sumAvailable { it }?.let(::round2),
            pendingConversions = pending,
            excluded = (expenseAmounts + invoiceIncomeAmounts + incomeAmounts).filter { it.convertedAmount == null }
        )
    }

    fun summaryRows(
        descriptor: Descriptor,
        exportDate: String,
        reportCurrency: String,
        totals: SummaryTotals
    ): List<List<Any>> {
        val unavailable = if (descriptor.locale == LocaleCode.ES) "No disponible" else "Unavailable"
        val partial = if (descriptor.locale == LocaleCode.ES) "Total parcial" else "Partial total"
        return listOf(
            listOf(descriptor.summaryTitle, if (totals.pendingConversions > 0) partial else ""),
            listOf(descriptor.summaryUpdatedLabel, exportDate),
            listOf(descriptor.summaryCurrencyLabel, reportCurrency),
            listOf(descriptor.summaryExpensesLabel, totals.totalExpenses ?: unavailable),
            listOf(descriptor.summaryIncomeLabel, totals.totalIncomes ?: unavailable),
            listOf(descriptor.summaryBalanceLabel, totals.balance ?: unavailable),
            listOf(descriptor.summaryPendingLabel, totals.pendingConversions)
        ) + totals.excluded.map { listOf(descriptor.conversionPendingLabel, it.originalAmount, it.originalCurrency) }
    }

    private fun displayCategoryWithSubcategory(
        category: String?,
        subcategory: String?,
        locale: LocaleCode
    ): String {
        val language = locale.code
        val categoryLabel = TransactionCategories.displayCategory(category, language)
        val subcategoryLabel = TransactionCategories.normalizeCategory(subcategory)
            ?.let { TransactionCategories.displayCategory(it, language) }
            ?: return categoryLabel
        return "$categoryLabel / $subcategoryLabel"
    }

    fun expenseRow(invoice: Invoice, conversion: ConversionSnapshot, profile: SheetsFiscalProfile = SheetsFiscalProfile.GENERIC): List<Any> {
        val total = conversion.convert(invoice.total, invoice.moneda)
        val convertedTotal = total.convertedAmount
        val breakdown = invoice.fiscalCharges()
        val base = breakdown.base
        val quotaFromTaxes = chargeAmount(breakdown.primary)
        val charges = chargeRates(invoice.taxes)
        val recargo = breakdown.surcharge.takeIf { breakdown.surcharges.isNotEmpty() }
        val fiscal = profile == SheetsFiscalProfile.ES_AUTONOMO
        val generic: List<Any> = listOf(
            invoice.numeroFactura ?: extractFromOcr(invoice.ocrRawText, "numero_factura"),
            formatDate(invoice.fecha, conversion.locale, fiscal),
            invoice.paisCodigo,
            invoice.nifEmisor?.takeIf { it.isNotBlank() } ?: invoice.evidence?.document?.issuerTaxId.orEmpty(),
            invoice.proveedor,
            convertFiscal(base, invoice.moneda, conversion),
            when (charges.size) {
                0 -> invoice.ivaPercent ?: ""
                1 -> charges.single()
                else -> ""
            },
            convertFiscal(quotaFromTaxes ?: invoice.cuotaIva, invoice.moneda, conversion),
            convertFiscal(recargo, invoice.moneda, conversion),
            invoice.irpfPercent,
            convertedTotal ?: "",
            conversion.targetCurrency,
            displayCategoryWithSubcategory(invoice.categoria, invoice.subcategoria, conversion.locale),
            invoice.notas ?: "",
            invoice.documentUuid,
            invoice.driveWebViewLink ?: "",
            total.originalAmount,
            total.originalCurrency,
            total.appliedRate ?: "",
            total.rateTimestampLabel,
            total.status,
            DocumentTaxCodec.encode(invoice.taxes),
            month(invoice.fecha, fiscal), year(invoice.fecha, fiscal), invoice.categoria.orEmpty(), invoice.subcategoria.orEmpty(), invoice.origin, invoice.manualAmountAdjusted, invoice.categoryId.orEmpty(), invoice.subcategoryId.orEmpty()
        )
        if (!fiscal) return generic
        val treatment = effectiveTreatment(invoice.vatTreatment, invoice.taxes)
        // UNKNOWN means the classification is missing, not the amounts. Existing base, rate and
        // quota are kept; only genuinely absent values stay blank. The new fiscal text columns do
        // stay unknown.
        val quota = when {
            treatment in setOf(TaxTreatment.EXEMPT, TaxTreatment.OUT_OF_SCOPE, TaxTreatment.ZERO_RATED) -> 0.0
            else -> quotaFromTaxes ?: invoice.cuotaIva
        }
        val rate: Any? = when (treatment) {
            TaxTreatment.EXEMPT, TaxTreatment.OUT_OF_SCOPE, TaxTreatment.ZERO_RATED -> 0.0
            TaxTreatment.TAXABLE -> when {
                charges.size == 1 -> charges.single()
                charges.size > 1 -> if (conversion.locale == LocaleCode.ES) "Varios" else "Multiple"
                else -> invoice.ivaPercent?.takeIf { it > 0.0 }
            }
            TaxTreatment.UNKNOWN -> when {
                charges.size == 1 -> charges.single()
                charges.size > 1 -> if (conversion.locale == LocaleCode.ES) "Varios" else "Multiple"
                base != null && base > 0.0 && quota != null -> round6(quota / base * 100.0)
                invoice.ivaPercent?.let { it > 0.0 } == true -> invoice.ivaPercent
                invoice.ivaPercent == 0.0 && quota != null -> 0.0
                else -> null
            }
        }
        val withholdingKnown = invoice.withholdingState == WithholdingState.KNOWN
        val withholding = if (withholdingKnown) {
            withholdingAmount(invoice.evidence?.document?.withholdingAmount, invoice.taxes, base, invoice.irpfPercent)
                ?: if (invoice.irpfPercent == 0.0) 0.0 else null
        } else null
        val values: MutableList<Any> = generic.toMutableList()
        values[6] = rate ?: ""
        values[7] = convertFiscal(quota, invoice.moneda, conversion)
        values[9] = if (withholdingKnown) invoice.irpfPercent else ""
        values.addAll(listOf(
            convertFiscal(withholding, invoice.moneda, conversion),
            activityLabel(invoice.activityScope),
            deductibleLabel(when {
                invoice.activityScope == FiscalActivity.PERSONAL || invoice.vatDeductiblePct == 0 ||
                    invoice.documentKind == com.gastos.domain.model.InvoiceDocumentKind.TICKET -> VatDeductible.NO
                invoice.documentKind == com.gastos.domain.model.InvoiceDocumentKind.UNKNOWN -> VatDeductible.UNKNOWN
                else -> effectiveDeductible(invoice.activityScope, invoice.vatTreatment, invoice.vatDeductible)
            }),
            quarterOf(invoice.fecha),
            invoice.documentKind.name,
            invoice.vatDeductiblePct.coerceIn(0, 100),
            invoice.irpfDeductiblePct.coerceIn(0, 100),
            if (invoice.moneda.equals("EUR", true)) SpanishFiscalEngine.deductibleVat(invoice).toDouble() else "",
            SpanishFiscalEngine.expenseOf(invoice)?.toDouble() ?: ""
        ))
        return values
    }

    fun incomeRow(income: Income, conversion: ConversionSnapshot, profile: SheetsFiscalProfile = SheetsFiscalProfile.GENERIC): List<Any> {
        val amount = conversion.convert(income.monto, income.moneda)
        val devengado = income.totalDevengado.takeIf { it > 0.0 }
            ?.let { conversion.convert(it, income.moneda) }
        val liquido = income.totalNeto.takeIf { it > 0.0 }
            ?.let { conversion.convert(it, income.moneda) }
        val fiscal = profile == SheetsFiscalProfile.ES_AUTONOMO
        val generic: List<Any> = listOf(
            income.concepto,
            formatDate(income.fecha, conversion.locale, fiscal),
            amount.convertedAmount ?: "",
            devengado?.convertedAmount ?: "",
            liquido?.convertedAmount ?: "",
            income.irpfPercent,
            conversion.targetCurrency,
            income.fuente ?: "",
            displayCategoryWithSubcategory(income.categoria, income.subcategoria, conversion.locale),
            income.notas ?: "",
            income.documentUuid,
            amount.originalAmount,
            devengado?.originalAmount ?: "",
            liquido?.originalAmount ?: "",
            amount.originalCurrency,
            amount.appliedRate ?: "",
            amount.rateTimestampLabel,
            amount.status,
            DocumentTaxCodec.encode(income.taxes),
            month(income.fecha, fiscal), year(income.fecha, fiscal), income.driveWebViewLink ?: "", income.categoria.orEmpty(), income.subcategoria.orEmpty(), income.origin, income.manualAmountAdjusted, income.categoryId.orEmpty(), income.subcategoryId.orEmpty()
        )
        if (!fiscal) return generic
        val treatment = effectiveTreatment(income.vatTreatment, income.taxes)
        // As in expenses: UNKNOWN keeps whatever base/rate/quota the app already has.
        val breakdown = income.fiscalCharges()
        val base = breakdown.base
        val quota = when {
            treatment in setOf(TaxTreatment.EXEMPT, TaxTreatment.OUT_OF_SCOPE, TaxTreatment.ZERO_RATED) -> 0.0
            else -> chargeAmount(breakdown.primary) ?: income.evidence?.document?.vatAmount
        }
        val charges = chargeRates(income.taxes)
        val rate: Any? = when (treatment) {
            TaxTreatment.EXEMPT, TaxTreatment.OUT_OF_SCOPE, TaxTreatment.ZERO_RATED -> 0.0
            TaxTreatment.TAXABLE -> when {
                charges.size == 1 -> charges.single()
                charges.size > 1 -> if (conversion.locale == LocaleCode.ES) "Varios" else "Multiple"
                else -> income.ivaPercent?.takeIf { it > 0.0 }
            }
            TaxTreatment.UNKNOWN -> when {
                charges.size == 1 -> charges.single()
                charges.size > 1 -> if (conversion.locale == LocaleCode.ES) "Varios" else "Multiple"
                base != null && base > 0.0 && quota != null -> round6(quota / base * 100.0)
                income.ivaPercent?.let { it > 0.0 } == true -> income.ivaPercent
                income.ivaPercent == 0.0 && quota != null -> 0.0
                else -> null
            }
        }
        val withholdingKnown = income.withholdingState == WithholdingState.KNOWN
        val withholding = if (withholdingKnown || income.evidence?.document?.withholdingAmount != null ||
            income.taxes.any { it.effect == TaxEffect.WITHHOLDING && it.amount != null }
        ) VatSummaryCalculator.incomeComponents(income).withholding.toDouble() else null
        val customerNif = if (income.evidence?.document?.kind == "factura_emitida") {
            income.evidence?.document?.recipientTaxId.orEmpty()
        } else ""
        val values: MutableList<Any> = generic.toMutableList()
        values[5] = if (withholdingKnown) income.irpfPercent else ""
        values.addAll(listOf(
            convertFiscal(base, income.moneda, conversion),
            rate ?: "",
            convertFiscal(quota, income.moneda, conversion),
            convertFiscal(withholding, income.moneda, conversion),
            customerNif,
            income.evidence?.document?.takeIf { it.kind == "factura_emitida" }?.number.orEmpty(),
            activityLabel(income.activityScope),
            SpanishFiscalEngine.incomeBase(income)?.toDouble() ?: "",
            taxTreatmentLabel(income.vatTreatment, conversion.locale)
        ))
        return values
    }

    fun productRow(
        product: Product,
        provider: String,
        originalCurrency: String,
        conversion: ConversionSnapshot,
        documentUuid: String = "",
        documentDate: Long? = null,
        fiscal: Boolean = false
    ): List<Any> {
        val unit = conversion.convert(product.precioUnitario, originalCurrency)
        val subtotal = conversion.convert(product.subtotal, originalCurrency)
        // El OCR y el modelo de dominio definen precio/subtotal como importes
        // finales con IVA incluido. No se vuelve a sumar aquí.
        val totalWithVatOriginal = product.totalIncludingTax
        val totalWithVat = totalWithVatOriginal?.let { conversion.convert(it, originalCurrency) }
            ?: subtotal.copy(convertedAmount = null, status = if (conversion.locale == LocaleCode.ES) "Impuesto no identificado" else "Unidentified tax")
        val primary = if (subtotal.status == descriptor(conversion.locale).conversionPendingLabel) subtotal else totalWithVat
        return listOf(
            product.descripcion,
            product.cantidad,
            unit.convertedAmount ?: "",
            subtotal.convertedAmount ?: "",
            product.ivaPercent ?: "",
            totalWithVat.convertedAmount ?: "",
            provider,
            documentUuid,
            "$documentUuid:product:${product.id}",
            unit.originalAmount,
            subtotal.originalAmount,
            totalWithVatOriginal ?: "",
            primary.originalCurrency,
            primary.appliedRate ?: "",
            primary.rateTimestampLabel,
            primary.status,
            DocumentTaxCodec.encode(product.taxes),
            documentDate?.let { formatDate(it, conversion.locale, fiscal) } ?: "",
            documentDate?.let { month(it, fiscal) } ?: "", documentDate?.let { year(it, fiscal) } ?: ""
        )
    }

    private fun effectiveTreatment(declared: TaxTreatment, taxes: List<DocumentTax>): TaxTreatment {
        if (declared != TaxTreatment.UNKNOWN) return declared
        val treatments = taxes.filter { it.effect == TaxEffect.CHARGE && !it.isSurcharge }
            .map { it.treatment }
        return when {
            TaxTreatment.TAXABLE in treatments -> TaxTreatment.TAXABLE
            else -> treatments.firstOrNull { it != TaxTreatment.UNKNOWN } ?: TaxTreatment.UNKNOWN
        }
    }

    private fun chargeAmount(taxes: List<DocumentTax>): Double? {
        val charges = taxes.filter { it.effect == TaxEffect.CHARGE && it.treatment !in setOf(TaxTreatment.EXEMPT, TaxTreatment.OUT_OF_SCOPE) }
        val amounts = charges.mapNotNull { it.amount }
        return if (charges.isNotEmpty() && amounts.size == charges.size) amounts.sum() else null
    }

    /** Distinct VAT charge rates, excluding the recargo de equivalencia row (its own column). */
    private fun chargeRates(taxes: List<DocumentTax>): List<Double> =
        taxes.filter {
            it.effect == TaxEffect.CHARGE &&
                it.treatment !in setOf(TaxTreatment.EXEMPT, TaxTreatment.OUT_OF_SCOPE) &&
                !it.isSurcharge
        }.mapNotNull { it.rate }.distinct()

    private fun withholdingAmount(explicit: Double?, taxes: List<DocumentTax>, base: Double?, rate: Double): Double? {
        if (explicit != null) return explicit
        val withholding = taxes.filter { it.effect == TaxEffect.WITHHOLDING }
        if (withholding.isNotEmpty()) {
            val amounts = withholding.mapNotNull { it.amount }
            if (amounts.size == withholding.size) return amounts.sum()
            return null
        }
        return base?.takeIf { it > 0.0 }?.times(rate)?.div(100.0)
    }

    private fun convertFiscal(value: Double?, currency: String, conversion: ConversionSnapshot): Any =
        value?.let { conversion.convert(it, currency).convertedAmount } ?: ""

    private fun activityLabel(activity: FiscalActivity): String = when (activity) {
        FiscalActivity.BUSINESS -> "Actividad"
        FiscalActivity.PERSONAL -> "Personal"
        FiscalActivity.UNKNOWN -> "Sin clasificar"
    }

    /**
     * A personal expense and an exempt/out-of-scope invoice can never be deducted, whatever an
     * older row stored. Unknown activity or treatment stays unknown instead of guessing.
     */
    private fun effectiveDeductible(
        activity: FiscalActivity,
        treatment: TaxTreatment,
        declared: VatDeductible
    ): VatDeductible = when {
        activity == FiscalActivity.PERSONAL -> VatDeductible.NO
        treatment in setOf(TaxTreatment.EXEMPT, TaxTreatment.OUT_OF_SCOPE) -> VatDeductible.NO
        activity == FiscalActivity.UNKNOWN || treatment == TaxTreatment.UNKNOWN -> VatDeductible.UNKNOWN
        else -> declared
    }

    private fun deductibleLabel(deductible: VatDeductible): String = when (deductible) {
        VatDeductible.YES -> "Sí"
        VatDeductible.NO -> "No"
        VatDeductible.UNKNOWN -> "Sin identificar"
    }

    private fun quarterOf(timestamp: Long): Int =
        java.util.Calendar.getInstance(MADRID).apply { timeInMillis = timestamp }
            .get(java.util.Calendar.MONTH) / 3 + 1

    fun periodHeaders(locale: LocaleCode): List<String> = if (locale == LocaleCode.ES) listOf("Mes", "Año") else listOf("Month", "Year")
    fun month(timestamp: Long, fiscal: Boolean = false): Int = calendar(timestamp, fiscal).get(java.util.Calendar.MONTH) + 1
    fun year(timestamp: Long, fiscal: Boolean = false): Int = calendar(timestamp, fiscal).get(java.util.Calendar.YEAR)
    private fun formatDate(timestamp: Long, locale: LocaleCode, fiscal: Boolean = false): Double {
        val source = calendar(timestamp, fiscal)
        val utc = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC")).apply {
            clear(); set(source.get(java.util.Calendar.YEAR), source.get(java.util.Calendar.MONTH), source.get(java.util.Calendar.DAY_OF_MONTH))
        }
        return utc.timeInMillis / 86_400_000.0 + 25569.0
    }

    private fun calendar(timestamp: Long, fiscal: Boolean): java.util.Calendar =
        java.util.Calendar.getInstance(if (fiscal) MADRID else java.util.TimeZone.getDefault()).apply { timeInMillis = timestamp }

    private fun formatTimestamp(timestamp: Long, locale: LocaleCode): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", javaLocale(locale)).format(Date(timestamp))

    private fun javaLocale(locale: LocaleCode): Locale =
        if (locale == LocaleCode.EN) Locale.US else Locale.forLanguageTag("es-ES")

    private fun extractFromOcr(rawText: String?, field: String): String {
        if (rawText.isNullOrBlank()) return ""
        return runCatching {
            val json = Regex("""\{[\s\S]*\}""").find(rawText)?.value ?: return ""
            JSONObject(json).optString(field, "").ifBlank { "" }
        }.getOrDefault("")
    }

    private fun round2(value: Double): Double = Math.round(value * 100.0) / 100.0

    private fun round6(value: Double): Double = Math.round(value * 1_000_000.0) / 1_000_000.0
}
