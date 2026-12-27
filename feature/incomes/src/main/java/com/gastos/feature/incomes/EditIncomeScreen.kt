package com.gastos.feature.incomes

import com.gastos.common.LocalizedNumbers
import com.gastos.common.SaveState
import com.gastos.common.design.brandFilterChipColors
import com.gastos.domain.model.FiscalActivity
import com.gastos.domain.model.TaxTreatment
import com.gastos.domain.model.WithholdingState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import com.gastos.feature.incomes.R
import com.gastos.extension.fromDatePickerUtcMillis
import com.gastos.extension.toDatePickerUtcMillis
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditIncomeScreen(
    incomeId: Long,
    onNavigateBack: () -> Unit,
    viewModel: EditIncomeViewModel = hiltViewModel(),
    initialDateMillis: Long? = null,
    onSaved: (concept: String, amount: Double, currency: String, irpfPercent: Double) -> Unit = { _, _, _, _ -> }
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

    LaunchedEffect(incomeId, initialDateMillis) {
        if (incomeId != 0L) {
            viewModel.loadIncome(incomeId, locale)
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
            val amt = LocalizedNumbers.parse(form.monto, locale) ?: 0.0
            val irpf = LocalizedNumbers.parse(form.irpfPercent, locale) ?: 0.0
            onSaved(form.concepto, amt, form.moneda, irpf)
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

    val amountVal = LocalizedNumbers.parse(form.monto, locale)
    val canSave = uiState.defaultsReady && !uiState.isLoading && !uiState.isSaving && (amountVal != null && amountVal > 0.0)
    val saveDescription = stringResource(R.string.save)
    CompositionLocalProvider(LocalManualInputEnabled provides !uiState.isSaving) {
    Scaffold(
        topBar = { EssentialHeader(stringResource(if (incomeId != 0L) R.string.edit_income else R.string.new_income), { requestBack() }) },
        bottomBar = {
            Surface(tonalElevation = 2.dp) {
                Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (uiState.fieldErrors.isEmpty()) uiState.saveResult?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(onClick = { viewModel.saveIncome(locale) }, enabled = canSave,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .semantics { contentDescription = saveDescription }) {
                    if (uiState.isSaving) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary); Spacer(Modifier.width(8.dp)) }
                    Text(stringResource(if (uiState.isSaving) com.gastos.common.R.string.manual_saving else com.gastos.common.R.string.manual_save_income))
                }
                }
            }
        }
    ) { padding ->
        if (!uiState.defaultsReady || uiState.isLoading) {
            Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(EssentialLayout.fieldSpacing)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(if (incomeId != 0L) com.gastos.common.R.string.manual_loading_document else com.gastos.common.R.string.manual_loading_preferences))
                uiState.error?.let { Text(it, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { if (incomeId != 0L) viewModel.loadIncome(incomeId, locale) else viewModel.prepareDefaults() }) { Text(stringResource(com.gastos.common.R.string.manual_retry_preferences)) }
                }
            }
        } else Column(Modifier.fillMaxSize().padding(padding).verticalScroll(scrollState).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(EssentialLayout.fieldSpacing)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                ManualTextField(
                    form.monto, viewModel::updateMonto,
                    when {
                        uiState.isAutonomo && (form.amountIsBase || (form.taxes.isNotEmpty() && form.activityScope == FiscalActivity.BUSINESS.name && !uiState.needsBaseReview)) ->
                            stringResource(R.string.tax_base_without_vat)
                        uiState.isAutonomo -> stringResource(R.string.collected_amount_review_base)
                        else -> stringResource(R.string.amount)
                    },
                    field = ManualField.AMOUNT, errors = uiState.fieldErrors, attempt = uiState.validationAttempt, numeric = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = { showCurrencySheet = true },
                    enabled = !uiState.isSaving,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.currency_change_action, form.moneda))
                }
            }
            if (uiState.isAutonomo && uiState.needsBaseReview) {
                Text(
                    stringResource(R.string.needs_base_review_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            val conceptLabel = when (form.documentKind) {
                "factura_emitida" -> stringResource(R.string.income_client_label)
                "nomina" -> stringResource(R.string.income_company_label)
                else -> stringResource(R.string.concept)
            }
            ManualTextField(form.concepto, viewModel::updateConcepto, conceptLabel,
                field = ManualField.CONCEPT, errors = uiState.fieldErrors, attempt = uiState.validationAttempt)

            // IRPF visible en S04b solo en Autónomo
            if (uiState.isAutonomo) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.income_activity_section), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        FiscalActivity.BUSINESS to stringResource(R.string.income_scope_business),
                        FiscalActivity.PERSONAL to stringResource(R.string.income_scope_personal),
                        FiscalActivity.UNKNOWN to stringResource(R.string.income_scope_unknown)
                    ).forEach { (value, label) ->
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
                Text(stringResource(R.string.income_irpf_section), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val selectedIrpf = LocalizedNumbers.parse(form.irpfPercent, locale) ?: 0.0
                    listOf(15.0 to "15 %", 7.0 to "7 %", 0.0 to "0 %").forEach { (rate, label) ->
                        FilterChip(
                            selected = selectedIrpf == rate && form.withholdingState == WithholdingState.KNOWN.name,
                            onClick = { viewModel.selectIrpfPreset(rate) },
                            label = { Text(label) },
                            enabled = !uiState.isSaving,
                            modifier = Modifier.heightIn(min = 48.dp),
                            colors = brandFilterChipColors()
                        )
                    }
                    FilterChip(
                        selected = form.withholdingState == WithholdingState.UNKNOWN.name,
                        onClick = { viewModel.markWithholdingUnknown() },
                        label = { Text(stringResource(R.string.income_unidentified)) },
                        enabled = !uiState.isSaving,
                        modifier = Modifier.heightIn(min = 48.dp),
                        colors = brandFilterChipColors()
                    )
                }
                val irpfVal = LocalizedNumbers.parse(form.irpfPercent, locale) ?: 0.0
                val retention = (amountVal ?: 0.0) * (irpfVal / 100.0)
                Text(
                    text = if (irpfVal <= 0.0) stringResource(R.string.income_no_withholding) else stringResource(R.string.income_withholding_amount, com.gastos.domain.model.formatMoney(retention, form.moneda, locale)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            }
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
                            form.isCustomSubcategory && form.subcategoria.isNotBlank() -> form.subcategoria
                             form.isCustomSubcategory -> TransactionCategories.currentCustomOptionLabel(locale.language)
                             else -> TransactionCategories.displayCategory(form.subcategoria, locale.language)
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
                        uiState.availableSubcategories.forEach { subcategory ->
                            DropdownMenuItem(
                        enabled = !uiState.isSaving,
                                 text = { Text(TransactionCategories.displayCategory(subcategory, locale.language)) },
                                onClick = {
                                    viewModel.selectSubcategory(value = subcategory, isCustom = false)
                                    showSubcategoryPicker = false
                                }
                            )
                        }
                        DropdownMenuItem(
                        enabled = !uiState.isSaving,
                         text = { Text(TransactionCategories.currentCustomOptionLabel(locale.language)) },
                            onClick = {
                                viewModel.selectSubcategory(
                                    value = if (form.isCustomSubcategory) form.subcategoria else null,
                                    isCustom = true
                                )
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

            Text(stringResource(com.gastos.common.R.string.manual_income_kind), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "" to stringResource(R.string.income_kind_general),
                    "factura_emitida" to stringResource(R.string.income_kind_collected_invoice),
                    "nomina" to stringResource(R.string.document_payroll)
                ).forEach { (value, label) ->
                    FilterChip(enabled = !uiState.isSaving, selected = if (value.isEmpty()) form.documentKind !in listOf("factura_emitida", "nomina") else form.documentKind == value, onClick = { viewModel.updateDocumentField("kind", value) }, label = { Text(label) }, modifier = Modifier.heightIn(min = 48.dp), colors = brandFilterChipColors())
                }
            }
            if (form.documentKind == "factura_emitida") {
                Text(
                    text = stringResource(R.string.income_internal_record_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (uiState.isAutonomo) {
                    ManualTextField(form.recipientTaxId, viewModel::updateRecipientTaxId, stringResource(R.string.income_client_tax_id))
                }
            }
            ManualFormSection(stringResource(com.gastos.common.R.string.essential_document_data), ManualSection.DOCUMENT, uiState.fieldErrors, uiState.validationAttempt) {
                ManualTextField(form.fuente, viewModel::updateFuente, stringResource(R.string.source_optional))
                listOfNotNull(
                    Triple("number", form.documentNumber, R.string.document_number),
                    if (uiState.isAutonomo) Triple("issuerTaxId", form.issuerTaxId, R.string.document_issuer_tax) else null,
                    Triple("paymentKind", form.paymentKind, R.string.document_payment_kind)
                ).forEach { (field, value, label) ->
                    ManualTextField(value, { viewModel.updateDocumentField(field, it) }, stringResource(label))
                }
                if (uiState.isAutonomo) {
                    ManualChoice(form.paisCodigo, stringResource(com.gastos.common.R.string.manual_country), com.gastos.domain.model.SUPPORTED_FISCAL_COUNTRIES, viewModel::updatePaisCodigo)
                }
            }
            key(form.documentKind) {
                ManualFormSection(stringResource(com.gastos.common.R.string.essential_payroll), ManualSection.PAYROLL, uiState.fieldErrors, uiState.validationAttempt,
                    initiallyExpanded = form.documentKind == "nomina") {
                    ManualTextField(form.totalDevengado, viewModel::updateTotalDevengado, stringResource(R.string.gross_amount), field = ManualField.GROSS, errors = uiState.fieldErrors, attempt = uiState.validationAttempt, numeric = true)
                    ManualTextField(form.totalNeto, viewModel::updateTotalNeto, stringResource(R.string.net_amount), field = ManualField.NET, errors = uiState.fieldErrors, attempt = uiState.validationAttempt, numeric = true)
                    listOf(Triple("workerId", form.workerId, R.string.document_worker), Triple("payPeriod", form.payPeriod, R.string.document_period),
                        Triple("payrollReference", form.payrollReference, R.string.document_payroll_reference)).forEach { (field, value, label) ->
                        ManualTextField(value, { viewModel.updateDocumentField(field, it) }, stringResource(label))
                    }
                }
            }
            if (uiState.isAutonomo) {
            ManualFormSection(stringResource(com.gastos.common.R.string.essential_taxes), ManualSection.TAXES, uiState.fieldErrors, uiState.validationAttempt,
                summary = manualTaxSummary(form.taxes, form.ivaPercent, locale)) {
                Text(stringResource(R.string.income_vat_treatment_section), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val selectedVat = LocalizedNumbers.parse(form.ivaPercent, locale)
                    listOf(21.0 to "21 %", 10.0 to "10 %", 4.0 to "4 %", 0.0 to stringResource(R.string.income_vat_zero_donation)).forEach { (rate, label) ->
                        FilterChip(
                            selected = form.taxes.isEmpty() && form.vatTreatment != TaxTreatment.UNKNOWN.name && selectedVat == rate,
                            onClick = { viewModel.selectVatPreset(rate, locale) },
                            label = { Text(label) },
                            enabled = !uiState.isSaving,
                            modifier = Modifier.heightIn(min = 48.dp),
                            colors = brandFilterChipColors()
                        )
                    }
                    listOf(
                        TaxTreatment.EXEMPT to stringResource(R.string.income_vat_exempt_art20),
                        TaxTreatment.OUT_OF_SCOPE to stringResource(R.string.income_vat_outside_spain),
                        TaxTreatment.UNKNOWN to stringResource(R.string.income_unidentified)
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
                if (form.taxes.isEmpty()) ManualTextField(form.ivaPercent, viewModel::updateIvaPercent, stringResource(R.string.vat_percent),
                    field = ManualField.VAT, errors = uiState.fieldErrors, attempt = uiState.validationAttempt, numeric = true)
                if (form.taxes.none { it.effect == com.gastos.domain.model.TaxEffect.WITHHOLDING }) ManualTextField(form.irpfPercent, viewModel::updateIrpfPercent, stringResource(R.string.irpf_percent),
                    field = ManualField.WITHHOLDING, errors = uiState.fieldErrors, attempt = uiState.validationAttempt, numeric = true)
                if (form.taxes.isNotEmpty() || uiState.needsBaseReview) ManualTextField(form.taxBase, viewModel::updateTaxBase, stringResource(com.gastos.common.R.string.taxes_base), field = ManualField.BASE, errors = uiState.fieldErrors, attempt = uiState.validationAttempt, numeric = true)
                ManualErrorTarget(field = ManualField.TAX_BREAKDOWN, errors = uiState.fieldErrors, attempt = uiState.validationAttempt) { target, error ->
                    Column(target) {
                        com.gastos.common.TaxBreakdownEditor(form.taxes, form.moneda, locale, viewModel::updateTaxes, { viewModel.addTax(locale) }, showDisclosure = false)
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            }
            ManualFormSection(stringResource(com.gastos.common.R.string.essential_notes), ManualSection.NOTES, uiState.fieldErrors, uiState.validationAttempt) {
                OutlinedTextField(form.notas, viewModel::updateNotas, shape = EssentialLayout.fieldShape, colors = essentialFieldColors(), enabled = !uiState.isSaving, label = { Text(stringResource(R.string.notes_optional)) }, modifier = Modifier.fillMaxWidth(), minLines = 3)
            }
            uiState.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Spacer(Modifier.height(16.dp))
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

    if (showDatePicker) {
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
