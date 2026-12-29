package com.gastos.feature.backup

import com.gastos.domain.model.ChatMessageRecord
import com.gastos.domain.model.CountryFiscalConfig
import com.gastos.domain.model.Income
import com.gastos.domain.model.Invoice
import com.gastos.domain.model.InvoiceType
import com.gastos.domain.model.Product
import com.gastos.repository.BackupDataset
import com.gastos.repository.FloatingButtonEdge
import com.gastos.repository.FloatingButtonPosition
import com.gastos.repository.RestorableSettings
import com.gastos.storage.InvoiceImageStorage
import kotlinx.serialization.Serializable

internal const val LEGACY_BACKUP_FORMAT_VERSION = 1
internal const val BACKUP_FORMAT_VERSION = 4
@Serializable
enum class BackupMode { DATA_ONLY, COMPLETE }

internal const val BACKUP_FILE_EXTENSION = "finai"
internal const val BACKUP_MIME_TYPE = "application/vnd.finai.backup"

@Serializable
internal data class EncryptedBackupHeader(
    val formatVersion: Int,
    val createdAt: Long,
    val appVersionName: String,
    val appVersionCode: Long,
    val databaseVersion: Int,
    val invoiceCount: Int,
    val productCount: Int,
    val incomeCount: Int,
    val imageCount: Int,
    val kdfIterations: Int,
    val salt: String,
    val keyIv: String,
    val wrappedKey: String,
    val mode: BackupMode = BackupMode.COMPLETE,
    val payloadIv: String? = null
)

data class BackupPreview(
    val createdAt: Long,
    val appVersionName: String,
    val databaseVersion: Int,
    val invoiceCount: Int,
    val productCount: Int,
    val incomeCount: Int,
    val imageCount: Int,
    val mode: BackupMode = BackupMode.COMPLETE
)

data class CloudBackupInfo(
    val fileId: String,
    val name: String,
    val createdAt: Long,
    val sizeBytes: Long,
    val preview: BackupPreview,
    val accountKey: String = "",
    val recoveredUpload: Boolean = false,
    val maintenancePending: Boolean = false,
    val legacy: Boolean = false
)

@Serializable
internal data class BackupPayloadDto(
    val formatVersion: Int = BACKUP_FORMAT_VERSION,
    val createdAt: Long,
    val invoices: List<InvoiceDto>,
    val products: List<ProductDto>,
    val incomes: List<IncomeDto>,
    val fiscalConfigs: List<FiscalConfigDto>,
    val chatMessages: List<ChatMessageDto>,
    val settings: RestorableSettingsDto,
    val automation: com.gastos.domain.model.AutomationData = com.gastos.domain.model.AutomationData(),
    val commandOperations: List<com.gastos.domain.model.CommandOperation> = emptyList()
) {
    val imageFileNames: Set<String>
        get() = (invoices.mapNotNull { it.imageFileName } +
            incomes.mapNotNull { it.imageFileName }).toSet()

    fun toDataset(restoredImages: Map<String, String>): BackupDataset = BackupDataset(
        invoices = invoices.map { it.toDomain(restoredImages) },
        products = products.map(ProductDto::toDomain),
        incomes = incomes.map { it.toDomain(restoredImages) },
        fiscalConfigs = fiscalConfigs.map(FiscalConfigDto::toDomain),
        chatMessages = chatMessages.map(ChatMessageDto::toDomain),
        automation = automation,
        commandOperations = commandOperations
    )
}

@Serializable
internal data class InvoiceDto(
    val categoryId: String? = null, val subcategoryId: String? = null,
    val sourceMimeType: String? = null, val sourceName: String? = null,
    val origin: String = "MANUAL", val manualAmountAdjusted: Boolean = false, val financialRevision: Long = 0,
    val documentUuid: String = java.util.UUID.randomUUID().toString(),
    val evidence: com.gastos.domain.model.DocumentEvidence? = null,
    val driveAccountId: String? = null,
    val driveContentHash: String? = null,
    val driveSyncError: String? = null,
    val hadImage: Boolean = false,
    val id: Long,
    val fecha: Long,
    val proveedor: String,
    val tipo: String,
    val categoria: String?,
    val subcategoria: String? = null,
    val moneda: String,
    val total: Double,
    val numeroFactura: String? = null,
    val baseImponible: Double? = null,
    val cuotaIva: Double? = null,
    val ivaPercent: Double?,
    val irpfPercent: Double,
    val activityScope: com.gastos.domain.model.FiscalActivity = com.gastos.domain.model.FiscalActivity.UNKNOWN,
    val vatTreatment: com.gastos.domain.model.TaxTreatment = com.gastos.domain.model.TaxTreatment.UNKNOWN,
    val withholdingState: com.gastos.domain.model.WithholdingState = com.gastos.domain.model.WithholdingState.UNKNOWN,
    val vatDeductible: com.gastos.domain.model.VatDeductible = com.gastos.domain.model.VatDeductible.UNKNOWN,
    val paisCodigo: String,
    val nifEmisor: String?,
    val nifReceptor: String?,
    val imageFileName: String?,
    val driveFileId: String?,
    val driveWebViewLink: String?,
    val driveUploadPending: Boolean,
    val ocrRawText: String?,
    val notas: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val taxes: List<com.gastos.domain.model.DocumentTax> = emptyList()
) {
    fun toDomain(images: Map<String, String>): Invoice = Invoice(
        categoryId = categoryId, subcategoryId = subcategoryId, sourceMimeType = sourceMimeType, sourceName = sourceName,
        origin = origin, manualAmountAdjusted = manualAmountAdjusted, financialRevision = financialRevision,
        taxes = taxes,
        documentUuid = documentUuid,
        evidence = evidence,
        driveAccountId = driveAccountId,
        driveContentHash = driveContentHash,
        driveSyncError = driveSyncError,
        id = id,
        fecha = fecha,
        proveedor = proveedor,
        tipo = InvoiceType.valueOf(tipo),
        categoria = categoria,
        subcategoria = subcategoria,
        moneda = moneda,
        total = total,
        ivaPercent = ivaPercent,
        irpfPercent = irpfPercent,
        activityScope = activityScope,
        vatTreatment = vatTreatment,
        withholdingState = withholdingState,
        vatDeductible = vatDeductible,
        paisCodigo = paisCodigo,
        nifEmisor = nifEmisor,
        nifReceptor = nifReceptor,
        numeroFactura = numeroFactura,
        baseImponible = baseImponible,
        cuotaIva = cuotaIva,
        imagenUri = imageFileName?.let(images::get),
        driveFileId = driveFileId,
        driveWebViewLink = driveWebViewLink,
        driveUploadPending = driveUploadPending,
        ocrRawText = ocrRawText,
        notas = notas,
        createdAt = createdAt,
        updatedAt = updatedAt
    )
}

@Serializable
internal data class ProductDto(
    val id: Long,
    val invoiceId: Long,
    val descripcion: String,
    val cantidad: Double,
    val precioUnitario: Double,
    val subtotal: Double,
    val ivaPercent: Double?,
    val ivaAmount: Double?,
    val createdAt: Long,
    val pricesIncludeTax: Boolean = true,
    val taxes: List<com.gastos.domain.model.DocumentTax> = emptyList()
) {
    fun toDomain(): Product = Product(
        taxes = taxes,
        pricesIncludeTax = pricesIncludeTax,
        id = id,
        invoiceId = invoiceId,
        descripcion = descripcion,
        cantidad = cantidad,
        precioUnitario = precioUnitario,
        subtotal = subtotal,
        ivaPercent = ivaPercent,
        ivaAmount = ivaAmount,
        createdAt = createdAt
    )
}

@Serializable
internal data class IncomeDto(
    val categoryId: String? = null, val subcategoryId: String? = null,
    val sourceMimeType: String? = null, val sourceName: String? = null,
    val origin: String = "MANUAL", val manualAmountAdjusted: Boolean = false, val financialRevision: Long = 0,
    val documentUuid: String = java.util.UUID.randomUUID().toString(),
    val evidence: com.gastos.domain.model.DocumentEvidence? = null,
    val driveAccountId: String? = null,
    val driveContentHash: String? = null,
    val driveSyncError: String? = null,
    val hadImage: Boolean = false,
    val driveFileId: String? = null,
    val driveWebViewLink: String? = null,
    val driveUploadPending: Boolean = false,
    val id: Long,
    val fecha: Long,
    val concepto: String,
    val monto: Double,
    val totalDevengado: Double,
    val totalNeto: Double,
    val moneda: String,
    val fuente: String?,
    val categoria: String?,
    val subcategoria: String? = null,
    val ivaPercent: Double?,
    val irpfPercent: Double,
    val activityScope: com.gastos.domain.model.FiscalActivity = com.gastos.domain.model.FiscalActivity.UNKNOWN,
    val vatTreatment: com.gastos.domain.model.TaxTreatment = com.gastos.domain.model.TaxTreatment.UNKNOWN,
    val withholdingState: com.gastos.domain.model.WithholdingState = com.gastos.domain.model.WithholdingState.UNKNOWN,
    val imageFileName: String?,
    val notas: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val taxes: List<com.gastos.domain.model.DocumentTax> = emptyList()
) {
    fun toDomain(images: Map<String, String>): Income = Income(
        categoryId = categoryId, subcategoryId = subcategoryId, sourceMimeType = sourceMimeType, sourceName = sourceName,
        origin = origin, manualAmountAdjusted = manualAmountAdjusted, financialRevision = financialRevision,
        taxes = taxes,
        documentUuid = documentUuid,
        evidence = evidence,
        driveAccountId = driveAccountId,
        driveContentHash = driveContentHash,
        driveSyncError = driveSyncError,
        driveFileId = driveFileId,
        driveWebViewLink = driveWebViewLink,
        driveUploadPending = driveUploadPending,
        id = id,
        fecha = fecha,
        concepto = concepto,
        monto = monto,
        totalDevengado = totalDevengado,
        totalNeto = totalNeto,
        moneda = moneda,
        fuente = fuente,
        categoria = categoria,
        subcategoria = subcategoria,
        ivaPercent = ivaPercent,
        irpfPercent = irpfPercent,
        activityScope = activityScope,
        vatTreatment = vatTreatment,
        withholdingState = withholdingState,
        imagenUri = imageFileName?.let(images::get),
        notas = notas,
        createdAt = createdAt,
        updatedAt = updatedAt
    )
}

@Serializable
internal data class FiscalConfigDto(
    val paisCodigo: String,
    val nombrePais: String,
    val ivaRates: List<Double>,
    val irpfRate: Double?,
    val nifFormat: String,
    val nombreLeyFiscal: String
) {
    fun toDomain(): CountryFiscalConfig = CountryFiscalConfig(
        paisCodigo = paisCodigo,
        nombrePais = nombrePais,
        ivaRates = ivaRates,
        irpfRate = irpfRate,
        nifFormat = nifFormat,
        nombreLeyFiscal = nombreLeyFiscal
    )
}

@Serializable
internal data class ChatMessageDto(
    val id: Long,
    val role: String,
    val visibleText: String,
    val contextText: String?,
    val includeInContext: Boolean,
    val createdAt: Long,
    val operationUuid: String? = null,
    val documentUuid: String? = null,
    val documentKind: String? = null
) {
    fun toDomain(): ChatMessageRecord = ChatMessageRecord(
        id = id,
        operationUuid = operationUuid,
        documentUuid = documentUuid,
        documentKind = documentKind,
        role = role,
        visibleText = visibleText,
        contextText = contextText,
        includeInContext = includeInContext,
        createdAt = createdAt
    )
}

@Serializable
internal data class FloatingButtonPositionDto(
    val edge: String,
    val verticalFraction: Float
) {
    fun toDomain(): FloatingButtonPosition? {
        val parsedEdge = runCatching { FloatingButtonEdge.valueOf(edge) }.getOrNull() ?: return null
        return FloatingButtonPosition(parsedEdge, verticalFraction).normalized()
    }

    companion object {
        fun from(position: FloatingButtonPosition): FloatingButtonPositionDto {
            val normalized = position.normalized()
            return FloatingButtonPositionDto(normalized.edge.name, normalized.verticalFraction)
        }
    }
}

@Serializable
internal data class RestorableSettingsDto(
    val systemInstructions: String,
    val defaultCurrency: String,
    val defaultCountry: String,
    val darkMode: String,
    val dashboardWidgetOrder: List<String> = emptyList(),
    val dashboardHiddenWidgets: List<String> = emptyList(),
    val floatingButtonPositions: Map<String, FloatingButtonPositionDto> = emptyMap(),
    /** Ausente en backups antiguos: false para no activar la reforma por sorpresa. */
    val defaultCountryChosen: Boolean? = false,
    val fiscalSetup: com.gastos.domain.model.SpanishFiscalSetup = com.gastos.domain.model.SpanishFiscalSetup(),
    val ledgerRole: String? = null,
    val businessName: String? = null,
    val monthlyBudget: Double? = null,
    /** Null denotes legacy archives. An empty map deliberately clears this ledger's limits. */
    val budgetsByCurrency: Map<String, Double>? = null
) {
    fun toDomain(): RestorableSettings = RestorableSettings(
        systemInstructions = systemInstructions,
        defaultCurrency = defaultCurrency,
        defaultCountry = defaultCountry,
        defaultCountryChosen = defaultCountryChosen,
        darkMode = darkMode,
        dashboardWidgetOrder = dashboardWidgetOrder,
        dashboardHiddenWidgets = dashboardHiddenWidgets,
        floatingButtonPositions = floatingButtonPositions.mapNotNull { (id, position) ->
            position.toDomain()?.let { id to it }
        }.toMap(),
        fiscalSetup = fiscalSetup, ledgerRole = ledgerRole, businessName = businessName,
        monthlyBudget = monthlyBudget, budgetsByCurrency = budgetsByCurrency
    )
}

internal fun BackupDataset.toDto(
    createdAt: Long,
    settings: RestorableSettings,
    imageStorage: InvoiceImageStorage,
    mode: BackupMode = BackupMode.COMPLETE
): BackupPayloadDto = BackupPayloadDto(
    automation = automation.copy(records = automation.records.filter { it.type != "SYNC" }),
    createdAt = createdAt,
    invoices = invoices.map { invoice ->
        InvoiceDto(
            categoryId = invoice.categoryId, subcategoryId = invoice.subcategoryId,
            sourceMimeType = invoice.sourceMimeType, sourceName = invoice.sourceName,
            origin = invoice.origin, manualAmountAdjusted = invoice.manualAmountAdjusted, financialRevision = invoice.financialRevision,
            taxes = invoice.taxes,
            documentUuid = invoice.documentUuid,
            evidence = invoice.evidence,
            driveAccountId = invoice.driveAccountId,
            driveContentHash = invoice.driveContentHash,
            driveSyncError = invoice.driveSyncError,
            hadImage = invoice.imagenUri != null || invoice.driveFileId != null || invoice.driveSyncError == "MISSING_SOURCE",
            id = invoice.id,
            fecha = invoice.fecha,
            proveedor = invoice.proveedor,
            tipo = invoice.tipo.name,
            categoria = invoice.categoria,
            subcategoria = invoice.subcategoria,
            moneda = invoice.moneda,
            total = invoice.total,
            ivaPercent = invoice.ivaPercent,
            irpfPercent = invoice.irpfPercent,
            activityScope = invoice.activityScope,
            vatTreatment = invoice.vatTreatment,
            withholdingState = invoice.withholdingState,
            vatDeductible = invoice.vatDeductible,
            paisCodigo = invoice.paisCodigo,
            nifEmisor = invoice.nifEmisor,
            nifReceptor = invoice.nifReceptor,
            numeroFactura = invoice.numeroFactura,
            baseImponible = invoice.baseImponible,
            cuotaIva = invoice.cuotaIva,
            imageFileName = if (mode == BackupMode.COMPLETE) imageStorage.managedFile(invoice.imagenUri)?.name else null,
            driveFileId = invoice.driveFileId,
            driveWebViewLink = invoice.driveWebViewLink,
            driveUploadPending = invoice.driveUploadPending,
            ocrRawText = invoice.ocrRawText,
            notas = invoice.notas,
            createdAt = invoice.createdAt,
            updatedAt = invoice.updatedAt
        )
    },
    products = products.map { product ->
        ProductDto(
            taxes = product.taxes,
            pricesIncludeTax = product.pricesIncludeTax,
            id = product.id,
            invoiceId = product.invoiceId,
            descripcion = product.descripcion,
            cantidad = product.cantidad,
            precioUnitario = product.precioUnitario,
            subtotal = product.subtotal,
            ivaPercent = product.ivaPercent,
            ivaAmount = product.ivaAmount,
            createdAt = product.createdAt
        )
    },
    incomes = incomes.map { income ->
        IncomeDto(
            categoryId = income.categoryId, subcategoryId = income.subcategoryId,
            sourceMimeType = income.sourceMimeType, sourceName = income.sourceName,
            origin = income.origin, manualAmountAdjusted = income.manualAmountAdjusted, financialRevision = income.financialRevision,
            taxes = income.taxes,
            documentUuid = income.documentUuid,
            evidence = income.evidence,
            driveAccountId = income.driveAccountId,
            driveContentHash = income.driveContentHash,
            driveSyncError = income.driveSyncError,
            driveFileId = income.driveFileId,
            driveWebViewLink = income.driveWebViewLink,
            driveUploadPending = income.driveUploadPending,
            hadImage = income.imagenUri != null || income.driveFileId != null || income.driveSyncError == "MISSING_SOURCE",
            id = income.id,
            fecha = income.fecha,
            concepto = income.concepto,
            monto = income.monto,
            totalDevengado = income.totalDevengado,
            totalNeto = income.totalNeto,
            moneda = income.moneda,
            fuente = income.fuente,
            categoria = income.categoria,
            subcategoria = income.subcategoria,
            ivaPercent = income.ivaPercent,
            irpfPercent = income.irpfPercent,
            activityScope = income.activityScope,
            vatTreatment = income.vatTreatment,
            withholdingState = income.withholdingState,
            imageFileName = if (mode == BackupMode.COMPLETE) imageStorage.managedFile(income.imagenUri)?.name else null,
            notas = income.notas,
            createdAt = income.createdAt,
            updatedAt = income.updatedAt
        )
    },
    fiscalConfigs = fiscalConfigs.map { config ->
        FiscalConfigDto(
            paisCodigo = config.paisCodigo,
            nombrePais = config.nombrePais,
            ivaRates = config.ivaRates,
            irpfRate = config.irpfRate,
            nifFormat = config.nifFormat,
            nombreLeyFiscal = config.nombreLeyFiscal
        )
    },
    chatMessages = chatMessages.map { message ->
        ChatMessageDto(
            id = message.id,
            operationUuid = message.operationUuid,
            documentUuid = message.documentUuid,
            documentKind = message.documentKind,
            role = message.role,
            visibleText = message.visibleText,
            contextText = message.contextText,
            includeInContext = message.includeInContext,
            createdAt = message.createdAt
        )
    },
    commandOperations = commandOperations,
    settings = RestorableSettingsDto(
        systemInstructions = settings.systemInstructions,
        defaultCurrency = settings.defaultCurrency,
        defaultCountry = settings.defaultCountry,
        defaultCountryChosen = settings.defaultCountryChosen,
        darkMode = settings.darkMode,
        dashboardWidgetOrder = settings.dashboardWidgetOrder,
        dashboardHiddenWidgets = settings.dashboardHiddenWidgets,
        floatingButtonPositions = settings.floatingButtonPositions.mapValues { (_, position) ->
            FloatingButtonPositionDto.from(position)
        },
        fiscalSetup = settings.fiscalSetup, ledgerRole = settings.ledgerRole, businessName = settings.businessName,
        monthlyBudget = settings.monthlyBudget, budgetsByCurrency = settings.budgetsByCurrency
    )
)
