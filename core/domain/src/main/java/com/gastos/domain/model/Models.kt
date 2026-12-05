package com.gastos.domain.model

@kotlinx.serialization.Serializable
enum class InvoiceType { GASTO, INGRESO }

@kotlinx.serialization.Serializable
data class Invoice(
    val categoryId: String? = null,
    val subcategoryId: String? = null,
    val sourceMimeType: String? = null,
    val sourceName: String? = null,
    val origin: String = "MANUAL",
    val manualAmountAdjusted: Boolean = false,
    val financialRevision: Long = 0,
    val evidence: DocumentEvidence? = null,
    val documentUuid: String = java.util.UUID.randomUUID().toString(),
    val driveAccountId: String? = null,
    val driveContentHash: String? = null,
    val driveSyncError: String? = null,
    val id: Long = 0,
    val fecha: Long,
    val proveedor: String,
    val tipo: InvoiceType,
    val categoria: String? = null,
    val subcategoria: String? = null,
    val moneda: String = "EUR",
    val total: Double,
    val numeroFactura: String? = null,
    val baseImponible: Double? = null,
    val cuotaIva: Double? = null,
    val ivaPercent: Double? = 21.0,
    val irpfPercent: Double = 0.0,
    val activityScope: FiscalActivity = FiscalActivity.UNKNOWN,
    val vatTreatment: TaxTreatment = TaxTreatment.UNKNOWN,
    val withholdingState: WithholdingState = WithholdingState.UNKNOWN,
    val vatDeductible: VatDeductible = VatDeductible.UNKNOWN,
    val documentKind: InvoiceDocumentKind = InvoiceDocumentKind.UNKNOWN,
    /** Porcentaje del IVA soportado que se deduce (turismos: 50 por defecto). */
    val vatDeductiblePct: Int = 100,
    /** Porcentaje del gasto que se deduce en IRPF (turismos: 0 salvo uso exclusivo). */
    val irpfDeductiblePct: Int = 100,
    val paisCodigo: String = "ES",
    val nifEmisor: String? = null,
    val nifReceptor: String? = null,
    val imagenUri: String? = null,
    val driveFileId: String? = null,
    val driveWebViewLink: String? = null,
    val driveUploadPending: Boolean = false,
    val ocrRawText: String? = null,
    val notas: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val taxes: List<DocumentTax> = emptyList()
) {
    /** Convierte una factura tipo INGRESO a un Income para persistirlo en la tabla correcta. */
    fun toIncome(): Income = Income(
        categoryId = categoryId, subcategoryId = subcategoryId, sourceMimeType = sourceMimeType,
        sourceName = sourceName, origin = origin, manualAmountAdjusted = manualAmountAdjusted, financialRevision = financialRevision,
        taxes = taxes,
        evidence = (evidence ?: DocumentEvidence(ScannedDocument())).copy(document =
            (evidence?.document ?: ScannedDocument()).copy(kind = "factura_emitida", country = paisCodigo,
                number = numeroFactura, issuer = proveedor, issuerTaxId = nifEmisor, recipientTaxId = nifReceptor,
                taxBase = baseImponible, vatAmount = cuotaIva, vatPercent = ivaPercent, taxes = taxes)),
        documentUuid = documentUuid,
        driveAccountId = driveAccountId,
        driveContentHash = driveContentHash,
        driveSyncError = driveSyncError,
        driveFileId = driveFileId,
        driveWebViewLink = driveWebViewLink,
        driveUploadPending = driveUploadPending,
        fecha = fecha,
        concepto = proveedor,
        monto = total,
        totalDevengado = 0.0,
        totalNeto = 0.0,
        moneda = moneda,
        fuente = proveedor,
        categoria = categoria,
        subcategoria = subcategoria,
        ivaPercent = ivaPercent,
        irpfPercent = irpfPercent,
        activityScope = activityScope,
        vatTreatment = vatTreatment,
        withholdingState = withholdingState,
        needsBaseReview = false,
        imagenUri = imagenUri,
        notas = notas,
        createdAt = createdAt,
        updatedAt = updatedAt
    )
}

@kotlinx.serialization.Serializable
data class Product(
    val id: Long = 0,
    val invoiceId: Long,
    val descripcion: String,
    val cantidad: Double = 1.0,
    val precioUnitario: Double,
    val subtotal: Double = cantidad * precioUnitario,
    val ivaPercent: Double? = 21.0,
    /** Cuota de IVA contenida en [subtotal]; los precios capturados incluyen IVA. */
    val ivaAmount: Double? = ivaPercent?.let { subtotal * it / (100.0 + it) },
    val createdAt: Long = System.currentTimeMillis(),
    val pricesIncludeTax: Boolean = true,
    val taxes: List<DocumentTax> = emptyList()
) {
    val totalIncludingTax: Double? get() = if (pricesIncludeTax) subtotal else ivaAmount?.let { subtotal + it }
}

@kotlinx.serialization.Serializable
data class Income(
    val categoryId: String? = null,
    val subcategoryId: String? = null,
    val sourceMimeType: String? = null,
    val sourceName: String? = null,
    val origin: String = "MANUAL",
    val manualAmountAdjusted: Boolean = false,
    val financialRevision: Long = 0,
    val evidence: DocumentEvidence? = null,
    val documentUuid: String = java.util.UUID.randomUUID().toString(),
    val driveAccountId: String? = null,
    val driveContentHash: String? = null,
    val driveSyncError: String? = null,
    val id: Long = 0,
    val fecha: Long,
    val concepto: String,
    val monto: Double,
    val totalDevengado: Double = 0.0,
    val totalNeto: Double = 0.0,
    val moneda: String = "EUR",
    val fuente: String? = null,
    val categoria: String? = null,
    val subcategoria: String? = null,
    val ivaPercent: Double? = 0.0,
    val irpfPercent: Double = 0.0,
    val activityScope: FiscalActivity = FiscalActivity.UNKNOWN,
    val vatTreatment: TaxTreatment = TaxTreatment.UNKNOWN,
    val withholdingState: WithholdingState = WithholdingState.UNKNOWN,
    /**
     * Ingresos anteriores al desglose base/cuota/retención. El motor no adivina la semántica de
     * «monto»: los excluye del 303/130 y avisa «revisar base».
     */
    val needsBaseReview: Boolean = false,
    val imagenUri: String? = null,
    val driveFileId: String? = null,
    val driveWebViewLink: String? = null,
    val driveUploadPending: Boolean = false,
    val notas: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val taxes: List<DocumentTax> = emptyList()
)

/**
 * Reglas fiscales de un país.
 *
 * El motor de cálculo (repercutido - soportado) es idéntico en todos los países con IVA; lo que
 * cambia de uno a otro es CUÁNDO se declara, CÓMO se llama la declaración y QUÉ plazos tiene.
 * Eso vive aquí, para que añadir un país sea rellenar datos y no tocar el motor.
 *
 * Ojo: [nombreDeclaracion] solo se rellena cuando las reglas del país (periodo y plazos) están
 * verificadas en su fuente oficial. Si no, se deja vacío y el informe se presenta como «Resumen de
 * IVA» sin nombrar ningún formulario: inventar el nombre de una declaración ajena es peor que no
 * ponerlo.
 */
@kotlinx.serialization.Serializable
enum class TaxPeriodType {
    MONTHLY, QUARTERLY, ANNUAL,
    /** El usuario decide cada cuánto declara (país sin reglas verificadas todavía). */
    USER_DEFINED;

    companion object {
        fun parse(value: String?): TaxPeriodType? = when (value?.uppercase()) {
            "MONTHLY" -> MONTHLY
            "QUARTERLY" -> QUARTERLY
            "ANNUAL" -> ANNUAL
            "USER_DEFINED" -> USER_DEFINED
            else -> null
        }
    }
}

@kotlinx.serialization.Serializable
data class CountryFiscalConfig(
    val paisCodigo: String,
    val nombrePais: String,
    val ivaRates: List<Double> = listOf(21.0),
    val irpfRate: Double? = null,
    val nifFormat: String = "",
    val nombreLeyFiscal: String = "IVA",
    /** Cada cuánto se presenta la declaración del impuesto. */
    val tipoPeriodo: TaxPeriodType = TaxPeriodType.USER_DEFINED,
    /** Nombre oficial de la declaración, SOLO si está verificado en la fuente del país. */
    val nombreDeclaracion: String? = null,
    /** Plazo orientativo por periodo, ya formateado para mostrar. */
    val plazos: Map<String, String> = emptyMap(),
    /** Tipos de retención habituales del país, además del principal. */
    val tiposRetencion: List<Double> = emptyList()
) {
    /** Etiqueta del plazo para un periodo concreto, si se conoce. */
    fun plazoDe(periodLabel: String): String? = plazos[periodLabel]

    /** El catálogo de tipos, sin repetir y ordenado de mayor a menor. */
    val tiposOrdenados: List<Double> get() = (ivaRates + tiposRetencion).distinct().sortedDescending()
}
