package com.gastos.feature.invoices

import com.gastos.domain.model.DisplayRegion.text as bilingual

import com.gastos.common.LocalizedNumbers
import com.gastos.common.SaveState
import com.gastos.domain.model.FiscalActivity
import com.gastos.domain.model.TaxTreatment
import com.gastos.domain.model.VatDeductible
import com.gastos.domain.model.WithholdingState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import com.gastos.common.design.EssentialSection
import com.gastos.common.design.*
import com.gastos.common.ManualField
import com.gastos.common.ManualSection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import com.gastos.common.design.EssentialHeader
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gastos.domain.model.TransactionCategories
import com.gastos.extension.fromDatePickerUtcMillis
import com.gastos.extension.toDatePickerUtcMillis
import com.gastos.feature.invoices.R
import java.text.SimpleDateFormat
import java.util.*

/**
 * Selector Factura/Ticket para fuente grande (200 %). Mantiene el estado visible
 * con relleno, borde y check (no solo color) y expone semántica de radio button.
 */
@Composable
private fun EntryKindChoice(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = if (selected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditInvoiceScreen(
    invoiceId: Long,
    onNavigateBack: () -> Unit,
    viewModel: EditInvoiceViewModel = hiltViewModel(),
    initialDateMillis: Long? = null,
    onSaved: (savedId: Long, provider: String, total: Double, currency: String, vatPercent: Double?, dateMillis: Long) -> Unit = { _, _, _, _, _, _ -> },
    onScanWithAi: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val form by viewModel.form.collectAsStateWithLifecycle()
    val locale = LocalLocale.current.platformLocale
    val scrollState = rememberScrollState()
    var showDiscard by rememberSaveable { mutableStateOf(false) }
    fun requestBack() { if (!uiState.isSaving) { if (viewModel.hasChanges) showDiscard = true else onNavigateBack() } }
    BackHandler { requestBack() }
    if (showDiscard) AlertDialog(onDismissRequest = { showDiscard = false },
        title = { Text(stringResource(com.gastos.common.R.string.essential_discard_title)) },
        confirmButton = { TextButton(onClick = { showDiscard = false; onNavigateBack() }) { Text(stringResource(com.gastos.common.R.string.essential_discard)) } },
        dismissButton = { TextButton(onClick = { showDiscard = false }) { Text(stringResource(com.gastos.common.R.string.essential_keep_editing)) } })
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    var showCategoryPicker by rememberSaveable { mutableStateOf(false) }
    var showSubcategoryPicker by rememberSaveable { mutableStateOf(false) }
    var showCurrencySheet by rememberSaveable { mutableStateOf(false) }
    var showNoProviderConfirm by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(invoiceId, initialDateMillis) {
        if (invoiceId > 0) {
            viewModel.loadInvoice(invoiceId, locale)
        } else {
            viewModel.prepareDefaults()
            viewModel.applyInitialDateIfNew(initialDateMillis)
        }
    }

    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    LaunchedEffect(uiState.isSaving) {
        if (uiState.isSaving) {
            showDatePicker = false; showCategoryPicker = false; showSubcategoryPicker = false
            keyboard?.hide(); focus.clearFocus()
        }
    }

    LaunchedEffect(uiState.saveState) {
        if (uiState.saveState == SaveState.Success) {
            val totalVal = LocalizedNumbers.parse(form.total, locale) ?: 0.0
            val vatVal = if (form.vatEnabled) LocalizedNumbers.parse(form.ivaPercent, locale) else null
            val savedId = uiState.lastSavedInvoiceId ?: invoiceId
            onSaved(savedId, form.proveedor.ifBlank { bilingual("Sin proveedor", "No merchant") }, totalVal, form.moneda, vatVal, form.fecha)
            viewModel.clearSaveResult()
            onNavigateBack()
        }
    }

    if (uiState.duplicates.isNotEmpty()) {
        AlertDialog(onDismissRequest = viewModel::dismissDuplicate,
            title = { Text(stringResource(R.string.document_duplicate)) },
            text = { Column {
                uiState.duplicates.forEach { match ->
                    val record = match.existing
                    Text("${record.issuer} · ${record.number.orEmpty()} · ${record.date} · ${record.amount} ${record.currency}")
                }
                Text(stringResource(R.string.document_duplicate_help))
            } },
            confirmButton = {
                if (uiState.duplicates.none { it.strength == com.gastos.domain.model.DuplicateStrength.STRONG }) {
                    TextButton(onClick = { viewModel.confirmDistinct(locale) }) { Text(stringResource(R.string.document_distinct)) }
                }
            },
            dismissButton = { TextButton(onClick = viewModel::dismissDuplicate) { Text(stringResource(R.string.document_correct)) } })
    }

    val totalValue = LocalizedNumbers.parse(form.total, locale)
    val canSave = uiState.defaultsReady && !uiState.isLoading && !uiState.isSaving && (totalValue != null && totalValue > 0.0)
    val saveDescription = stringResource(R.string.save)
    val headerTitle = when {
        invoiceId <= 0 -> bilingual("Nuevo gasto", "New expense")
        form.entryKind == ExpenseEntryKind.TICKET -> stringResource(R.string.edit_ticket)
        else -> stringResource(R.string.edit_invoice)
    }
    CompositionLocalProvider(LocalManualInputEnabled provides !uiState.isSaving) {
    Scaffold(
        topBar = {
            EssentialHeader(headerTitle, { requestBack() }) {
                IconButton(onClick = onScanWithAi, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.PhotoCamera, contentDescription = bilingual("Escanear con IA", "Scan with AI"))
                }
            }
        },
        bottomBar = {
            Surface(tonalElevation = 2.dp) {
                Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (uiState.fieldErrors.isEmpty()) uiState.saveResult?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(
                    onClick = {
                        if (form.proveedor.isBlank()) showNoProviderConfirm = true
                        else viewModel.saveInvoice(locale)
                    },
                    enabled = canSave,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .semantics { contentDescription = saveDescription }) {
                    if (uiState.isSaving) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary); Spacer(Modifier.width(8.dp)) }
                    Text(stringResource(if (uiState.isSaving) com.gastos.common.R.string.manual_saving else com.gastos.common.R.string.manual_save_expense))
                }
                }
            }
        }
    ) { padding ->
        if (!uiState.defaultsReady || uiState.isLoading) {
            Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(EssentialLayout.fieldSpacing)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(if (invoiceId > 0) com.gastos.common.R.string.manual_loading_document else com.gastos.common.R.string.manual_loading_preferences))
                uiState.error?.let { Text(it, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { if (invoiceId > 0) viewModel.loadInvoice(invoiceId, locale) else viewModel.prepareDefaults() }) { Text(stringResource(com.gastos.common.R.string.manual_retry_preferences)) }
                }
            }
        } else Column(Modifier.fillMaxSize().padding(padding).verticalScroll(scrollState).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(EssentialLayout.fieldSpacing)) {
            // 1. Tipo documental: Factura recibida / Ticket. A 200 % se apila para no solapar.
            if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.5f) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    EntryKindChoice(
                        label = bilingual("Factura recibida", "Purchase invoice"),
                        selected = form.entryKind == ExpenseEntryKind.FACTURA_RECIBIDA,
                        enabled = !uiState.isSaving,
                        onClick = { viewModel.selectEntryKind(ExpenseEntryKind.FACTURA_RECIBIDA, locale) }
                    )
                    EntryKindChoice(
                        label = bilingual("Ticket", "Receipt"),
                        selected = form.entryKind == ExpenseEntryKind.TICKET,
                        enabled = !uiState.isSaving,
                        onClick = { viewModel.selectEntryKind(ExpenseEntryKind.TICKET, locale) }
                    )
                }
            } else {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    SegmentedButton(
                        selected = form.entryKind == ExpenseEntryKind.FACTURA_RECIBIDA,
                        onClick = { viewModel.selectEntryKind(ExpenseEntryKind.FACTURA_RECIBIDA, locale) },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        enabled = !uiState.isSaving,
                        colors = brandSegmentedButtonColors()
                    ) { Text(bilingual("Factura recibida", "Purchase invoice")) }
                    SegmentedButton(
                        selected = form.entryKind == ExpenseEntryKind.TICKET,
                        onClick = { viewModel.selectEntryKind(ExpenseEntryKind.TICKET, locale) },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        enabled = !uiState.isSaving,
                        colors = brandSegmentedButtonColors()
                    ) { Text(bilingual("Ticket", "Receipt")) }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(
                    selected = form.entryKind == ExpenseEntryKind.FACTURA_SIMPLIFICADA,
                    onClick = { viewModel.selectEntryKind(ExpenseEntryKind.FACTURA_SIMPLIFICADA, locale) },
                    label = { Text(bilingual("Simplificada con NIF", "Simplified invoice with tax ID")) },
                    enabled = !uiState.isSaving,
                    modifier = Modifier.heightIn(min = 48.dp),
                    colors = brandFilterChipColors()
                )
                FilterChip(
                    selected = form.entryKind == ExpenseEntryKind.DESCONOCIDA,
                    onClick = { viewModel.selectEntryKind(ExpenseEntryKind.DESCONOCIDA, locale) },
                    label = { Text(bilingual("Tipo desconocido", "Unknown type")) },
                    enabled = !uiState.isSaving,
                    modifier = Modifier.heightIn(min = 48.dp),
                    colors = brandFilterChipColors()
                )
            }
            if (form.entryKind == ExpenseEntryKind.DESCONOCIDA ||
                (form.entryKind != ExpenseEntryKind.TICKET && form.nifReceptor.isBlank())
            ) {
                Text(
                    if (form.entryKind == ExpenseEntryKind.DESCONOCIDA)
                        bilingual("Tipo de justificante desconocido: el IVA no se deducirá hasta que indiques una factura con tu NIF.", "Unknown document type. Enter an invoice with your tax ID to include VAT.")
                    else bilingual("Sin NIF del destinatario: el IVA no será deducible.", "The recipient tax ID is missing. VAT will be excluded."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            // 2. Total + EUR · Cambiar
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                ManualTextField(form.total, { viewModel.updateTotal(it, locale) }, stringResource(R.string.total),
                    field = ManualField.AMOUNT, errors = uiState.fieldErrors, attempt = uiState.validationAttempt, numeric = true, modifier = Modifier.weight(1f))
                OutlinedButton(
                    onClick = { showCurrencySheet = true },
                    enabled = !uiState.isSaving,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(bilingual("${form.moneda} · Cambiar", "${form.moneda} · Change"))
                }
            }
            if (!form.moneda.equals("EUR", ignoreCase = true)) {
                Text(
                    text = bilingual("El resumen se calculará en ${form.moneda}", "Summary currency · ${form.moneda}"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 3. FiscalRow visible bajo Total (IVA + IRPF + resumen Base/IVA) solo en Autónomo
            if (uiState.isAutonomo) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(bilingual("Actividad", "Business"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(FiscalActivity.BUSINESS to bilingual("Actividad", "Business"), FiscalActivity.PERSONAL to "Personal", FiscalActivity.UNKNOWN to bilingual("Sin clasificar", "Unclassified")).forEach { (value, label) ->
                        FilterChip(
                            selected = form.activityScope == value.name,
                            onClick = { viewModel.updateActivityScope(value) },
                            label = { Text(label) },
                            enabled = !uiState.isSaving,
                            modifier = Modifier.heightIn(min = 48.dp),
                            colors = brandFilterChipColors()
                        )
                    }
                }
                Text("IVA", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val selectedVat = if (form.vatEnabled) LocalizedNumbers.parse(form.ivaPercent, locale) else null
                    listOf(21.0 to "21 %", 10.0 to "10 %", 4.0 to "4 %", 0.0 to "0 %").forEach { (rate, label) ->
                        FilterChip(
                            selected = form.vatTreatment != TaxTreatment.UNKNOWN.name && form.vatEnabled && selectedVat == rate,
                            onClick = { viewModel.selectVatPreset(rate, locale) },
                            label = { Text(label) },
                            enabled = !uiState.isSaving,
                            modifier = Modifier.heightIn(min = 48.dp),
                            colors = brandFilterChipColors()
                        )
                    }
                    listOf(
                        TaxTreatment.EXEMPT to bilingual("Exenta art. 20", "Exempt under Art. 20"),
                        TaxTreatment.OUT_OF_SCOPE to bilingual("Cliente fuera de España", "Customer outside Spain"),
                        TaxTreatment.UNKNOWN to bilingual("Sin identificar", "Unknown")
                    ).forEach { (treatment, label) ->
                        FilterChip(
                            selected = form.vatTreatment == treatment.name,
                            onClick = { viewModel.selectVatTreatment(treatment, locale) },
                            label = { Text(label) },
                            enabled = !uiState.isSaving,
                            modifier = Modifier.heightIn(min = 48.dp),
                            colors = brandFilterChipColors()
                        )
                    }
                }
                val nonTaxable = form.vatTreatment in setOf(TaxTreatment.EXEMPT.name, TaxTreatment.OUT_OF_SCOPE.name)
                if (nonTaxable) {
                    Text(
                        text = if (form.vatTreatment == TaxTreatment.EXEMPT.name) {
                            bilingual("No incluida en el resultado de IVA: operación exenta.", "Exempt transaction excluded from VAT.")
                        } else {
                            bilingual("No incluida en el resultado de IVA: operación no sujeta.", "Outside the scope of VAT.")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else if (!form.vatEnabled) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = bilingual("Este ticket no entrará en el resumen de IVA.", "This receipt will be excluded from the VAT summary."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { viewModel.selectVatPreset(21.0, locale) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(bilingual("Añadir IVA", "Add VAT"))
                        }
                    }
                }
                Text("IRPF", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val selectedIrpf = LocalizedNumbers.parse(form.irpfPercent, locale) ?: 0.0
                    listOf(15.0 to "15 %", 7.0 to "7 %", 0.0 to "0 %").forEach { (rate, label) ->
                        FilterChip(
                            selected = selectedIrpf == rate && form.withholdingState == WithholdingState.KNOWN.name,
                            onClick = { viewModel.selectIrpfPreset(rate, locale) },
                            label = { Text(label) },
                            enabled = !uiState.isSaving,
                            modifier = Modifier.heightIn(min = 48.dp),
                            colors = brandFilterChipColors()
                        )
                    }
                    FilterChip(
                        selected = form.withholdingState == WithholdingState.UNKNOWN.name,
                        onClick = { viewModel.markWithholdingUnknown() },
                        label = { Text(bilingual("Sin identificar", "Unknown")) },
                        enabled = !uiState.isSaving,
                        modifier = Modifier.heightIn(min = 48.dp),
                        colors = brandFilterChipColors()
                    )
                }
                Text("IVA deducible", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val activity = runCatching { FiscalActivity.valueOf(form.activityScope) }.getOrDefault(FiscalActivity.UNKNOWN)
                val treatment = runCatching { TaxTreatment.valueOf(form.vatTreatment) }.getOrDefault(TaxTreatment.UNKNOWN)
                val deductibleApplies = activity == FiscalActivity.BUSINESS &&
                    treatment in setOf(TaxTreatment.TAXABLE, TaxTreatment.ZERO_RATED)
                val forcedNo = activity == FiscalActivity.PERSONAL || nonTaxable
                if (deductibleApplies) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(VatDeductible.YES to bilingual("Sí", "Yes"), VatDeductible.NO to "No", VatDeductible.UNKNOWN to bilingual("Sin identificar", "Unknown")).forEach { (value, label) ->
                            FilterChip(
                                selected = form.vatDeductible == value.name,
                                onClick = { viewModel.updateVatDeductible(value) },
                                label = { Text(label) },
                                enabled = !uiState.isSaving,
                                modifier = Modifier.heightIn(min = 48.dp),
                                colors = brandFilterChipColors()
                            )
                        }
                    }
                    if (form.vatDeductible != VatDeductible.NO.name) {
                        Text(if (locale.language == "en") "Business use" else "Afectación", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            FilterChip(
                                selected = form.vatDeductiblePct == "100" && form.irpfDeductiblePct == "100",
                                onClick = { viewModel.updateDeductiblePercentages(100, 100) },
                                label = { Text("100 % IVA · 100 % IRPF") },
                                enabled = !uiState.isSaving,
                                modifier = Modifier.heightIn(min = 48.dp),
                                colors = brandFilterChipColors()
                            )
                            FilterChip(
                                selected = form.vatDeductiblePct == "50" && form.irpfDeductiblePct == "0",
                                onClick = { viewModel.updateDeductiblePercentages(50, 0) },
                                label = { Text(if (locale.language == "en") "Car · VAT 50% · IRPF 0%" else "Turismo 50 % IVA · 0 % IRPF") },
                                enabled = !uiState.isSaving,
                                modifier = Modifier.heightIn(min = 48.dp),
                                colors = brandFilterChipColors()
                            )
                        }
                    }
                    if (form.vatDeductible != VatDeductible.NO.name) {
                        var showMixed by remember { mutableStateOf(false) }
                        val english = locale.language == "en"
                        TextButton(onClick = { showMixed = true }, enabled = !uiState.isSaving) {
                            Text((if (english) "Mixed use" else "Uso mixto") +
                                " · IVA ${form.vatDeductiblePct}% · IRPF ${form.irpfDeductiblePct}%")
                        }
                        if (showMixed) {
                            var vat by remember { mutableStateOf(form.vatDeductiblePct) }
                            var irpf by remember { mutableStateOf(form.irpfDeductiblePct) }
                            AlertDialog(onDismissRequest = { showMixed = false },
                                title = { Text(if (english) "Deductible share" else "Porcentaje deducible") },
                                text = {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedTextField(vat, { vat = it }, label = { Text("IVA (%)") })
                                        OutlinedTextField(irpf, { irpf = it }, label = { Text("IRPF (%)") })
                                    }
                                }, confirmButton = {
                                    Button(enabled = vat.toIntOrNull() in 0..100 && irpf.toIntOrNull() in 0..100,
                                        onClick = { viewModel.updateDeductiblePercentages(vat.toInt(), irpf.toInt()); showMixed = false }) {
                                        Text(if (english) "Apply" else "Aplicar")
                                    }
                                })
                        }
                    }
                    if (form.entryKind == ExpenseEntryKind.TICKET) {
                        Text(bilingual("Ticket: pide factura con tu NIF para deducir el IVA.", "Request an invoice with your tax ID to review VAT deductibility."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    Text(
                        text = when {
                            forcedNo -> bilingual("No aplica", "Not applicable")
                            else -> bilingual("Sin identificar", "Unknown")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                form.recalcFiscal(locale)?.let { fiscal ->
                    val parts = buildList {
                        fiscal.baseImponible?.let { add("Base ${com.gastos.domain.model.formatMoney(it, form.moneda, locale)}") }
                        fiscal.ivaAmount?.let { add("IVA ${com.gastos.domain.model.formatMoney(it, form.moneda, locale)}") }
                        if (fiscal.irpfAmount > 0.0) {
                            add("Retención −${com.gastos.domain.model.formatMoney(fiscal.irpfAmount, form.moneda, locale)}")
                        }
                    }
                    if (parts.isNotEmpty()) {
                        Text(
                            text = parts.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            }

            // 4. Proveedor (opcional con confirmación)
            ManualTextField(form.proveedor, viewModel::updateProveedor, stringResource(R.string.provider),
                field = ManualField.CONCEPT, errors = uiState.fieldErrors, attempt = uiState.validationAttempt)
            // Fecha
            OutlinedTextField(
                    shape = EssentialLayout.fieldShape, colors = essentialFieldColors(),
                    enabled = !uiState.isSaving,
                value = java.text.DateFormat.getDateInstance(java.text.DateFormat.SHORT, locale).format(Date(form.fecha)),
                onValueChange = {},
                label = { Text(stringResource(R.string.date)) },
                modifier = Modifier.fillMaxWidth(),
                readOnly = true,
                trailingIcon = {
                    IconButton(onClick = { showDatePicker = true }, enabled = !uiState.isSaving) {
                        Icon(Icons.Default.CalendarToday, contentDescription = stringResource(R.string.select_date))
                    }
                }
            )

            ExposedDropdownMenuBox(
                expanded = showCategoryPicker,
                onExpandedChange = { if (!uiState.isSaving) showCategoryPicker = it }
            ) {
                OutlinedTextField(
                    shape = EssentialLayout.fieldShape, colors = essentialFieldColors(),
                    enabled = !uiState.isSaving,
                    value = when {
                        form.isCustomCategory && form.categoria.isNotBlank() -> form.categoria
                         form.isCustomCategory -> TransactionCategories.currentCustomOptionLabel(locale.language)
                         else -> TransactionCategories.displayCategory(form.categoria, locale.language)
                    },
                    onValueChange = {},
                    label = { Text(stringResource(R.string.category)) },
                    readOnly = true,
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = showCategoryPicker) },
                    modifier = Modifier
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                        .fillMaxWidth()
                )
                ExposedDropdownMenu(
                    expanded = showCategoryPicker,
                    onDismissRequest = { showCategoryPicker = false }
                ) {
                    DropdownMenuItem(
                        enabled = !uiState.isSaving,
                         text = { Text(TransactionCategories.currentUncategorizedLabel(locale.language)) },
                        onClick = {
                            viewModel.selectCategory(value = null, isCustomCategory = false)
                            showCategoryPicker = false
                        }
                    )
                    uiState.availableCategories.forEach { category ->
                        DropdownMenuItem(
                        enabled = !uiState.isSaving,
                             text = { Text(TransactionCategories.displayCategory(category, locale.language)) },
                            onClick = {
                                viewModel.selectCategory(value = category, isCustomCategory = false)
                                showCategoryPicker = false
                            }
                        )
                    }
                    DropdownMenuItem(
                        enabled = !uiState.isSaving,
                         text = { Text(TransactionCategories.currentCustomOptionLabel(locale.language)) },
                        onClick = {
                            viewModel.selectCategory(
                                value = if (form.isCustomCategory) form.categoria else null,
                                isCustomCategory = true
                            )
                            showCategoryPicker = false
                        }
                    )
                }
            }

            if (form.isCustomCategory) {
                OutlinedTextField(
                    shape = EssentialLayout.fieldShape, colors = essentialFieldColors(),
                    enabled = !uiState.isSaving,
                    value = form.categoria,
                    onValueChange = { viewModel.updateCategoria(it) },
                    label = { Text(stringResource(R.string.custom_category)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    supportingText = { Text(stringResource(R.string.leave_empty_no_category)) }
                )
            }

            if (form.categoria.isNotBlank()) {
                ExposedDropdownMenuBox(
                    expanded = showSubcategoryPicker,
                    onExpandedChange = { if (!uiState.isSaving) showSubcategoryPicker = it }
                ) {
                    OutlinedTextField(
                    shape = EssentialLayout.fieldShape, colors = essentialFieldColors(),
                    enabled = !uiState.isSaving,
                        value = when {
                             form.isCustomSubcategory -> form.subcategoria.ifBlank { TransactionCategories.currentCustomOptionLabel(locale.language) }
                             form.subcategoria.isBlank() -> TransactionCategories.currentUncategorizedLabel(locale.language)
                            else -> form.subcategoria
                        },
                        onValueChange = {},
                        label = { Text(stringResource(R.string.subcategory)) },
                        readOnly = true,
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = showSubcategoryPicker) },
                        modifier = Modifier
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                            .fillMaxWidth()
                    )
                    ExposedDropdownMenu(
                        expanded = showSubcategoryPicker,
                        onDismissRequest = { showSubcategoryPicker = false }
                    ) {
                        DropdownMenuItem(
                        enabled = !uiState.isSaving,
                             text = { Text(TransactionCategories.currentUncategorizedLabel(locale.language)) },
                            onClick = {
                                viewModel.selectSubcategory(value = null, isCustom = false)
                                showSubcategoryPicker = false
                            }
                        )
                        uiState.availableSubcategories.forEach { subcategoria ->
                            DropdownMenuItem(
                        enabled = !uiState.isSaving,
                             text = { Text(TransactionCategories.displayCategory(subcategoria, locale.language)) },
                                onClick = {
                                    viewModel.selectSubcategory(value = subcategoria, isCustom = false)
                                    showSubcategoryPicker = false
                                }
                            )
                        }
                        DropdownMenuItem(
                        enabled = !uiState.isSaving,
                             text = { Text(TransactionCategories.currentCustomOptionLabel(locale.language)) },
                            onClick = {
                                viewModel.selectSubcategory(value = form.subcategoria, isCustom = true)
                                showSubcategoryPicker = false
                            }
                        )
                    }
                }

                if (form.isCustomSubcategory) {
                    OutlinedTextField(
                    shape = EssentialLayout.fieldShape, colors = essentialFieldColors(),
                    enabled = !uiState.isSaving,
                        value = form.subcategoria,
                        onValueChange = { viewModel.updateSubcategoria(it) },
                        label = { Text(stringResource(R.string.custom_subcategory)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        supportingText = { Text(stringResource(R.string.leave_empty_no_subcategory)) }
                    )
                }
            }

            ManualFormSection(stringResource(com.gastos.common.R.string.essential_document_data), ManualSection.DOCUMENT, uiState.fieldErrors, uiState.validationAttempt) {
                ManualTextField(form.numeroFactura, viewModel::updateNumeroFactura, stringResource(R.string.invoice_number))
                if (uiState.isAutonomo) {
                    ManualTextField(form.nifEmisor, viewModel::updateNifEmisor, stringResource(R.string.issuer_tax_id))
                    ManualTextField(form.nifReceptor, viewModel::updateNifReceptor, stringResource(R.string.receiver_tax_id))
                    ManualChoice(form.paisCodigo, stringResource(com.gastos.common.R.string.manual_country), com.gastos.domain.model.SUPPORTED_FISCAL_COUNTRIES, viewModel::updatePaisCodigo)
                }
            }
            if (uiState.isAutonomo) {
            ManualFormSection(stringResource(com.gastos.common.R.string.essential_taxes), ManualSection.TAXES, uiState.fieldErrors, uiState.validationAttempt,
                summary = manualTaxSummary(form.taxes, form.ivaPercent, locale)) {
                if (form.taxes.isEmpty()) ManualTextField(form.ivaPercent, { viewModel.updateIvaPercent(it, locale) }, stringResource(R.string.vat_percent),
                    field = ManualField.VAT, errors = uiState.fieldErrors, attempt = uiState.validationAttempt, numeric = true)
                if (form.taxes.none { it.effect == com.gastos.domain.model.TaxEffect.WITHHOLDING }) ManualTextField(form.irpfPercent, { viewModel.updateIrpfPercent(it, locale) }, stringResource(R.string.irpf_percent),
                    field = ManualField.WITHHOLDING, errors = uiState.fieldErrors, attempt = uiState.validationAttempt, numeric = true)
                ManualTextField(form.baseImponible, viewModel::updateBaseImponible, stringResource(R.string.tax_base), field = ManualField.BASE, errors = uiState.fieldErrors, attempt = uiState.validationAttempt, numeric = true)
                ManualTextField(form.cuotaIva, viewModel::updateCuotaIva, stringResource(if (form.taxes.isEmpty()) R.string.vat_amount else com.gastos.common.R.string.taxes_total_label), field = ManualField.TAX_AMOUNT, errors = uiState.fieldErrors, attempt = uiState.validationAttempt, numeric = true)
                ManualErrorTarget(field = ManualField.TAX_BREAKDOWN, errors = uiState.fieldErrors, attempt = uiState.validationAttempt) { target, error ->
                    Column(target) {
                        com.gastos.common.TaxBreakdownEditor(form.taxes, form.moneda, locale, viewModel::updateTaxes, { viewModel.addTax(locale) }, showDisclosure = false)
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                }
                form.recalcFiscal(locale)?.let { fiscal ->
                    fiscal.baseImponible?.let { Text(stringResource(R.string.base_vat_irpf_breakdown, LocalizedNumbers.format(it, locale), form.moneda), style = MaterialTheme.typography.bodySmall) }
                    fiscal.ivaAmount?.let { Text(stringResource(com.gastos.common.R.string.taxes_total, LocalizedNumbers.format(it, locale), form.moneda), style = MaterialTheme.typography.bodySmall) }
                    if (fiscal.irpfAmount > 0) Text(stringResource(R.string.irpf_breakdown, LocalizedNumbers.format(fiscal.irpfAmount, locale), form.moneda), style = MaterialTheme.typography.bodySmall)
                }
            }
            }
            ManualFormSection(stringResource(com.gastos.common.R.string.essential_notes), ManualSection.NOTES, uiState.fieldErrors, uiState.validationAttempt) {
                OutlinedTextField(form.notas, viewModel::updateNotas, shape = EssentialLayout.fieldShape, colors = essentialFieldColors(), enabled = !uiState.isSaving, label = { Text(stringResource(R.string.notes_optional)) }, modifier = Modifier.fillMaxWidth(), minLines = 3)
            }
            if (uiState.products.isNotEmpty()) EssentialSection(stringResource(com.gastos.common.R.string.essential_products)) {
                uiState.products.forEach { product ->
                    var editing by remember(product.id) { mutableStateOf(false) }
                    val es = locale.language == "es"
                    TextButton(onClick = { editing = true }, enabled = !uiState.isSaving) {
                        Text(product.descripcion, Modifier.weight(1f))
                        Text(com.gastos.domain.model.formatMoney(product.totalIncludingTax ?: product.subtotal, form.moneda) +
                            if (product.totalIncludingTax != null) "" else if (es) " (sin impuestos)" else " (before tax)")
                    }
                    if (editing) {
                        var name by remember { mutableStateOf(product.descripcion) }
                        var units by remember { mutableStateOf(product.cantidad.toString()) }
                        val quantity = units.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
                        AlertDialog(onDismissRequest = { editing = false },
                            title = { Text(if (es) "Corregir producto" else "Correct item") },
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(name, { name = it }, label = { Text(if (es) "Producto" else "Item") })
                                    OutlinedTextField(units, { units = it }, label = { Text(if (es) "Cantidad" else "Quantity") })
                                    Text(if (es) "Se conserva el importe pagado y se recalcula el precio por unidad."
                                        else "The amount paid stays the same. The unit price is recalculated.")
                                }
                            }, confirmButton = {
                                Button({ viewModel.correctLine(product, name, requireNotNull(quantity)); editing = false },
                                    enabled = name.isNotBlank() && quantity != null) { Text(if (es) "Aplicar" else "Apply") }
                            }, dismissButton = { TextButton({ editing = false }) { Text(if (es) bilingual("Cancelar", "Cancel") else "Cancel") } })
                    }
                    if (uiState.isAutonomo) com.gastos.common.TaxBreakdownSummary(product.taxes, form.moneda)
                }
            }
            uiState.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            // Aire inferior real: a 200 % la barra fija de guardar no debe tocar el último campo.
            Spacer(Modifier.height(32.dp))
        }
    }

    }

    if (showCurrencySheet) {
        CurrencySheet(
            selectedCurrency = form.moneda,
            onSelectCurrency = viewModel::updateMoneda,
            onDismiss = { showCurrencySheet = false }
        )
    }

    if (showNoProviderConfirm) {
        AlertDialog(
            onDismissRequest = { showNoProviderConfirm = false },
            title = { Text(bilingual("Guardar sin proveedor", "Save without merchant")) },
            text = { Text(bilingual("¿Quieres guardar este gasto como «Sin proveedor»? Se marcará así en la exportación.", "Save as “No merchant”? This label will appear in the export.")) },
            confirmButton = {
                Button(onClick = {
                    showNoProviderConfirm = false
                    viewModel.updateProveedor(bilingual("Sin proveedor", "No merchant"))
                    viewModel.saveInvoice(locale)
                }) { Text(bilingual("Guardar igualmente", "Save anyway")) }
            },
            dismissButton = {
                TextButton(onClick = { showNoProviderConfirm = false }) { Text(bilingual("Añadir proveedor", "Add merchant")) }
            }
        )
    }

    // Date picker dialog
    if (showDatePicker) {
        val calendar = Calendar.getInstance()
        calendar.timeInMillis = form.fecha
        val year = calendar.get(Calendar.YEAR)
        val month = calendar.get(Calendar.MONTH)
        val day = calendar.get(Calendar.DAY_OF_MONTH)

        androidx.compose.material3.DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = { /* handled by state */ }
        ) {
            val datePickerState = rememberDatePickerState(
                initialSelectedDateMillis = form.fecha.toDatePickerUtcMillis()
            )
            androidx.compose.material3.DatePicker(
                state = datePickerState
            )
            Row(modifier = Modifier.padding(16.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { showDatePicker = false }) { Text(stringResource(R.string.cancel)) }
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let {
                            viewModel.updateFecha(it.fromDatePickerUtcMillis())
                        }
                        showDatePicker = false
                    }
                ) { Text(stringResource(R.string.ok)) }
            }
        }
    }
}
