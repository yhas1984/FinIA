package com.gastos.feature.invoices

import com.gastos.domain.model.*
import com.gastos.common.LocalizedNumbers
import com.gastos.common.ManualField
import com.gastos.common.SaveState
import com.gastos.common.TaxFormRow
import com.gastos.common.reconcileTaxForm
import java.util.Locale
import kotlinx.coroutines.CancellationException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import com.gastos.domain.model.Invoice
import com.gastos.domain.model.InvoiceType
import com.gastos.domain.model.SUPPORTED_CURRENCIES
import com.gastos.domain.model.TransactionCategories
import com.gastos.repository.InvoiceRepository
import com.gastos.repository.ProductRepository
import com.gastos.feature.backup.SheetsSyncManager
import com.gastos.feature.invoices.R
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.round
import javax.inject.Inject

data class EditInvoiceUiState(
    val products: List<Product> = emptyList(),
    val defaultsReady: Boolean = true,
    val fieldErrors: Map<ManualField, String> = emptyMap(),
    val validationAttempt: Int = 0,
    val duplicates: List<DuplicateMatch> = emptyList(),
    val isLoading: Boolean = false,
    val saveState: SaveState = SaveState.Idle,
    val invoice: Invoice? = null,
    val availableCategories: List<String> = TransactionCategories.defaultExpenseCategories,
    val availableSubcategories: List<String> = emptyList(),
    val isAutonomo: Boolean = true,
    val error: String? = null,
    val lastSavedInvoiceId: Long? = null
) {
    val isSaving: Boolean get() = saveState == SaveState.Saving
    val saveResult: String? get() = (saveState as? SaveState.Error)?.message
}

enum class ExpenseEntryKind {
    FACTURA_RECIBIDA,
    FACTURA_SIMPLIFICADA,
    TICKET,
    DESCONOCIDA
}

/**
 * Form de edición de FACTURA (siempre un GASTO).
 *
 * El tipo "Ingreso" se quitó de esta pantalla porque los ingresos tienen su
 * propia edición en la pestaña Ingresos.
 */
data class EditInvoiceForm(
    val manualAmountAdjusted: Boolean = false,
    val taxes: List<TaxFormRow> = emptyList(),
    val withheldAmountRead: Double? = null,
    val withheldRateRead: Double? = null,
    val id: Long = 0,
    val fecha: Long = System.currentTimeMillis(),
    val proveedor: String = "",
    val moneda: String = "EUR",
    val total: String = "",
    val numeroFactura: String = "",
    val baseImponible: String = "",
    val cuotaIva: String = "",
    val ivaPercent: String = "0",
    val irpfPercent: String = "0.0",
    val paisCodigo: String = "ES",
    val nifEmisor: String = "",
    val nifReceptor: String = "",
    val categoria: String = "",
    val isCustomCategory: Boolean = false,
    val isCustomSubcategory: Boolean = false,
    val subcategoria: String = "",
    val notas: String = "",
    val entryKind: ExpenseEntryKind = ExpenseEntryKind.FACTURA_RECIBIDA,
    val vatEnabled: Boolean = true,
    val activityScope: String = FiscalActivity.UNKNOWN.name,
    val vatTreatment: String = TaxTreatment.UNKNOWN.name,
    val withholdingState: String = WithholdingState.UNKNOWN.name,
    val vatDeductible: String = VatDeductible.UNKNOWN.name,
    /** 0..100: turismos 50 % de IVA. */
    val vatDeductiblePct: String = "100",
    /** 0..100: turismos 0 % de IRPF salvo uso exclusivo. */
    val irpfDeductiblePct: String = "100",
    /** true cuando el usuario eligió un preset manual de afectación y no debe pisarse al cambiar categoría. */
    val deductiblePercentagesManuallyChosen: Boolean = false
) : java.io.Serializable {

    /**
     * Resultado inmutable del cálculo fiscal: cantidades derivadas a
     * partir del [total] y los porcentajes de [ivaPercent]/[irpfPercent].
     *
     * Interpretación (factura emitida/recibida en España):
     *   - [total] es el importe con IVA incluido (bruto).
     *   - [baseImponible] = OCR/manual value or total / (1 + iva%)
     *   - [ivaAmount]     = OCR/manual value or total - baseImponible
     *   - [irpfAmount]    = baseImponible * irpf%     → retención
     *   - [totalNeto]     = total - irpfAmount        → a ingresar/cobrar
     */
    data class FiscalBreakdown(
        val total: Double,
        val ivaPercent: Double?,
        val irpfPercent: Double,
        val baseImponible: Double?,
        val ivaAmount: Double?,
        val irpfAmount: Double,
        val totalNeto: Double
    )

    private companion object {
        /** Misma tolerancia que valida el guardado; el desglose no debe aceptar lo que el guardado rechaza. */
        const val FISCAL_TOLERANCE = 0.02
    }

    /**
     * Recalcula el desglose fiscal del formulario a partir de los campos
     * de texto. Es una función PURA (sin Android, sin I/O) para que pueda
     * testearse con JUnit sin Robolectric.
     *
     * Devuelve `null` si el total o los porcentajes no son numéricos
     * válidos (igual que hacía `saveInvoice()` antes con `toDoubleOrNull`).
     */
    fun recalcFiscal(locale: Locale = Locale.getDefault()): FiscalBreakdown? {
        val total = LocalizedNumbers.parse(total, locale)?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
        val iva: Double? = LocalizedNumbers.parse(ivaPercent, locale)?.takeIf { it.isFinite() && it in 0.0..100.0 }
        if (taxes.isEmpty() && ivaPercent.isNotBlank() && iva == null) return null
        val irpf: Double = LocalizedNumbers.parse(irpfPercent, locale)?.takeIf { it.isFinite() && it in 0.0..100.0 } ?: return null
        val enteredBase: Double? = LocalizedNumbers.parse(baseImponible, locale)?.takeIf { it >= 0.0 }
        if (baseImponible.isNotBlank() && enteredBase == null) return null
        val enteredCuota: Double? = LocalizedNumbers.parse(cuotaIva, locale)?.takeIf { it >= 0.0 }
        if (cuotaIva.isNotBlank() && enteredCuota == null) return null
        if (manualAmountAdjusted) {
            val parsed = TaxFormRow.parseAll(taxes, locale, moneda) ?: return null
            return FiscalBreakdown(total, if (parsed.isEmpty()) iva else DocumentTaxes.singleRate(parsed), irpf,
                enteredBase, enteredCuota ?: parsed.takeIf { it.isNotEmpty() }?.let { DocumentTaxes.total(it, TaxEffect.CHARGE) },
                withheldAmountRead ?: DocumentTaxes.total(parsed, TaxEffect.WITHHOLDING) ?: 0.0, total)
        }
        if (taxes.isNotEmpty()) {
            val parsed: List<DocumentTax> = TaxFormRow.parseAll(taxes, locale, moneda) ?: return null
            val charges: Double = DocumentTaxes.total(parsed, TaxEffect.CHARGE) ?: return null
            val hasWithholdingRow: Boolean = parsed.any { it.effect == TaxEffect.WITHHOLDING }
            val rowWithholding: Double? = DocumentTaxes.total(parsed, TaxEffect.WITHHOLDING)
            val readWithholding: Double? = withheldAmountRead?.takeIf { it > 0.0 && withheldRateRead == irpf }
            // ¿El total ya lleva descontada la retención? Solo cuando el dato lo demuestra:
            // el OCR leyó el importe retenido, o una fila de retención cuadra con la base escrita.
            // Si no, el total es bruto (base + cuotas) y la retención es informativa: pasarla a
            // reconcileTaxForm obligaría a un total que ya la llevara restada.
            val chargeBaseSum: Double = parsed
                .filter { it.effect == TaxEffect.CHARGE }
                .mapNotNull { it.base }
                .sum()
            val inferredIrpfWithholding: Double? = if (readWithholding == null && !hasWithholdingRow && irpf > 0.0 && chargeBaseSum > 0.0) {
                (chargeBaseSum * irpf / 100.0).takeIf {
                    abs(chargeBaseSum + charges - it - total) <= FISCAL_TOLERANCE
                }
            } else {
                null
            }
            val totalCarriesWithholding: Boolean = when {
                readWithholding != null -> enteredBase == null ||
                    abs(enteredBase + charges - readWithholding - total) <= FISCAL_TOLERANCE
                hasWithholdingRow && enteredBase != null && rowWithholding != null ->
                    abs(enteredBase + charges - rowWithholding - total) <= FISCAL_TOLERANCE
                inferredIrpfWithholding != null -> true
                else -> false
            }
            val result = reconcileTaxForm(
                parsed, total, enteredBase,
                (readWithholding ?: inferredIrpfWithholding).takeIf { totalCarriesWithholding }, moneda,
                totalIncludesWithholding = totalCarriesWithholding
            ) ?: return null
            val withheld: Double = when {
                hasWithholdingRow -> result.withholding
                totalCarriesWithholding -> result.withholding
                irpf > 0.0 -> result.base * irpf / 100.0
                else -> 0.0
            }
            val neto: Double = if (totalCarriesWithholding) total else total - withheld
            return FiscalBreakdown(total, DocumentTaxes.singleRate(parsed), irpf, result.base, result.charges, withheld, neto)
        }
        val manualIrpfNet: Boolean = withheldAmountRead == null && irpf > 0.0 && when {
            enteredBase != null && enteredCuota != null ->
                abs(enteredBase + enteredCuota - enteredBase * irpf / 100.0 - total) <= FISCAL_TOLERANCE
            enteredBase != null && iva != null ->
                abs(enteredBase * (1.0 + iva / 100.0 - irpf / 100.0) - total) <= FISCAL_TOLERANCE
            enteredCuota != null && iva != null && iva > 0.0 -> {
                val inferredBase = enteredCuota * 100.0 / iva
                abs(inferredBase + enteredCuota - inferredBase * irpf / 100.0 - total) <= FISCAL_TOLERANCE
            }
            else -> false
        }
        val denominatorWithIrpf = iva?.let { 1.0 + it / 100.0 - irpf / 100.0 }
        val emptyBreakdownWithIrpf = withheldAmountRead == null && irpf > 0.0 &&
            enteredBase == null && enteredCuota == null &&
            denominatorWithIrpf != null && denominatorWithIrpf > 0.0
        val withholdingDeducted: Boolean = withheldAmountRead != null || manualIrpfNet || emptyBreakdownWithIrpf
        val base: Double? = enteredBase ?: iva?.let { total / (1.0 + it / 100.0 - if (withholdingDeducted) irpf / 100.0 else 0.0) }
        if (base != null && !base.isFinite()) return null
        val irpfAmount: Double = if (withholdingDeducted && withheldAmountRead != null && withheldRateRead == irpf) {
            withheldAmountRead
        } else {
            base?.times(irpf / 100.0) ?: 0.0
        }
        // Sin tipo de IVA ni cuota escrita no hay una cuota que mostrar: el desglose
        // no debe inventar el residuo del total (caso «Sin identificar»).
        val ivaAmount: Double? = enteredCuota ?: if (iva == null) null else base?.let {
            total + (if (withholdingDeducted) irpfAmount else 0.0) - it
        }
        val neto: Double = if (withholdingDeducted) total else total - irpfAmount
        return FiscalBreakdown(total, iva, irpf, base, ivaAmount, irpfAmount, neto)
    }
}

@HiltViewModel
class EditInvoiceViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val invoiceRepository: InvoiceRepository,
    private val productRepository: ProductRepository,
    private val sheetsSyncManager: SheetsSyncManager,
    private val catalog: com.gastos.storage.CategoryCatalog? = null,
    private val savedStateHandle: SavedStateHandle,
    private val entryDefaults: com.gastos.repository.ManualEntryDefaultsProvider? = null,
    private val userProfileModePreference: com.gastos.repository.UserProfileModePreference? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(EditInvoiceUiState(defaultsReady = entryDefaults == null || savedStateHandle.get<Boolean>("defaultsReady") == true, fieldErrors = savedStateHandle.get<java.util.HashMap<String, String>>("fieldErrors").orEmpty().mapKeys { ManualField.valueOf(it.key) }, saveState = savedStateHandle.get<String>("saveError")?.let(SaveState::Error) ?: SaveState.Idle))
    val uiState: StateFlow<EditInvoiceUiState> = _uiState.asStateFlow()

    private val _form = MutableStateFlow(savedStateHandle.get<EditInvoiceForm>("draft") ?: EditInvoiceForm())
    val form: StateFlow<EditInvoiceForm> = _form.asStateFlow()

    private val restoredDraft: Boolean = savedStateHandle.contains("draft")
    private var originalInvoice: Invoice? = savedStateHandle.get<String>("original")?.let {
        runCatching { kotlinx.serialization.json.Json.decodeFromString(Invoice.serializer(), it) }.getOrNull()
    }
    private var baseline: EditInvoiceForm = savedStateHandle.get<EditInvoiceForm>("baseline") ?: _form.value
    private var lineChanges = savedStateHandle.get<String>("lineEdits")?.let {
        kotlinx.serialization.json.Json.decodeFromString<List<Product>>(it)
    }.orEmpty()
    val hasChanges: Boolean get() = _form.value != baseline || lineChanges.isNotEmpty()

    fun correctLine(product: Product, label: String, quantity: Double) {
        if (_uiState.value.isSaving || quantity <= 0 || !quantity.isFinite() || label.isBlank()) return
        val unit = product.subtotal / quantity
        if (!unit.isFinite()) return
        val corrected = product.copy(descripcion = label.trim(), cantidad = quantity, precioUnitario = unit)
        lineChanges = lineChanges.filterNot { it.id == product.id } + corrected
        savedStateHandle["lineEdits"] = kotlinx.serialization.json.Json.encodeToString(lineChanges)
        _uiState.update { state -> state.copy(products = state.products.map { if (it.id == product.id) corrected else it }) }
    }
    private fun rememberBaseline() { baseline = _form.value; savedStateHandle["baseline"] = baseline }
    private var duplicateForm: EditInvoiceForm? = null
    private var existingSubcategories: List<String?> = emptyList()

    private var catalogValues: List<com.gastos.domain.model.Category> = emptyList()
    private fun refreshCatalog() {
        val roots = catalogValues.filter { it.kind == com.gastos.domain.model.DocumentKind.EXPENSE && it.parentId.isEmpty() && !it.archived }
        val parent = roots.firstOrNull { it.name == _form.value.categoria }
        _uiState.update { it.copy(availableCategories = roots.map { category -> category.name },
            availableSubcategories = catalogValues.filter { parent != null && it.parentId == parent.id && !it.archived }.map { category -> category.name }) }
    }
    init {
        _uiState.update { it.copy(invoice = originalInvoice) }
        viewModelScope.launch { _form.collect { if (_uiState.value.defaultsReady || restoredDraft || it.id != 0L) savedStateHandle["draft"] = it } }
        viewModelScope.launch { _uiState.collect { savedStateHandle["saveError"] = it.saveResult; savedStateHandle["fieldErrors"] = java.util.HashMap(it.fieldErrors.mapKeys { entry -> entry.key.name }) } }
        catalog?.let { source -> viewModelScope.launch { source.initialize(); source.categories.collect { catalogValues = it; refreshCatalog() } } }
        userProfileModePreference?.let { pref ->
            viewModelScope.launch {
                pref.userProfileMode.collect { mode ->
                    _uiState.update { it.copy(isAutonomo = mode == com.gastos.domain.model.UserProfileMode.AUTONOMO) }
                }
            }
        }
        if (_form.value.id > 0) observeProducts(_form.value.id)
        loadAvailableCategories()
    }

    private fun observeProducts(id: Long) {
        viewModelScope.launch {
            try { productRepository.getProductsByInvoiceId(id).collect { rows -> _uiState.update { it.copy(products = rows.map { row -> lineChanges.find { it.id == row.id } ?: row }) } } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { _uiState.update { it.copy(error = failure.message ?: context.getString(com.gastos.common.R.string.manual_preferences_failed)) } }
        }
    }

    private var defaultsJob: kotlinx.coroutines.Job? = null
    fun prepareDefaults() {
        if (_uiState.value.defaultsReady || defaultsJob?.isActive == true) return
        defaultsJob = viewModelScope.launch {
            _uiState.update { it.copy(error = null) }
            try {
                val defaults = entryDefaults?.manualEntryDefaults()
                val isAutonomoMode = defaults?.profileMode != com.gastos.domain.model.ProfileMode.PERSONAL
                if (!restoredDraft && _form.value.id == 0L && defaults != null) {
                    val isAutonomo = defaults.profileMode == ProfileMode.AUTONOMO
                    _form.update {
                        it.copy(
                            moneda = defaults.currency,
                            paisCodigo = defaults.country,
                            entryKind = if (isAutonomo) ExpenseEntryKind.FACTURA_RECIBIDA else ExpenseEntryKind.TICKET,
                            vatEnabled = isAutonomo,
                            // No silent rate: the user chooses the VAT treatment, as the spec requires.
                            ivaPercent = "",
                            vatTreatment = TaxTreatment.UNKNOWN.name,
                            irpfPercent = "0",
                            withholdingState = WithholdingState.UNKNOWN.name
                        )
                    }
                    rememberBaseline()
                }
                savedStateHandle["draft"] = _form.value
                savedStateHandle["defaultsReady"] = true
                _uiState.update {
                    it.copy(
                        defaultsReady = true,
                        isAutonomo = userProfileModePreference?.userProfileMode?.value?.let { m -> m == com.gastos.domain.model.UserProfileMode.AUTONOMO } ?: isAutonomoMode,
                        error = null
                    )
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { _uiState.update { it.copy(error = failure.message) } }
        }
    }

    private fun validationFailure(errors: Map<ManualField, String>) {
        _uiState.update { it.copy(fieldErrors = errors, validationAttempt = it.validationAttempt + 1,
            saveState = SaveState.Error(errors.values.first())) }
    }

    private fun loadAvailableCategories() {
        if (catalog != null) return
        viewModelScope.launch {
            val invoices = invoiceRepository.getAllInvoices().first()
            val existing = invoices.map { it.categoria }
            existingSubcategories = invoices.mapNotNull { it.subcategoria }
            _uiState.update {
                it.copy(
                    availableCategories = TransactionCategories.availableCategories(
                        defaults = TransactionCategories.defaultExpenseCategories,
                        existing = existing
                    )
                )
            }
        }
    }

    fun loadInvoice(id: Long, locale: Locale = Locale.getDefault()) {
        if (_form.value.id == id) { _uiState.update { it.copy(defaultsReady = true) }; return }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                val invoice = invoiceRepository.getInvoiceById(id)
                if (invoice != null) {
                    originalInvoice = invoice
                    savedStateHandle["original"] = kotlinx.serialization.json.Json.encodeToString(Invoice.serializer(), invoice)
                    _form.update {
                        EditInvoiceForm(
                            manualAmountAdjusted = invoice.manualAmountAdjusted,
                            taxes = invoice.taxes.map { TaxFormRow.from(it, locale) },
                            withheldAmountRead = invoice.evidence?.document?.withholdingAmount,
                            withheldRateRead = invoice.irpfPercent,
                            id = invoice.id,
                            fecha = invoice.fecha,
                            proveedor = invoice.proveedor,
                            moneda = invoice.moneda,
                            total = LocalizedNumbers.format(invoice.total, locale),
                            numeroFactura = invoice.numeroFactura ?: "",
                            baseImponible = invoice.baseImponible?.let { LocalizedNumbers.format(it, locale) } ?: "",
                            cuotaIva = invoice.cuotaIva?.let { LocalizedNumbers.format(it, locale) } ?: "",
                            ivaPercent = invoice.ivaPercent?.let { LocalizedNumbers.format(it, locale) }.orEmpty(),
                            irpfPercent = LocalizedNumbers.format(invoice.irpfPercent, locale),
                            paisCodigo = invoice.paisCodigo,
                            nifEmisor = invoice.nifEmisor ?: "",
                            nifReceptor = invoice.nifReceptor ?: "",
                            categoria = invoice.categoria.orEmpty(),
                            isCustomCategory = invoice.categoria?.let {
                                TransactionCategories.canonicalExpenseCategory(it) !in TransactionCategories.defaultExpenseCategories
                            } ?: false,
                            isCustomSubcategory = invoice.subcategoria?.let { sub -> sub !in TransactionCategories.suggestedSubcategories(invoice.categoria, isIncome = false) } ?: false,
                            subcategoria = invoice.subcategoria.orEmpty(),
                            notas = invoice.notas ?: "",
                            activityScope = invoice.activityScope.name,
                            vatTreatment = invoice.vatTreatment.name,
                            withholdingState = invoice.withholdingState.name,
                            vatDeductible = invoice.vatDeductible.name,
                            // Se conserva el tipo documental real; UNKNOWN no se convierte en
                            // COMPLETA al abrir una fila migrada sin revisar.
                            entryKind = when (invoice.documentKind) {
                                InvoiceDocumentKind.TICKET -> ExpenseEntryKind.TICKET
                                InvoiceDocumentKind.SIMPLIFICADA_CON_NIF -> ExpenseEntryKind.FACTURA_SIMPLIFICADA
                                InvoiceDocumentKind.UNKNOWN -> ExpenseEntryKind.DESCONOCIDA
                                InvoiceDocumentKind.COMPLETA -> ExpenseEntryKind.FACTURA_RECIBIDA
                            },
                            vatDeductiblePct = invoice.vatDeductiblePct.toString(),
                            irpfDeductiblePct = invoice.irpfDeductiblePct.toString(),
                            deductiblePercentagesManuallyChosen =
                                invoice.vatDeductiblePct != 100 ||
                                invoice.irpfDeductiblePct != 100 ||
                                isVehicleExpense(invoice.categoria, invoice.subcategoria)
                        )
                    }
                    rememberBaseline()
                    _uiState.update {
                        it.copy(
                            availableSubcategories = TransactionCategories.availableSubcategories(
                                defaults = TransactionCategories.suggestedSubcategories(invoice.categoria, isIncome = false),
                                existing = existingSubcategories
                            )
                        )
                    }
                    _uiState.update { it.copy(isLoading = false, invoice = invoice, defaultsReady = true) }
                    observeProducts(id)
                } else {
                    _uiState.update {
                        it.copy(isLoading = false, error = context.getString(R.string.invoice_not_found))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, error = e.message ?: context.getString(R.string.load_invoice_error))
                }
            }
        }
    }

    fun updateTaxes(rows: List<TaxFormRow>) { if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return; _form.update { it.copy(taxes = rows, cuotaIva = "", manualAmountAdjusted = false) } }
    fun addTax(locale: Locale) { if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return;
        _form.update { form ->
            if (form.taxes.isNotEmpty()) form.copy(taxes = form.taxes + TaxFormRow(), manualAmountAdjusted = false) else {
                val fiscal = form.recalcFiscal(locale)
                val row = TaxFormRow.from(DocumentTax(name = if (form.paisCodigo == "ES") "IVA" else "Tax",
                    rate = fiscal?.ivaPercent, base = fiscal?.baseImponible, amount = fiscal?.ivaAmount,
                    treatment = if (fiscal?.ivaPercent == 0.0) TaxTreatment.ZERO_RATED else TaxTreatment.TAXABLE), locale)
                form.copy(taxes = listOf(row), manualAmountAdjusted = false)
            }
        }
    }

    fun applyInitialDateIfNew(dateMillis: Long?) {
        if (dateMillis != null && dateMillis > 0L && _form.value.id == 0L && !restoredDraft) {
            _form.update { it.copy(fecha = dateMillis) }
            rememberBaseline()
        }
    }

    fun selectEntryKind(kind: ExpenseEntryKind, locale: Locale) {
        _form.update { current ->
            when (kind) {
                ExpenseEntryKind.FACTURA_RECIBIDA, ExpenseEntryKind.FACTURA_SIMPLIFICADA -> {
                    current.copy(
                        entryKind = kind,
                        vatEnabled = true,
                        ivaPercent = "",
                        vatTreatment = TaxTreatment.UNKNOWN.name,
                        taxes = emptyList(),
                        withheldAmountRead = null,
                        withheldRateRead = null,
                        baseImponible = "",
                        cuotaIva = "",
                        manualAmountAdjusted = false
                    )
                }
                ExpenseEntryKind.TICKET -> {
                    current.copy(
                        entryKind = kind,
                        vatEnabled = false,
                        ivaPercent = "",
                        vatTreatment = TaxTreatment.UNKNOWN.name,
                        vatDeductible = VatDeductible.NO.name,
                        taxes = emptyList(),
                        withheldAmountRead = null,
                        withheldRateRead = null,
                        baseImponible = "",
                        cuotaIva = "",
                        manualAmountAdjusted = false
                    )
                }
                ExpenseEntryKind.DESCONOCIDA -> {
                    current.copy(
                        entryKind = kind,
                        vatEnabled = true,
                        ivaPercent = "",
                        vatTreatment = TaxTreatment.UNKNOWN.name,
                        vatDeductible = VatDeductible.UNKNOWN.name,
                        taxes = emptyList(),
                        withheldAmountRead = null,
                        withheldRateRead = null,
                        baseImponible = "",
                        cuotaIva = "",
                        manualAmountAdjusted = false
                    )
                }
            }
        }
        recalcBreakdownFromTotal(locale)
    }

    fun selectVatPreset(percent: Double?, locale: Locale) {
        _form.update { current ->
            val activity = runCatching { FiscalActivity.valueOf(current.activityScope) }.getOrDefault(FiscalActivity.UNKNOWN)
            if (percent == null) {
                current.copy(
                    vatEnabled = false,
                    vatTreatment = TaxTreatment.UNKNOWN.name,
                    ivaPercent = "",
                    taxes = emptyList(),
                    withheldAmountRead = null,
                    withheldRateRead = null,
                    baseImponible = "",
                    cuotaIva = "",
                    manualAmountAdjusted = false,
                    vatDeductible = suggestedDeductible(activity, TaxTreatment.UNKNOWN)
                )
            } else {
                val formatted = if (percent == percent.toLong().toDouble()) percent.toLong().toString() else percent.toString()
                val treatment = if (percent == 0.0) TaxTreatment.ZERO_RATED else TaxTreatment.TAXABLE
                current.copy(
                    vatEnabled = true,
                    vatTreatment = treatment.name,
                    ivaPercent = formatted,
                    taxes = emptyList(),
                    withheldAmountRead = null,
                    withheldRateRead = null,
                    baseImponible = "",
                    cuotaIva = "",
                    manualAmountAdjusted = false,
                    vatDeductible = suggestedDeductible(activity, treatment)
                )
            }
        }
        recalcBreakdownFromTotal(locale)
    }

    fun selectIrpfPreset(percent: Double, locale: Locale) {
        val formatted = if (percent == percent.toLong().toDouble()) percent.toLong().toString() else percent.toString()
        val recalculable = canRecalcBreakdown(_form.value, locale)
        _form.update {
            it.copy(
                irpfPercent = formatted,
                withholdingState = WithholdingState.KNOWN.name,
                taxes = it.taxes.filter { row -> row.effect != TaxEffect.WITHHOLDING },
                withheldAmountRead = null,
                withheldRateRead = null,
                baseImponible = if (recalculable) "" else it.baseImponible,
                cuotaIva = if (recalculable) "" else it.cuotaIva,
                manualAmountAdjusted = false
            )
        }
        if (recalculable) recalcBreakdownFromTotal(locale)
    }

    /**
     * Solo se puede reconstruir base/cuota cuando hay un IVA aplicable: un tipo
     * parseable o filas de impuestos. En exentas o «sin identificar» la base es
     * informativa y debe sobrevivir a los cambios de IRPF.
     */
    private fun canRecalcBreakdown(form: EditInvoiceForm, locale: Locale): Boolean =
        form.vatEnabled &&
            form.vatTreatment !in setOf(TaxTreatment.EXEMPT.name, TaxTreatment.OUT_OF_SCOPE.name) &&
            (form.taxes.isNotEmpty() || LocalizedNumbers.parse(form.ivaPercent, locale) != null)

    private fun recalcBreakdownFromTotal(locale: Locale) {
        val current = _form.value
        if (!current.vatEnabled) {
            _form.update { it.copy(baseImponible = "", cuotaIva = "") }
            return
        }
        val fiscal = current.recalcFiscal(locale) ?: return
        // El formulario muestra dos decimales; guardar el double completo en el
        // campo haría que la base/cuota visibles no cuadren con el total.
        fun display(amount: Double): String = LocalizedNumbers.format(round(amount * 100.0) / 100.0, locale)
        _form.update {
            it.copy(
                baseImponible = fiscal.baseImponible?.let { b -> display(b) } ?: "",
                cuotaIva = fiscal.ivaAmount?.let { v -> display(v) } ?: ""
            )
        }
    }

    fun updateProveedor(value: String) { if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return; _form.update { it.copy(proveedor = value) } }
    fun updateFecha(value: Long) { if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return; _form.update { it.copy(fecha = value) } }
    fun updateMoneda(value: String) { if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return; _form.update { it.copy(moneda = value) } }
    fun updateTotal(value: String, locale: Locale = Locale.getDefault()) {
        if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return
        val current = _form.value
        if (value == current.total) return
        _form.update { form ->
            if (form.taxes.isNotEmpty()) {
                // Las filas de impuestos mandan; el importe leído por OCR de la
                // retención ya no describe el total nuevo.
                form.copy(total = value, withheldAmountRead = null, withheldRateRead = null)
            } else {
                form.copy(
                    total = value,
                    baseImponible = "",
                    cuotaIva = "",
                    manualAmountAdjusted = false,
                    withheldAmountRead = null,
                    withheldRateRead = null
                )
            }
        }
        if (_form.value.taxes.isEmpty()) recalcBreakdownFromTotal(locale)
    }
    fun updateNumeroFactura(value: String) { if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return; _form.update { it.copy(numeroFactura = value) } }
    fun updateBaseImponible(value: String) { if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return; _form.update { it.copy(baseImponible = value, manualAmountAdjusted = false) } }
    fun updateCuotaIva(value: String) { if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return; _form.update { it.copy(cuotaIva = value, manualAmountAdjusted = false) } }
    fun updateActivityScope(value: FiscalActivity) {
        if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return
        _form.update {
            val treatment = runCatching { TaxTreatment.valueOf(it.vatTreatment) }.getOrDefault(TaxTreatment.UNKNOWN)
            it.copy(
                activityScope = value.name,
                vatDeductible = suggestedDeductible(value, treatment)
            )
        }
    }

    fun updateVatDeductible(value: VatDeductible) {
        if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return
        _form.update {
            val activity = runCatching { FiscalActivity.valueOf(it.activityScope) }.getOrDefault(FiscalActivity.UNKNOWN)
            val treatment = runCatching { TaxTreatment.valueOf(it.vatTreatment) }.getOrDefault(TaxTreatment.UNKNOWN)
            val forcedNo = activity == FiscalActivity.PERSONAL ||
                treatment in setOf(TaxTreatment.EXEMPT, TaxTreatment.OUT_OF_SCOPE)
            it.copy(vatDeductible = if (forcedNo) VatDeductible.NO.name else value.name)
        }
    }

    /** Presets de afectación: 100/100 general; turismo 50 % IVA y 0 % IRPF. */
    fun updateDeductiblePercentages(vatPct: Int, irpfPct: Int) {
        if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return
        _form.update {
            it.copy(
                vatDeductiblePct = vatPct.coerceIn(0, 100).toString(),
                irpfDeductiblePct = irpfPct.coerceIn(0, 100).toString(),
                vatDeductible = if (vatPct <= 0) VatDeductible.NO.name else VatDeductible.YES.name,
                deductiblePercentagesManuallyChosen = true
            )
        }
    }

    fun markWithholdingUnknown() { if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return; _form.update { it.copy(withholdingState = WithholdingState.UNKNOWN.name) } }

    fun selectVatTreatment(treatment: TaxTreatment, locale: Locale) {
        if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return
        if (treatment == TaxTreatment.TAXABLE || treatment == TaxTreatment.ZERO_RATED) {
            selectVatPreset(if (treatment == TaxTreatment.ZERO_RATED) 0.0 else 21.0, locale)
            _form.update {
                val activity = runCatching { FiscalActivity.valueOf(it.activityScope) }.getOrDefault(FiscalActivity.UNKNOWN)
                it.copy(vatTreatment = treatment.name, vatDeductible = suggestedDeductible(activity, treatment))
            }
        } else {
            _form.update {
                val activity = runCatching { FiscalActivity.valueOf(it.activityScope) }.getOrDefault(FiscalActivity.UNKNOWN)
                // Exempt/out-of-scope keep the captured informative base; total is the base when
                // none was entered. Never clear it: the workbook publishes it for the 303.
                val informativeBase = it.baseImponible.ifBlank { it.total }
                it.copy(
                    vatTreatment = treatment.name,
                    vatEnabled = false,
                    ivaPercent = "",
                    taxes = emptyList(),
                    baseImponible = informativeBase,
                    cuotaIva = "",
                    vatDeductible = suggestedDeductible(activity, treatment)
                )
            }
        }
    }

    private fun suggestedDeductible(activity: FiscalActivity, treatment: TaxTreatment): String = when {
        activity == FiscalActivity.PERSONAL -> VatDeductible.NO.name
        treatment in setOf(TaxTreatment.EXEMPT, TaxTreatment.OUT_OF_SCOPE) -> VatDeductible.NO.name
        activity == FiscalActivity.BUSINESS && treatment != TaxTreatment.UNKNOWN -> VatDeductible.YES.name
        else -> VatDeductible.UNKNOWN.name
    }

    private fun effectiveDeductible(activity: String, treatment: String, declared: String): VatDeductible {
        val a = runCatching { FiscalActivity.valueOf(activity) }.getOrDefault(FiscalActivity.UNKNOWN)
        val t = runCatching { TaxTreatment.valueOf(treatment) }.getOrDefault(TaxTreatment.UNKNOWN)
        val d = runCatching { VatDeductible.valueOf(declared) }.getOrDefault(VatDeductible.UNKNOWN)
        return when {
            a == FiscalActivity.PERSONAL -> VatDeductible.NO
            t in setOf(TaxTreatment.EXEMPT, TaxTreatment.OUT_OF_SCOPE) -> VatDeductible.NO
            a == FiscalActivity.UNKNOWN || t == TaxTreatment.UNKNOWN -> VatDeductible.UNKNOWN
            else -> d
        }
    }

    fun updateIvaPercent(value: String, locale: Locale = Locale.getDefault()) {
        if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return
        _form.update {
            it.copy(
                ivaPercent = value,
                baseImponible = "",
                cuotaIva = "",
                manualAmountAdjusted = false,
                withheldAmountRead = null,
                withheldRateRead = null
            )
        }
        recalcBreakdownFromTotal(locale)
    }

    fun updateIrpfPercent(value: String, locale: Locale = Locale.getDefault()) {
        if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return
        val recalculable = canRecalcBreakdown(_form.value, locale)
        _form.update {
            it.copy(
                irpfPercent = value,
                baseImponible = if (recalculable) "" else it.baseImponible,
                cuotaIva = if (recalculable) "" else it.cuotaIva,
                manualAmountAdjusted = false,
                withheldAmountRead = null,
                withheldRateRead = null
            )
        }
        if (recalculable) recalcBreakdownFromTotal(locale)
    }
    fun updatePaisCodigo(value: String) { if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return; _form.update { it.copy(paisCodigo = value) } }
    fun updateNifEmisor(value: String) { if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return; _form.update { it.copy(nifEmisor = value) } }
    fun updateNifReceptor(value: String) { if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return; _form.update { it.copy(nifReceptor = value) } }
    fun updateCategoria(value: String) {
        if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return
        _form.update { withVehicleDeductibleDefault(it.copy(categoria = value)) }
    }
    fun updateSubcategoria(value: String) {
        if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return
        _form.update { withVehicleDeductibleDefault(it.copy(subcategoria = value)) }
    }
    fun selectCategory(value: String?, isCustomCategory: Boolean) {
        if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return
        _form.update {
            withVehicleDeductibleDefault(
                it.copy(
                    categoria = value.orEmpty(),
                    isCustomCategory = isCustomCategory,
                    subcategoria = if (value.orEmpty() != it.categoria) "" else it.subcategoria,
                    isCustomSubcategory = if (value.orEmpty() != it.categoria) false else it.isCustomSubcategory
                )
            )
        }
        _uiState.update {
            it.copy(
                availableSubcategories = TransactionCategories.availableSubcategories(
                    defaults = TransactionCategories.suggestedSubcategories(value, isIncome = false),
                    existing = existingSubcategories
                )
            )
        }
        if (catalog != null) refreshCatalog()
    }
    fun selectSubcategory(value: String?, isCustom: Boolean) {
        if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return
        _form.update {
            withVehicleDeductibleDefault(
                it.copy(
                    subcategoria = value.orEmpty(),
                    isCustomSubcategory = isCustom
                )
            )
        }
    }

    private fun withVehicleDeductibleDefault(form: EditInvoiceForm): EditInvoiceForm {
        if (form.deductiblePercentagesManuallyChosen) return form
        return if (isVehicleExpense(form.categoria, form.subcategoria)) {
            form.copy(vatDeductiblePct = "50", irpfDeductiblePct = "0")
        } else {
            form.copy(vatDeductiblePct = "100", irpfDeductiblePct = "100")
        }
    }

    private fun isVehicleExpense(category: String?, subcategory: String?): Boolean {
        fun norm(value: String?): String = value.orEmpty().trim().lowercase(Locale.ROOT)
            .replace('á', 'a').replace('é', 'e').replace('í', 'i')
            .replace('ó', 'o').replace('ú', 'u')
        val sub = norm(subcategory)
        val cat = norm(category)
        val publicOrNonCar = setOf(
            "transporte publico", "public transport", "taxi", "tren", "metro",
            "bus", "autobus", "vuelo", "avion"
        )
        if (sub in publicOrNonCar) return false
        val vehicleSubcategories = setOf(
            "combustible", "fuel", "gasolina", "diesel", "mantenimiento", "maintenance",
            "seguro del coche", "car insurance", "aparcamiento", "parking", "peajes", "tolls",
            "vehiculo", "coche", "taller", "itv"
        )
        if (sub in vehicleSubcategories) return true
        return cat in setOf("transporte", "transport", "vehiculo", "coche")
    }
    fun updateNotas(value: String) { if (_uiState.value.isSaving || _uiState.value.saveState == SaveState.Success) return; _form.update { it.copy(notas = value) } }

    fun saveInvoice(locale: Locale = Locale.getDefault(), distinctFrom: Set<String> = emptySet()) {
        if (!_uiState.value.defaultsReady) return
        if (_uiState.value.saveState == SaveState.Saving || _uiState.value.saveState == SaveState.Success) return
        _uiState.update { it.copy(saveState = SaveState.Saving, duplicates = emptyList(), fieldErrors = emptyMap()) }
        viewModelScope.launch {
            val rawForm = _form.value
            val errors = linkedMapOf<ManualField, String>()
            val enteredAmount = LocalizedNumbers.parse(rawForm.total, locale)
            val clearStaleFiscalInParticular = !_uiState.value.isAutonomo &&
                originalInvoice != null &&
                enteredAmount != null &&
                kotlin.math.abs(originalInvoice!!.total - enteredAmount) > 0.005
            val form = if (clearStaleFiscalInParticular) {
                rawForm.copy(
                    taxes = emptyList(),
                    baseImponible = "",
                    cuotaIva = "",
                    ivaPercent = "",
                    irpfPercent = "0.0",
                    withheldAmountRead = null,
                    withheldRateRead = null,
                    vatEnabled = false
                )
            } else {
                rawForm
            }
            if (enteredAmount == null || !enteredAmount.isFinite() || enteredAmount <= 0)
                errors[ManualField.AMOUNT] = context.getString(R.string.validation_total_percentages)
            if (form.proveedor.isBlank()) errors[ManualField.CONCEPT] = context.getString(R.string.validation_provider_required)
            if (form.moneda.trim().uppercase() !in SUPPORTED_CURRENCIES)
                errors[ManualField.CURRENCY] = context.getString(R.string.validation_currency_not_supported)
            fun checkPercentage(field: ManualField, raw: String, optional: Boolean = false) {
                if (optional && raw.isBlank()) return
                val value = LocalizedNumbers.parse(raw, locale)
                if (value == null || !value.isFinite() || value !in 0.0..100.0)
                    errors[field] = context.getString(R.string.validation_total_percentages)
            }
            if (form.taxes.isEmpty()) checkPercentage(ManualField.VAT, form.ivaPercent, true)
            checkPercentage(ManualField.WITHHOLDING, form.irpfPercent)
            for ((field, raw) in listOf(ManualField.BASE to form.baseImponible, ManualField.TAX_AMOUNT to form.cuotaIva)) {
                if (raw.isNotBlank() && LocalizedNumbers.parse(raw, locale)?.let { it.isFinite() && it >= 0 } != true)
                    errors[field] = context.getString(R.string.validation_base_vat_mismatch)
            }
            if (errors.isNotEmpty()) { validationFailure(errors); return@launch }
            val fiscal = form.recalcFiscal(locale)
            if (fiscal == null || fiscal.total <= 0.0) {
                validationFailure(mapOf(ManualField.TAX_BREAKDOWN to context.getString(if (form.taxes.isNotEmpty()) com.gastos.common.R.string.taxes_inconsistent else R.string.validation_total_percentages)))
                return@launch
            }
            if (form.proveedor.isBlank()) {
                _uiState.update { it.copy(saveState = SaveState.Error(context.getString(R.string.validation_provider_required))) }
                return@launch
            }
            val enteredBase = LocalizedNumbers.parse(form.baseImponible, locale)
            val enteredCuota = LocalizedNumbers.parse(form.cuotaIva, locale)
            val totalCarriesManualIrpf = fiscal.irpfAmount > 0.0 && abs(fiscal.totalNeto - fiscal.total) <= FISCAL_TOLERANCE
            val withholding = if (form.withheldAmountRead != null || totalCarriesManualIrpf) fiscal.irpfAmount else 0.0
            val parsedTaxes: List<DocumentTax> = TaxFormRow.parseAll(form.taxes, locale, form.moneda) ?: emptyList()
            // Una única fila sin cuota con la base vacía (el usuario acaba de cambiar el
            // tratamiento) se guarda con la base del documento. Con la base vieja —100 en un
            // total de 121— el libro publicaba una base que no cuadra con la factura; con la
            // base nula, el documento quedaba sin base. Con una sola fila gravada no se toca.
            val storedTaxes: List<DocumentTax> = parsedTaxes.singleOrNull()
                ?.takeIf {
                    it.effect == TaxEffect.CHARGE && it.base == null &&
                        it.treatment in TaxFormRow.NON_TAXABLE_TREATMENTS
                }
                ?.let { only -> fiscal.baseImponible?.let { base -> listOf(only.copy(base = base)) } }
                ?: parsedTaxes
            val nonTaxable = form.vatTreatment in setOf(TaxTreatment.EXEMPT.name, TaxTreatment.OUT_OF_SCOPE.name)
            val unknownNoRate = form.vatTreatment == TaxTreatment.UNKNOWN.name && form.taxes.isEmpty() &&
                form.ivaPercent.isBlank()
            val unknownWithoutData = unknownNoRate && enteredBase == null && enteredCuota == null
            val partialManual = unknownNoRate && ((enteredBase == null) != (enteredCuota == null))
            val orphanPositiveQuota = unknownNoRate && enteredCuota != null && enteredCuota > 0.0 &&
                (enteredBase == null || enteredBase == 0.0)
            val manualZeroPair = unknownNoRate && enteredBase == 0.0 && enteredCuota == 0.0
            val vatDisabled = (!form.vatEnabled && form.taxes.isEmpty() && !nonTaxable) ||
                unknownWithoutData || manualZeroPair
            val effectiveBase = if (vatDisabled || (partialManual && enteredBase == null)) null else fiscal.baseImponible
            val effectiveVatAmount = if (vatDisabled || orphanPositiveQuota || (partialManual && enteredCuota == null)) null
                else if (nonTaxable) 0.0 else fiscal.ivaAmount
            val effectiveVatPercent = if (vatDisabled || unknownNoRate || nonTaxable) null else fiscal.ivaPercent
            val legacyMixed: Boolean = originalInvoice?.evidence?.document?.lines?.mapNotNull { it.vatPercent }?.distinct()?.size?.let { it > 1 } == true
            val rate: Double? = if (vatDisabled) null else fiscal.ivaPercent.takeUnless { legacyMixed && form.taxes.isEmpty() }
            val fiscalValuesAreConsistent = when {
                form.manualAmountAdjusted -> true
                form.taxes.isNotEmpty() -> parsedTaxes.size == form.taxes.size
                enteredBase != null && enteredCuota != null ->
                    abs(enteredBase + enteredCuota - withholding - fiscal.total) <= FISCAL_TOLERANCE &&
                        (rate == null || abs(enteredCuota - enteredBase * rate / 100.0) <= FISCAL_TOLERANCE)
                enteredBase != null && rate != null -> abs(enteredBase * (1.0 + rate / 100.0) - withholding - fiscal.total) <= FISCAL_TOLERANCE
                enteredCuota != null && rate != null -> {
                    val inferredBase = fiscal.total + withholding - enteredCuota
                    inferredBase >= -FISCAL_TOLERANCE && abs(enteredCuota - inferredBase * rate / 100.0) <= FISCAL_TOLERANCE
                }
                else -> true
            }
            if (!fiscalValuesAreConsistent) {
                validationFailure(mapOf(ManualField.BASE to context.getString(R.string.validation_base_vat_mismatch)))
                return@launch
            }
            val currency = form.moneda.trim().uppercase()
            if (currency !in SUPPORTED_CURRENCIES) {
                _uiState.update { it.copy(saveState = SaveState.Error(context.getString(R.string.validation_currency_not_supported))) }
                return@launch
            }



            try {
                // Las facturas son siempre GASTO (los ingresos se editan en su
                // propia pestaña). Forzamos el tipo aquí por si el registro
                // antiguo era INGRESO y se ha migrado al tab de Ingresos.
                // Conserva campos no editables (createdAt, imagenUri,
                // ocrRawText) del registro original para no perder la foto
                // ni el texto OCR al guardar.
                val original = originalInvoice
                val originalWithholding: Double? = original?.evidence?.document?.withholdingAmount
                // Una factura antigua sin base guardada conserva base null si el campo sigue vacío;
                // en ese caso tampoco se inventa un importe de retención: al reabrir se recalcula
                // desde el porcentaje, que sí queda persistido.
                val totalChanged: Boolean = original != null && kotlin.math.abs(original.total - fiscal.total) > 0.005
                val storesBase: Boolean = totalChanged || !(form.taxes.isEmpty() && original != null && form.baseImponible.isBlank())
                val resolvedDocumentKind = when (form.entryKind) {
                    ExpenseEntryKind.TICKET -> InvoiceDocumentKind.TICKET
                    ExpenseEntryKind.FACTURA_SIMPLIFICADA -> InvoiceDocumentKind.SIMPLIFICADA_CON_NIF
                    ExpenseEntryKind.DESCONOCIDA -> InvoiceDocumentKind.UNKNOWN
                    ExpenseEntryKind.FACTURA_RECIBIDA -> InvoiceDocumentKind.COMPLETA
                }
                val invoice = Invoice(
                    categoryId = original?.categoryId, subcategoryId = original?.subcategoryId,
                    sourceMimeType = original?.sourceMimeType, sourceName = original?.sourceName,
                    origin = original?.origin ?: "MANUAL", manualAmountAdjusted = original?.manualAmountAdjusted ?: false,
                    financialRevision = original?.financialRevision ?: 0,
                    taxes = storedTaxes,
                    evidence = (original?.evidence ?: DocumentEvidence(ScannedDocument())).copy(
                        distinctFrom = distinctFrom,
                        document = (original?.evidence?.document ?: ScannedDocument()).copy(
                            date = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(java.util.Date(form.fecha)),
                            number = form.numeroFactura.takeIf(String::isNotBlank), issuer = form.proveedor,
                            issuerTaxId = form.nifEmisor.takeIf(String::isNotBlank), recipientTaxId = form.nifReceptor.takeIf(String::isNotBlank),
                            country = form.paisCodigo, currency = currency, total = if (form.manualAmountAdjusted) original?.evidence?.document?.total else fiscal.total,
                            taxes = storedTaxes, taxesComplete = if (storedTaxes.isNotEmpty()) true else null,
                            taxBase = effectiveBase, vatAmount = effectiveVatAmount, vatPercent = effectiveVatPercent, withholdingPercent = fiscal.irpfPercent,
                            withholdingAmount = when {
                                fiscal.irpfAmount > 0.0 && storesBase -> fiscal.irpfAmount
                                // Sin retención calculada, conservar solo el importe original si el
                                // porcentaje no ha cambiado (editar otro campo no debe borrarlo ni
                                // resucitarlo cuando el usuario pone el IRPF a cero).
                                originalWithholding != null && original.irpfPercent == fiscal.irpfPercent -> originalWithholding
                                else -> null
                            }
                        )
                    ).let { edited -> com.gastos.domain.model.DocumentProvenance.markManual(original?.evidence, edited.document).copy(distinctFrom = distinctFrom) },
                    documentUuid = original?.documentUuid ?: java.util.UUID.randomUUID().toString(),
                    driveAccountId = original?.driveAccountId,
                    driveContentHash = original?.driveContentHash,
                    driveSyncError = original?.driveSyncError,
                    id = form.id,
                    fecha = form.fecha,
                    proveedor = form.proveedor.trim(),
                    tipo = InvoiceType.GASTO,
                    categoria = TransactionCategories.canonicalExpenseCategory(form.categoria),
                    subcategoria = TransactionCategories.normalizeCategory(form.subcategoria),
                    moneda = currency,
                    total = fiscal.total,
                    numeroFactura = form.numeroFactura.trim().takeIf { it.isNotBlank() },
                    baseImponible = if (vatDisabled || !storesBase) {
                        null
                    } else {
                        effectiveBase
                    },
                    cuotaIva = if (vatDisabled || (!totalChanged && form.taxes.isEmpty() && original != null && form.cuotaIva.isBlank())) {
                        null
                    } else {
                        effectiveVatAmount
                    },
                    ivaPercent = effectiveVatPercent,
                    irpfPercent = fiscal.irpfPercent,
                    activityScope = runCatching { FiscalActivity.valueOf(form.activityScope) }.getOrDefault(FiscalActivity.UNKNOWN),
                    vatTreatment = runCatching { TaxTreatment.valueOf(form.vatTreatment) }.getOrDefault(TaxTreatment.UNKNOWN),
                    withholdingState = runCatching { WithholdingState.valueOf(form.withholdingState) }.getOrDefault(WithholdingState.UNKNOWN),
                    vatDeductible = resolvedDocumentKind.let { kind ->
                        val declared = effectiveDeductible(form.activityScope, form.vatTreatment, form.vatDeductible)
                        // Sin NIF del destinatario o con justificante desconocido el IVA no se
                        // deduce, aunque el usuario hubiera marcado «Sí». Se preserva UNKNOWN
                        // cuando el problema es solo la clasificación de actividad/tratamiento.
                        if (kind == InvoiceDocumentKind.TICKET ||
                            kind == InvoiceDocumentKind.UNKNOWN ||
                            form.nifReceptor.isBlank()
                        ) VatDeductible.NO else declared
                    },
                    documentKind = resolvedDocumentKind,
                    vatDeductiblePct = form.vatDeductiblePct.toIntOrNull()?.coerceIn(0, 100) ?: 100,
                    irpfDeductiblePct = form.irpfDeductiblePct.toIntOrNull()?.coerceIn(0, 100) ?: 100,
                    paisCodigo = form.paisCodigo,
                    nifEmisor = form.nifEmisor.trim().takeIf { it.isNotBlank() },
                    nifReceptor = form.nifReceptor.trim().takeIf { it.isNotBlank() },
                    imagenUri = original?.imagenUri,
                    driveFileId = original?.driveFileId,
                    driveWebViewLink = original?.driveWebViewLink,
                    driveUploadPending = original?.driveUploadPending ?: false,
                    ocrRawText = original?.ocrRawText,
                    notas = form.notas.trim().takeIf { it.isNotBlank() },
                    createdAt = original?.createdAt ?: System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis()
                )

                val saved = if (form.id == 0L) {
                    invoice.copy(id = invoiceRepository.insertInvoice(invoice))
                } else {
                    if (lineChanges.isEmpty()) invoiceRepository.updateInvoice(invoice)
                    else invoiceRepository.updateInvoiceLines(invoice, lineChanges)
                    invoice.copy(financialRevision = invoice.financialRevision + 1)
                }
                originalInvoice = saved
                _form.update { it.copy(id = saved.id) }
                _uiState.update { it.copy(saveState = SaveState.Success, lastSavedInvoiceId = saved.id) }
                // Startup reconciliation recovers a commit interrupted before enqueue.
                try {
                    val products = productRepository.getProductsByInvoiceId(saved.id).first()
                    sheetsSyncManager.syncExpense(saved, products)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // The record is durable; remote synchronization remains pending.
                }

            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (duplicate: DuplicateDocumentException) {
                duplicateForm = form
                _uiState.update { it.copy(duplicates = duplicate.matches, saveState = SaveState.Error(context.getString(R.string.document_duplicate))) }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        saveState = SaveState.Error(context.getString(R.string.save_invoice_error_prefix, e.message.orEmpty()))
                    )
                }
            }
        }
    }

    fun dismissDuplicate() { _uiState.update { it.copy(duplicates = emptyList()) } }

    fun confirmDistinct(locale: Locale) {
        val matches: List<DuplicateMatch> = _uiState.value.duplicates
        if (matches.any { it.strength == DuplicateStrength.STRONG }) return
        val confirmed: Set<String> = if (_form.value == duplicateForm) matches.map { it.existing.version }.toSet() else emptySet()
        saveInvoice(locale, confirmed)
    }

    fun clearSaveResult() {
        _uiState.update { it.copy(saveState = SaveState.Idle) }
    }

    private companion object {
        private const val FISCAL_TOLERANCE = 0.02
    }
}
