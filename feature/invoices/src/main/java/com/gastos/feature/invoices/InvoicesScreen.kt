package com.gastos.feature.invoices

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gastos.domain.model.*
import com.gastos.common.design.brandFilterChipColors
import com.gastos.common.design.*
import java.text.SimpleDateFormat
import java.util.*

private const val UNCATEGORIZED_FILTER = "__uncategorized__"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun InvoicesScreen(
    onNavigateToEdit: (Long) -> Unit,
    onOpenMovement: ((MovementReference) -> Unit)? = null,
    onExportForAdvisor: (Long?) -> Unit = {},
    isAutonomo: Boolean = true,
    showHeader: Boolean = true,
    viewModel: InvoicesViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val language = LocalLocale.current.platformLocale.language
    val moneyLocale = LocalLocale.current.platformLocale
    val listState = rememberLazyListState()
    var showSearch by rememberSaveable { mutableStateOf(uiState.query.isNotBlank()) }
    var showFiltersSheet by rememberSaveable { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var requestSearchFocus by remember { mutableStateOf(false) }
    LaunchedEffect(requestSearchFocus) {
        if (requestSearchFocus) {
            // El campo vive dentro del LazyColumn: si la lista está desplazada
            // todavía no está compuesto y el foco no abriría el teclado.
            listState.scrollToItem(0)
        }
    }

    val periodTitle = remember(uiState.periodStart, moneyLocale) {
        if (uiState.periodStart == null) {
            "Total de todos los periodos"
        } else {
            val cal = Calendar.getInstance(moneyLocale).apply { timeInMillis = uiState.periodStart!! }
            val month = SimpleDateFormat("MMMM", moneyLocale).format(cal.time).lowercase(moneyLocale)
            "Total de $month"
        }
    }
    val hasActiveFilters = uiState.query.isNotBlank() || uiState.selectedCategoryFilter != null || uiState.selectedSubcategoryFilter != null
    val activeFilterCount = listOfNotNull(
        uiState.selectedCategoryFilter,
        uiState.selectedSubcategoryFilter
    ).size

    Scaffold(
        contentWindowInsets = if (showHeader) ScaffoldDefaults.contentWindowInsets else WindowInsets(0, 0, 0, 0),
        topBar = {
            if (showHeader) EssentialHeader(stringResource(R.string.invoices_title)) {
                IconButton(onClick = {
                    val open = !showSearch
                    showSearch = open
                    requestSearchFocus = open
                }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Search, contentDescription = "Buscar")
                }
                if (isAutonomo && uiState.isAutonomo) {
                    IconButton(onClick = { onExportForAdvisor(uiState.periodStart) }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Download, contentDescription = "Exportar para gestoría")
                    }
                }
                IconButton(onClick = { onNavigateToEdit(0L) }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Add, contentDescription = "Nuevo gasto")
                }
            }
        }
    ) { padding ->
        if (uiState.isLoading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(padding), state = listState, contentPadding = PaddingValues(bottom = 24.dp)) {
                if (!showHeader) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = {
                                    val open = !showSearch
                                    showSearch = open
                                    requestSearchFocus = open
                                },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.Default.Search, contentDescription = "Buscar")
                            }
                            if (isAutonomo && uiState.isAutonomo) {
                                IconButton(
                                    onClick = { onExportForAdvisor(uiState.periodStart) },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = "Exportar para gestoría")
                                }
                            }
                        }
                    }
                }
                item {
                    MoneySummary(periodTitle, uiState.totalGastosConvertido, uiState.defaultCurrency, uiState.conversion, viewModel::refreshRates)
                }
                if (hasActiveFilters) {
                    item {
                        val filteredSum = uiState.invoices.sumOf {
                            convertWithRates(it.amount, it.currency, uiState.defaultCurrency, uiState.rates) ?: it.amount
                        }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${uiState.matchingCount} movimientos · ${formatMoney(filteredSum, uiState.defaultCurrency, moneyLocale)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = {
                                        showSearch = false
                                        viewModel.clearFilters()
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("Quitar filtros")
                                }
                            }
                        }
                    }
                }
                if (showSearch || uiState.query.isNotBlank()) {
                    item {
                        LaunchedEffect(requestSearchFocus) {
                            if (requestSearchFocus) {
                                // Dentro del item el nodo ya está adjunto: el foco
                                // y el teclado se piden cuando el campo existe.
                                searchFocus.requestFocus()
                                keyboard?.show()
                                requestSearchFocus = false
                            }
                        }
                        OutlinedTextField(
                            value = uiState.query,
                            onValueChange = viewModel::search,
                            singleLine = true,
                            label = { Text("Buscar…") },
                            supportingText = { Text("Comercio, concepto, número o notas") },
                            shape = EssentialLayout.fieldShape,
                            colors = essentialFieldColors(),
                            leadingIcon = { Icon(Icons.Default.Search, null) },
                            trailingIcon = {
                                IconButton(onClick = { viewModel.search(""); showSearch = false }) {
                                    Icon(Icons.Default.Close, contentDescription = "Cerrar búsqueda")
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(searchFocus)
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                        )
                    }
                }
                item { PeriodSelector(uiState.periodStart, uiState.periodEnd, viewModel::filterByPeriod) }
                item {
                    val primaryCategory = uiState.availableCategories.firstOrNull()
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = uiState.selectedCategoryFilter == null,
                            onClick = { viewModel.filterByCategory(null) },
                            label = { Text("Todas") },
                            modifier = Modifier.heightIn(min = 48.dp),
                            colors = brandFilterChipColors()
                        )
                        if (primaryCategory != null) {
                            FilterChip(
                                selected = uiState.selectedCategoryFilter == primaryCategory,
                                onClick = { viewModel.filterByCategory(primaryCategory) },
                                label = { Text(TransactionCategories.displayCategory(primaryCategory, language)) },
                                modifier = Modifier.heightIn(min = 48.dp),
                                colors = brandFilterChipColors()
                            )
                        }
                        FilterChip(
                            selected = activeFilterCount > 0 && uiState.selectedCategoryFilter != primaryCategory,
                            onClick = { showFiltersSheet = true },
                            label = { Text(if (activeFilterCount > 0) "Filtros ($activeFilterCount)" else "Filtros") },
                            modifier = Modifier.heightIn(min = 48.dp),
                            colors = brandFilterChipColors()
                        )
                    }
                }
                uiState.error?.let { error ->
                    item {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("No pudimos cargar los movimientos.", color = MaterialTheme.colorScheme.error)
                            Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (uiState.invoices.isEmpty()) item {
                    Column(
                        Modifier.fillMaxWidth().padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = if (uiState.hasAnyInvoices) "No hay resultados." else "Aún no hay gastos.",
                            style = MaterialTheme.typography.titleMedium
                        )
                        if (!uiState.hasAnyInvoices) {
                            Button(
                                onClick = { onNavigateToEdit(0L) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Registrar gasto") }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    showSearch = false
                                    viewModel.clearFilters()
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Quitar filtros") }
                        }
                    }
                }
                items(uiState.invoices, key = { it.documentUuid }) { record ->
                    MovementRow(record.description, formatMovementCategory(record.category, record.subcategory, language),
                        record.date, record.amount, record.currency, false, onEdit = { onNavigateToEdit(record.id) },
                        displayAmount = convertWithRates(record.amount, record.currency, uiState.defaultCurrency, uiState.rates),
                        displayCurrency = uiState.defaultCurrency,
                        onClick = {
                            if (onOpenMovement == null) onNavigateToEdit(record.id) else onOpenMovement(record.movementReference())
                        })
                }
                if (uiState.invoices.isNotEmpty()) item { MovementPageFooter(uiState.invoices.size, uiState.matchingCount, uiState.hasMore, viewModel::loadMore) }
            }
        }
    }

    if (showFiltersSheet) {
        ModalBottomSheet(onDismissRequest = { showFiltersSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Filtros de categoría", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = uiState.selectedCategoryFilter == null,
                        onClick = { viewModel.filterByCategory(null); showFiltersSheet = false },
                        label = { Text("Todas") },
                        modifier = Modifier.heightIn(min = 48.dp),
                        colors = brandFilterChipColors()
                    )
                    FilterChip(
                        selected = uiState.selectedCategoryFilter == UNCATEGORIZED_FILTER,
                        onClick = { viewModel.filterByCategory(UNCATEGORIZED_FILTER); showFiltersSheet = false },
                        label = { Text(TransactionCategories.currentUncategorizedLabel(language)) },
                        modifier = Modifier.heightIn(min = 48.dp),
                        colors = brandFilterChipColors()
                    )
                    uiState.availableCategories.forEach { category ->
                        FilterChip(
                            selected = uiState.selectedCategoryFilter == category,
                            onClick = { viewModel.filterByCategory(category); showFiltersSheet = false },
                            label = { Text(TransactionCategories.displayCategory(category, language)) },
                            modifier = Modifier.heightIn(min = 48.dp),
                            colors = brandFilterChipColors()
                        )
                    }
                }
                if (uiState.availableSubcategories.isNotEmpty()) {
                    Text("Subcategoría", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(
                            selected = uiState.selectedSubcategoryFilter == null,
                            onClick = { viewModel.filterBySubcategory(null); showFiltersSheet = false },
                            label = { Text("Todas") },
                            modifier = Modifier.heightIn(min = 48.dp),
                            colors = brandFilterChipColors()
                        )
                        uiState.availableSubcategories.forEach { sub ->
                            FilterChip(
                                selected = uiState.selectedSubcategoryFilter == sub,
                                onClick = { viewModel.filterBySubcategory(sub); showFiltersSheet = false },
                                label = { Text(TransactionCategories.displayCategory(sub, language)) },
                                modifier = Modifier.heightIn(min = 48.dp),
                                colors = brandFilterChipColors()
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun InvoiceDetailContent(
    invoice: Invoice,
    
    dateFormat: SimpleDateFormat,
    onDelete: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onRetryDrive: () -> Unit,
    isPremium: Boolean,
    isUploadingToDrive: Boolean,
    enabled: Boolean = true,
    isAutonomo: Boolean = true
) {
    var showDeleteDialog by remember { mutableStateOf(false) }
    var deleteRemoteImage by remember { mutableStateOf(false) }
    val language = LocalLocale.current.platformLocale.language
    val moneyLocale = LocalLocale.current.platformLocale
    val fiscalLine = invoiceFiscalLine(invoice)

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            MovementHeading(
                title = invoice.proveedor,
                date = dateFormat.format(Date(invoice.fecha)),
                category = TransactionCategories.displayCategory(invoice.categoria, language) +
                    invoice.subcategoria?.takeIf(String::isNotBlank)?.let { " / ${TransactionCategories.displayCategory(it, language)}" }.orEmpty(),
                amount = invoice.total, currency = invoice.moneda, isIncome = invoice.tipo == InvoiceType.INGRESO
            )

            if (isAutonomo && (invoice.nifEmisor != null || invoice.nifReceptor != null)) {
                Spacer(modifier = Modifier.height(8.dp))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    invoice.nifEmisor?.let {
                        Text(
                            text = stringResource(R.string.invoice_nif_issuer, it),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    invoice.nifReceptor?.let {
                        Text(
                            text = stringResource(R.string.invoice_nif_receiver, it),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            if (invoice.numeroFactura != null || (isAutonomo && fiscalLine != null)) {
                Spacer(modifier = Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    invoice.numeroFactura?.let {
                        Text(stringResource(R.string.invoice_number_label, it), style = MaterialTheme.typography.bodySmall)
                    }
                    if (isAutonomo) {
                    fiscalLine?.let { line ->
                        val parts = buildList {
                            line.base?.let { add(stringResource(R.string.invoice_fiscal_base, com.gastos.domain.model.formatMoney(it, invoice.moneda, moneyLocale))) }
                            line.vat?.let { add(stringResource(R.string.invoice_fiscal_vat, com.gastos.domain.model.formatMoney(it, invoice.moneda, moneyLocale))) }
                            line.withheld?.let { add(stringResource(R.string.invoice_fiscal_withholding, com.gastos.domain.model.formatMoney(it, invoice.moneda, moneyLocale))) }
                            line.nonTaxable?.let {
                                add(stringResource(if (it == TaxTreatment.OUT_OF_SCOPE) R.string.invoice_fiscal_out_of_scope else R.string.invoice_fiscal_exempt))
                            }
                        }
                        if (parts.isNotEmpty()) {
                            // Sin separadores: a 2,0× cada segmento va en su línea y no queda un «·» huérfano.
                            if (LocalDensity.current.fontScale >= 1.3f) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    parts.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                                }
                            } else {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    parts.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                                }
                            }
                        }
                    }
                    }
                }
            }

            if (invoice.manualAmountAdjusted) Text(stringResource(com.gastos.data.R.string.amount_manually_adjusted), style = MaterialTheme.typography.bodySmall)
            if (invoice.origin.startsWith("WALLET")) Text("Google Wallet", style = MaterialTheme.typography.labelSmall)
            if (isAutonomo) com.gastos.common.TaxBreakdownSummary(invoice.taxes, invoice.moneda)

            com.gastos.feature.backup.DocumentImageButton(
                localUri = invoice.imagenUri, fileId = invoice.driveFileId,
                accountId = invoice.driveAccountId, contentHash = invoice.driveContentHash)

            if (invoice.imagenUri != null && invoice.driveFileId == null) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                        onClick = onRetryDrive,
                        enabled = isPremium && !isUploadingToDrive
                    ) {
                        if (isUploadingToDrive) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(Icons.Default.CloudUpload, contentDescription = null)
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            when {
                                 isUploadingToDrive -> stringResource(R.string.drive_uploading)
                                 !isPremium -> stringResource(R.string.drive_requires_premium)
                                 invoice.driveUploadPending -> stringResource(R.string.retry_drive)
                                 else -> stringResource(R.string.upload_to_drive)
                            }
                        )
                    }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                IconButton(onClick = onEdit, enabled = enabled) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = stringResource(R.string.edit),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                IconButton(onClick = { deleteRemoteImage = false; showDeleteDialog = true }, enabled = enabled) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = stringResource(R.string.delete),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text(stringResource(R.string.delete_invoice_title)) },
            text = { Column {
                Text(stringResource(R.string.delete_invoice_message))
                if (invoice.driveFileId != null && invoice.driveAccountId != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = deleteRemoteImage, onCheckedChange = { deleteRemoteImage = it })
                        Text(stringResource(com.gastos.feature.backup.R.string.delete_remote_image_option))
                    }
                }
            } },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(deleteRemoteImage)
                        showDeleteDialog = false
                    }
                ) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}
