package com.gastos.feature.dashboard

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.gastos.common.design.EssentialHeader
import com.gastos.common.design.LocalReformEnabled
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gastos.domain.model.formatMoney
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.abs
import kotlin.math.max
import androidx.compose.ui.unit.Dp
import com.gastos.feature.dashboard.R

@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel = hiltViewModel(),
    limitsModel: MonthlyLimitsViewModel = hiltViewModel(),
    defaultCurrency: String = "EUR",
    isAutonomo: Boolean = false,
    quarterVatState: QuarterVatUiState? = null,
    onSelectQuarter: (Int, Int) -> Unit = { _, _ -> },
    onOpenVatDetail: () -> Unit = {},
    onExportForAdvisor: () -> Unit = {},
    onRetryVat: () -> Unit = {},
    onRegisterExpense: () -> Unit = {},
    onReviewExpenses: () -> Unit = {},
    onNavigateToChat: () -> Unit = {},
    onScanTicket: () -> Unit = onNavigateToChat,
    onNavigateToSettings: () -> Unit = {},
    onNavigateToAccount: () -> Unit = {},
    onNavigateToBackup: () -> Unit = {},
    onOpenMovement: (isExpense: Boolean, id: Long) -> Unit = { _, _ -> },
    onOpenReference: ((com.gastos.domain.model.MovementReference) -> Unit)? = null,
    customizationOnly: Boolean = false,
    onNavigateBack: () -> Unit = {},
    isPro: Boolean = false,
    onOpenPro: () -> Unit = {},
    widgetPromo: WidgetPromoUiState = WidgetPromoUiState.HIDDEN,
    onWidgetPromoDisplayed: () -> Unit = {},
    onWidgetPromoAdd: () -> Unit = {},
    onWidgetPromoDismiss: () -> Unit = {},
    onWidgetPinFallbackDismiss: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(customizationOnly) { if (customizationOnly) viewModel.setEditMode(true) }
    val hasLimits by limitsModel.hasLimits.collectAsStateWithLifecycle(false)
    val appLocale = LocalLocale.current.platformLocale
    val fmt = { amt: Double -> com.gastos.domain.model.formatMoney(amt, defaultCurrency, appLocale) }
    val selectedMonthLabel = remember(uiState.selectedMonth, appLocale) {
        Calendar.getInstance(appLocale).apply {
            clear()
            set(Calendar.YEAR, uiState.selectedMonth.year)
            set(Calendar.MONTH, uiState.selectedMonth.month - 1)
            set(Calendar.DAY_OF_MONTH, 1)
        }.let { calendar ->
            SimpleDateFormat("MMMM yyyy", appLocale)
                .format(calendar.time)
                .replaceFirstChar { it.uppercase(appLocale) }
        }
    }
    var showMonthPicker by rememberSaveable { mutableStateOf(false) }
    var showQuarterPicker by rememberSaveable { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val reformEnabled = LocalReformEnabled.current
    val fontScale = LocalDensity.current.fontScale
    val showAssistantRow = !customizationOnly && !uiState.isEditMode &&
        shouldShowAssistantRow(reformEnabled, fontScale)
    val snackbarHostState = remember { SnackbarHostState() }

    val visibleWidgets = remember(uiState.widgetOrder, uiState.hiddenWidgets, hasLimits, uiState.isEditMode) {
        uiState.widgetOrder.filter { DashboardWidget.fromId(it) != null && it !in uiState.hiddenWidgets && (it != DashboardWidget.MONTHLY_LIMITS.id || hasLimits || uiState.isEditMode) }
    }

    val hiddenWidgetsList = remember(uiState.hiddenWidgets) {
        DashboardWidget.entries
            .filter { it.id in uiState.hiddenWidgets }
            .sortedBy { it.defaultOrder }
    }

    // Acumulador de arrastre; el cruce de posición se decide con la altura
    // real del widget que se está arrastrando (listState).
    var dragAccumulated by remember { mutableFloatStateOf(0f) }
    val handleDrag by rememberUpdatedState<(String, Float) -> Unit> { widgetId, deltaY ->
        dragAccumulated += deltaY
        val current = visibleWidgets.indexOf(widgetId)
        val draggedHeight = listState.layoutInfo.visibleItemsInfo
            .firstOrNull { it.key == widgetId }?.size?.toFloat() ?: 0f
        if (current >= 0 && draggedHeight > 0f && visibleWidgets.size > 1) {
            val direction = if (dragAccumulated > 0f) 1 else -1
            val target = (current + direction).coerceIn(0, visibleWidgets.lastIndex)
            if (target == current) {
                dragAccumulated = 0f
            } else {
                val neighborHeight = listState.layoutInfo.visibleItemsInfo
                    .firstOrNull { it.key == visibleWidgets[target] }
                    ?.size
                    ?.toFloat()
                    ?: draggedHeight
                // Cruzar la mitad de la distancia entre ambos widgets basta;
                // no obligamos a arrastrar todo el calendario, que es alto.
                val threshold = ((draggedHeight + neighborHeight) / 2f).coerceAtLeast(1f)
                if (abs(dragAccumulated) >= threshold) {
                    viewModel.moveWidget(current, target)
                    dragAccumulated -= direction * threshold
                }
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState, modifier = Modifier.navigationBarsPadding()) },
        topBar = { EssentialHeader(stringResource(if (customizationOnly) com.gastos.common.R.string.essential_personalize else R.string.dashboard_header),
            if (customizationOnly) onNavigateBack else null) {
                if (!customizationOnly) {
                    IconButton(onClick = onNavigateToAccount) {
                        Icon(Icons.Default.AccountCircle, stringResource(R.string.account_entry))
                    }
                    if (!reformEnabled) {
                        IconButton(onClick = onNavigateToSettings) { Icon(Icons.Default.Settings, stringResource(R.string.settings)) }
                    }
                }
            } }
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .testTag("dashboard_list"),
            contentPadding = PaddingValues(bottom = if (reformEnabled) 88.dp else 0.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(top = 8.dp)
                ) {
                    MonthSelectorRow(
                        label = selectedMonthLabel,
                        isCurrentMonth = uiState.isCurrentMonth,
                        onPrevious = viewModel::previousMonth,
                        onNext = viewModel::nextMonth,
                        onPick = { showMonthPicker = true }
                    )
                }
            }

            if (!customizationOnly && widgetPromo != WidgetPromoUiState.HIDDEN) {
                item(key = "widget_promo") {
                    WidgetPromoCard(
                        state = widgetPromo,
                        onDisplayed = onWidgetPromoDisplayed,
                        onAddToHome = onWidgetPromoAdd,
                        onDismissOffer = onWidgetPromoDismiss,
                        onDismissFallback = onWidgetPinFallbackDismiss
                    )
                }
            }

            val excluded = uiState.conversions.values.flatMap { it.excluded }.distinctBy { it.id }
            if (excluded.isNotEmpty()) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text(stringResource(R.string.total_partial), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.partial_charts_notice))
                            excluded.groupBy { it.currency }.forEach { (currency, rows) ->
                                Text("${rows.size} · ${com.gastos.domain.model.formatMoney(rows.sumOf { kotlin.math.abs(it.amount) }, currency)}")
                            }
                            excluded.forEach { Text("${it.description}: ${com.gastos.domain.model.formatMoney(kotlin.math.abs(it.amount), it.currency)}") }
                            TextButton(onClick = viewModel::refreshRates) { Text(stringResource(R.string.refresh_exchange_rates)) }
                        }
                    }
                }
            }

            if (uiState.isEditMode) {
                item {
                    EditModeToolbar(
                        onDone = { viewModel.setEditMode(false); if (customizationOnly) onNavigateBack() },
                        onReset = viewModel::resetLayout
                    )
                }
            }

            if (!customizationOnly && isAutonomo && quarterVatState != null) {
                item(key = "quarter_vat_card") {
                    QuarterVatCard(
                        state = quarterVatState,
                        expensesWithoutVatCount = uiState.expensesWithoutVatCount,
                        onPickQuarter = { showQuarterPicker = true },
                        onOpenDetail = onOpenVatDetail,
                        onExport = onExportForAdvisor,
                        onReviewExpenses = onReviewExpenses,
                        onRegisterExpense = onRegisterExpense,
                        onRetry = onRetryVat
                    )
                }
            }

            // El IVA/trimestre va primero en Autónomo; la ayuda de primeros pasos queda debajo
            // para que el bloque fiscal se vea sin scroll en 360x804 y 390x844.
            if (!customizationOnly && !uiState.isLoading && uiState.totalFacturas == 0 && uiState.totalIngresosCount == 0) item {
                EmptyHomeActions(
                    onScanTicket = onScanTicket,
                    onAddExpense = onRegisterExpense
                )
            }

            items(
                count = visibleWidgets.size,
                key = { visibleWidgets[it] }
            ) { index ->
                val widgetId = visibleWidgets[index]
                val widget = DashboardWidget.fromId(widgetId) ?: return@items
                DashboardWidgetContainer(
                    widget = widget,
                    isEditMode = uiState.isEditMode,
                    isDragging = uiState.draggingWidgetId == widgetId,
                    canMoveUp = index > 0,
                    canMoveDown = index < visibleWidgets.lastIndex,
                    onMoveUp = { viewModel.moveWidget(index, index - 1) },
                    onMoveDown = { viewModel.moveWidget(index, index + 1) },
                    onHide = { viewModel.hideWidget(widgetId) },
                    onDragStart = {
                        dragAccumulated = 0f
                        viewModel.onDragStart(widgetId)
                    },
                    onDragBy = { deltaY -> handleDrag(widgetId, deltaY) },
                    onDragEnd = {
                        dragAccumulated = 0f
                        viewModel.onDragEnd()
                    },
                    onLongPressEdit = { viewModel.setEditMode(true) },
                    modifier = Modifier
                        .animateItem()
                        .then(
                            if (reformEnabled && index == visibleWidgets.lastIndex) {
                                Modifier.padding(end = 64.dp)
                            } else {
                                Modifier
                            }
                        )
                ) {
                    DashboardWidgetContent(
                        widgetId = widgetId,
                        uiState = uiState,
                        fmt = fmt,
                        monthLabel = selectedMonthLabel,
                        appLocale = appLocale,
                        isEditMode = uiState.isEditMode,
                        onNavigateToChat = onNavigateToChat,
                        onTypeChange = viewModel::setAnalyticsType,
                        onSliceClick = viewModel::selectCategory,
                        onDayClick = viewModel::selectDay,
                        onPreviousMonth = viewModel::previousMonth,
                        onNextMonth = viewModel::nextMonth
                    )
                }
            }

            if (uiState.isEditMode && hiddenWidgetsList.isNotEmpty()) {
                item {
                    HiddenWidgetsTray(
                        hidden = hiddenWidgetsList,
                        onRestore = { viewModel.restoreWidget(it.id) }
                    )
                }
            }

            if (uiState.isLoading) {
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            if (showAssistantRow) {
                item(key = "assistant_row") {
                    AssistantRow(
                        onClick = onNavigateToChat,
                        largeFont = fontScale >= ASSISTANT_ROW_LARGE_FONT_SCALE,
                        legacyEndInset = !reformEnabled
                    )
                }
            }

            if (!customizationOnly && !isPro && !uiState.isEditMode) {
                item(key = "pro_card") {
                    HomeProCard(
                        onOpenPro = onOpenPro,
                        modifier = Modifier.padding(end = if (reformEnabled) 64.dp else 0.dp)
                    )
                }
            }

            if (!reformEnabled) {
                item {
                    Spacer(modifier = Modifier.height(88.dp))
                }
            }
        }
    }

    // Snackbar de "Distribución restablecida" con Deshacer.
    val distributionRestoredMessage = stringResource(R.string.distribution_restored)
    val undoLabel = stringResource(R.string.undo)
    LaunchedEffect(uiState.showResetUndo, distributionRestoredMessage, undoLabel) {
        if (uiState.showResetUndo) {
            val result = snackbarHostState.showSnackbar(
                message = distributionRestoredMessage,
                actionLabel = undoLabel,
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                viewModel.undoResetLayout()
            } else {
                viewModel.dismissResetUndo()
            }
        }
    }

    // Hoja de selección de mes.
    if (showMonthPicker) {
        MonthPickerSheet(
            selectedYear = uiState.selectedMonth.year,
            selectedMonth = uiState.selectedMonth.month,
            onSelect = viewModel::selectMonth,
            onDismiss = { showMonthPicker = false }
        )
    }

    // Drill-down de estadísticas (categoría → subcategoría → movimientos).
    val detail = uiState.categoryDetail
    val noSubcategoryLabel = stringResource(R.string.no_subcategory_label)
    if (uiState.selectedCategory != null && detail != null) {
        AnalyticsDrillDownSheet(
            type = uiState.analyticsType,
            monthLabel = selectedMonthLabel,
            detail = detail,
            selectedSubcategory = uiState.selectedSubcategory,
            subcategoryValueToLabel = { value ->
                value ?: noSubcategoryLabel
            },
            movements = uiState.movements,
            fmt = fmt,
            onBack = {
                if (uiState.selectedSubcategory != null) {
                    viewModel.selectSubcategory(null)
                } else {
                    viewModel.resetDrillDown()
                }
            },
            onSelectSubcategory = viewModel::selectSubcategory,
            onOpenMovement = { movement ->
                val reference = movement.reference
                if (reference != null && onOpenReference != null) onOpenReference(reference)
                else onOpenMovement(movement.isExpense, movement.id)
            },
            onDismiss = viewModel::resetDrillDown
        )
    }

    if (showQuarterPicker && quarterVatState != null) {
        val currentCal = Calendar.getInstance()
        val currentYear = currentCal.get(Calendar.YEAR)
        val currentQuarter = (currentCal.get(Calendar.MONTH) / 3) + 1
        QuarterPickerSheet(
            selectedYear = quarterVatState.year,
            selectedQuarter = quarterVatState.quarter,
            availableYears = quarterVatState.availableYears,
            currentYear = currentYear,
            currentQuarter = currentQuarter,
            onSelectQuarter = { yr, q ->
                onSelectQuarter(yr, q)
                showQuarterPicker = false
            },
            onDismiss = { showQuarterPicker = false }
        )
    }

    // Detalle de movimientos del día seleccionado en el calendario.
    uiState.selectedDay?.let { day ->
        CalendarDayDetailSheet(
            monthLabel = selectedMonthLabel,
            day = day,
            dayData = uiState.calendarDays.firstOrNull { it.day == day },
            movements = uiState.dayMovements,
            balance = uiState.selectedDayBalance,
            fmt = fmt,
            onOpenMovement = { movement ->
                val reference = movement.reference
                if (reference != null && onOpenReference != null) onOpenReference(reference)
                else onOpenMovement(movement.isExpense, movement.id)
            },
            onDismiss = viewModel::clearSelectedDay
        )
    }
}

/** Acciones reales del Inicio vacío, sin párrafos que mencionen botones inexistentes. */
@Composable
private fun EmptyHomeActions(onScanTicket: () -> Unit, onAddExpense: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                "Empieza en dos toques",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
            )
            Text(
                "Escanea un ticket con el asistente o apunta el gasto a mano. Tus movimientos se quedan en el móvil; la IA solo envía lo que elijas.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val stacked = emptyHomeActionsStacked(LocalDensity.current.fontScale)
            if (stacked) {
                // A 200 % dos botones a mitad de ancho rompen «Escanear ticket» y dejan alturas
                // distintas. A ancho completo se leen bien y conservan el mismo tamaño.
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onScanTicket,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Escanear ticket") }
                    OutlinedButton(
                        onClick = onAddExpense,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Añadir gasto") }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onScanTicket,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) { Text("Escanear ticket") }
                    OutlinedButton(
                        onClick = onAddExpense,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) { Text("Añadir gasto") }
                }
            }
        }
    }
}

/** La fila se conserva en Legacy y, en 2.0, solo desde 1,3× para baja visión. */
internal const val ASSISTANT_ROW_LARGE_FONT_SCALE = 1.3f

/** A partir de 1,5× las dos acciones vacías de Inicio van apiladas a ancho completo. */
internal fun emptyHomeActionsStacked(fontScale: Float): Boolean = fontScale > 1.5f

internal fun shouldShowAssistantRow(reformEnabled: Boolean, fontScale: Float): Boolean =
    !reformEnabled || fontScale >= ASSISTANT_ROW_LARGE_FONT_SCALE

/** Fila secundaria del asistente IA, con etiqueta persistente desde 1,3×. */
@Composable
private fun AssistantRow(
    onClick: () -> Unit,
    largeFont: Boolean,
    legacyEndInset: Boolean
) {
    val iconSize = if (largeFont) 48.dp else 24.dp
    val horizontalPadding = if (largeFont) 12.dp else 16.dp
    val gap = if (largeFont) 8.dp else 12.dp
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = if (legacyEndInset) 80.dp else 64.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (largeFont) 80.dp else 56.dp)
                .padding(horizontal = horizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(gap)
        ) {
            Icon(
                Icons.Rounded.AutoAwesome,
                contentDescription = stringResource(R.string.assistant_row_description),
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(iconSize)
            )
            Text(
                stringResource(R.string.assistant_row_label),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f)
            )
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}

/** Tarjeta de entrada a FinAI Pro en el Inicio (v4.4): no promete IA ni bloquea nada. */
@Composable
private fun HomeProCard(onOpenPro: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
        )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "FINAI PRO · PAGO ÚNICO O CON IA INCLUIDA",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                "Lo que incluye Pro",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                "CSV, libro con NIF en Sheets y copias en Drive. El registro manual y el PDF siguen gratis.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            TextButton(
                onClick = onOpenPro,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .minimumInteractiveComponentSize()
            ) { Text("Ver detalles") }
        }
    }
}

/** Contenido de cada widget según su ID estable. */
@Composable
private fun DashboardWidgetContent(
    widgetId: String,
    uiState: DashboardUiState,
    fmt: (Double) -> String,
    monthLabel: String,
    appLocale: Locale,
    isEditMode: Boolean,
    onNavigateToChat: () -> Unit,
    onTypeChange: (AnalyticsType) -> Unit,
    onSliceClick: (String) -> Unit,
    onDayClick: (Int) -> Unit,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit
) {
    when (widgetId) {
        DashboardWidget.MONTHLY_LIMITS.id -> MonthlyLimitsWidget(uiState.selectedMonth.toString())
        DashboardWidget.BALANCE.id -> BalanceWidget(uiState = uiState, fmt = fmt)
        DashboardWidget.CASHFLOW.id -> CashflowCard(
            totalGastos = conversionText(uiState.conversions["totalGastosMes"], uiState.totalGastosMes, fmt),
            totalIngresos = conversionText(uiState.conversions["totalIngresosMes"], uiState.totalIngresosMes, fmt)
        )
        DashboardWidget.ANALYTICS.id -> InteractiveAnalyticsCard(
            type = uiState.analyticsType,
            total = conversionText(uiState.conversions["analyticsTotal"], uiState.analyticsTotal, fmt),
            slices = uiState.analyticsSlices,
                emptyMessage = if (uiState.conversions["analyticsTotal"]?.isUnavailable == true) stringResource(R.string.total_unavailable) else if (uiState.analyticsType == AnalyticsType.GASTOS) {
                 stringResource(R.string.no_expense_in_month, monthLabel.lowercase(appLocale))
            } else {
                 stringResource(R.string.no_income_in_month, monthLabel.lowercase(appLocale))
            },
            fmt = fmt,
            onTypeChange = onTypeChange,
            onSliceClick = onSliceClick
        )
        DashboardWidget.CALENDAR.id -> FinancialCalendarCard(
            month = uiState.selectedMonth,
             monthLabel = monthLabel,
            isCurrentMonth = uiState.isCurrentMonth,
            days = uiState.calendarDays,
            selectedDay = uiState.selectedDay,
            todayDay = if (uiState.isCurrentMonth) {
                Calendar.getInstance().get(Calendar.DAY_OF_MONTH)
            } else {
                null
            },
            onDayClick = onDayClick,
            onPreviousMonth = onPreviousMonth,
            onNextMonth = onNextMonth,
            formatAmount = fmt
        )
        DashboardWidget.WEEKLY_CHART.id -> WeeklyChartWidget(uiState = uiState, fmt = fmt)
        DashboardWidget.WEEKLY_TOTALS.id -> WeeklyTotalsWidget(uiState = uiState, fmt = fmt)
        DashboardWidget.TODAY.id -> TodayWidget(uiState = uiState, fmt = fmt)
        DashboardWidget.CONVERSION.id -> {
            if (isEditMode || uiState.convertedRecords.isNotEmpty()) {
                ConversionWidget(uiState = uiState, fmt = fmt, monthLabel = monthLabel, appLocale = appLocale)
            }
        }
    }
}

@Composable
private fun BalanceWidget(
    uiState: DashboardUiState,
    fmt: (Double) -> String
) {
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Text(
            text = stringResource(R.string.month_balance),
            style = MaterialTheme.typography.labelMedium.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        )
        Text(
            text = conversionText(uiState.conversions["balanceMes"], uiState.balanceMes, fmt),
            style = MaterialTheme.typography.headlineLarge.copy(
                fontWeight = FontWeight.SemiBold,
                color = if (uiState.balanceMes >= 0)
                    MaterialTheme.colorScheme.secondary
                else
                    MaterialTheme.colorScheme.error
            ),
            modifier = Modifier
                .padding(top = 8.dp)
                .fillMaxWidth(),
            textAlign = TextAlign.Start
        )
    }
}

@Composable
private fun WeeklyChartWidget(uiState: DashboardUiState, fmt: (Double) -> String) {
    GlassCard {
        Text(
            text = stringResource(R.string.last_7_days),
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            ),
            modifier = Modifier.padding(bottom = 12.dp)
        )
        if (uiState.dailyData.isNotEmpty()) {
            WeeklyBarChart(dailyData = uiState.dailyData)
            Spacer(modifier = Modifier.height(10.dp))
            val largeFont = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.5f
            uiState.dailyData.forEach { day ->
                if (largeFont) {
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(day.dayLabel, style = MaterialTheme.typography.labelMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(fmt(day.gastos), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                            Text(fmt(day.ingresos), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                        }
                    }
                } else {
                    Row(modifier = Modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(day.dayLabel, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                        Text(fmt(day.gastos), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(fmt(day.ingresos), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                    }
                }
            }
        } else {
            Text(
            text = stringResource(R.string.no_data_this_week),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun WeeklyTotalsWidget(
    uiState: DashboardUiState,
    fmt: (Double) -> String
) {
    GlassCard {
        Text(
            text = stringResource(R.string.this_week),
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            ),
            modifier = Modifier.padding(bottom = 12.dp)
        )
        TotalsRow(
            label = stringResource(R.string.expenses),
            amount = conversionText(uiState.conversions["totalGastosSemana"], uiState.totalGastosSemana, fmt),
            color = MaterialTheme.colorScheme.error
        )
        Spacer(modifier = Modifier.height(8.dp))
        TotalsRow(
            label = stringResource(R.string.income),
            amount = conversionText(uiState.conversions["totalIngresosSemana"], uiState.totalIngresosSemana, fmt),
            color = MaterialTheme.colorScheme.secondary
        )
    }
}

@Composable
private fun TodayWidget(
    uiState: DashboardUiState,
    fmt: (Double) -> String
) {
    GlassCard {
        Text(
            text = stringResource(R.string.today),
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            ),
            modifier = Modifier.padding(bottom = 12.dp)
        )
        TotalsRow(
            label = stringResource(R.string.expenses),
            amount = conversionText(uiState.conversions["totalGastosHoy"], uiState.totalGastosHoy, fmt),
            color = MaterialTheme.colorScheme.error
        )
        Spacer(modifier = Modifier.height(8.dp))
        TotalsRow(
            label = stringResource(R.string.income),
            amount = conversionText(uiState.conversions["totalIngresosHoy"], uiState.totalIngresosHoy, fmt),
            color = MaterialTheme.colorScheme.secondary
        )
    }
}

@Composable
private fun TotalsRow(
    label: String,
    amount: String,
    color: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        AutoSizeMonetaryText(
            text = amount,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
            color = color,
            modifier = Modifier.weight(1f),
            minFontSize = 12.sp,
            textAlign = TextAlign.End
        )
    }
}

@Composable
private fun ConversionWidget(
    uiState: DashboardUiState,
    fmt: (Double) -> String,
    monthLabel: String,
    appLocale: Locale
) {
    if (uiState.convertedRecords.isEmpty()) {
        GlassCard {
            Text(
                text = stringResource(R.string.conversion_currency),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                ),
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Text(
                text = stringResource(R.string.conversion_no_records, monthLabel.lowercase(appLocale)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }
    GlassCard {
        val defaultToUsdRate = uiState.defaultToUsdRate
        Text(
            text = stringResource(R.string.conversion_currency),
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            ),
            modifier = Modifier.padding(bottom = 12.dp)
        )
        Text(
            text = when {
                uiState.defaultCurrency.equals("USD", ignoreCase = true) ->
                    stringResource(R.string.conversion_rate_usd)
                defaultToUsdRate != null ->
                    stringResource(R.string.conversion_rate, uiState.defaultCurrency, defaultToUsdRate)
                else -> stringResource(R.string.conversion_rate_unavailable, uiState.defaultCurrency)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        uiState.convertedRecords.forEach { rec ->
            ConversionRow(rec = rec, defaultCurrency = uiState.defaultCurrency, fmt = fmt)
        }
    }
}

@Composable
fun CashflowCard(totalGastos: String, totalIngresos: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            val largeFont = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.5f
            if (largeFont) {
                // A 200 % se apilan etiqueta + importe para no perder el significado
                // que antes solo daba el color (regresión de la ronda anterior).
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.expenses),
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        )
                        AutoSizeMonetaryText(text = totalGastos, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error), modifier = Modifier.fillMaxWidth(), minFontSize = 12.sp, textAlign = TextAlign.Start)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.income),
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        )
                        AutoSizeMonetaryText(text = totalIngresos, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary), modifier = Modifier.fillMaxWidth(), minFontSize = 12.sp, textAlign = TextAlign.Start)
                    }
                }
            } else Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Gastos column
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.expenses),
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                    AutoSizeMonetaryText(
                        text = totalGastos,
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error
                        ),
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .fillMaxWidth(),
                        minFontSize = 12.sp,
                        textAlign = TextAlign.Start
                    )
                }
                // Ingresos column
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    Text(
                        text = stringResource(R.string.income),
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                    AutoSizeMonetaryText(
                        text = totalIngresos,
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.secondary
                        ),
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .fillMaxWidth(),
                        minFontSize = 12.sp,
                        textAlign = TextAlign.End
                    )
                }
            }
        }
    }
}

@Composable
private fun ConversionRow(
    rec: ConvertedRecord,
    defaultCurrency: String,
    fmt: (Double) -> String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = rec.descripcion,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            AutoSizeMonetaryText(
                text = "${formatMoney(rec.montoOriginal, rec.monedaOriginal)} · 1 ${rec.monedaOriginal} = ${"%.6f".format(rec.rateApplied)} $defaultCurrency",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
                minFontSize = 9.sp,
                textAlign = TextAlign.Start
            )
        }
        AutoSizeMonetaryText(
            text = fmt(rec.montoConvertido),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            modifier = Modifier.weight(0.38f),
            minFontSize = 12.sp,
            textAlign = TextAlign.End
        )
    }
}

@Composable
internal fun AutoSizeMonetaryText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color? = null,
    minFontSize: TextUnit,
    textAlign: TextAlign? = null
) {
    val resolvedColor: Color = color
        ?: style.color.takeUnless { it == Color.Unspecified }
        ?: LocalContentColor.current
    BasicText(
        text = text,
        style = style.copy(
            color = resolvedColor,
            textAlign = textAlign ?: style.textAlign
        ),
        modifier = modifier,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Clip,
        autoSize = TextAutoSize.StepBased(
            maxFontSize = style.fontSize,
            minFontSize = minFontSize,
            stepSize = 1.sp
        )
    )
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            content = content
        )
    }
}

@Composable
fun QuickActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
    ) {
        OutlinedButton(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = MaterialTheme.colorScheme.onSurface
            )
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(label)
        }
    }
}

@Composable
fun NeonFab(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .padding(16.dp)
            .size(64.dp)
            .background(
                brush = Brush.linearGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primary,
                        MaterialTheme.colorScheme.secondary
                    )
                ),
                shape = RoundedCornerShape(20.dp)
            ),
        contentAlignment = Alignment.Center
    ) {
        IconButton(onClick = onClick, modifier = Modifier.fillMaxSize()) {
            Icon(
                imageVector = Icons.Filled.Add,
                contentDescription = stringResource(R.string.new_expense),
                tint = Color.Black,
                modifier = Modifier.size(32.dp)
            )
        }
    }
}

@Composable
fun WeeklyBarChart(dailyData: List<DayData>) {
    val maxValue = (dailyData.maxOfOrNull { maxOf(it.gastos, it.ingresos) } ?: 0.0).coerceAtLeast(1.0)

    Column {
        // Leyenda
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(MaterialTheme.colorScheme.error, RoundedCornerShape(2.dp))
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.expenses), style = MaterialTheme.typography.labelSmall)
            }
            Spacer(modifier = Modifier.width(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(MaterialTheme.colorScheme.secondary, RoundedCornerShape(2.dp))
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.income), style = MaterialTheme.typography.labelSmall)
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Barras
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.Bottom
        ) {
            dailyData.forEach { day ->
                WeeklyBar(
                    dayLabel = day.dayLabel + if (day.expensePartial || day.incomePartial) "*" else "",
                    expenseUnavailable = day.expenseUnavailable, incomeUnavailable = day.incomeUnavailable,
                    gastos = day.gastos,
                    ingresos = day.ingresos,
                    maxValue = maxValue,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
fun WeeklyBar(
    dayLabel: String,
    gastos: Double,
    ingresos: Double,
    maxValue: Double,
    modifier: Modifier = Modifier,
    expenseUnavailable: Boolean = false,
    incomeUnavailable: Boolean = false
) {
    val gastosHeight = ((gastos / maxValue) * 100).coerceAtLeast(4.0).dp
    val ingresosHeight = ((ingresos / maxValue) * 100).coerceAtLeast(4.0).dp

    Column(
        modifier = modifier.padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.height(100.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.Center
        ) {
            if (expenseUnavailable) Text(stringResource(R.string.rate_missing_short), style = MaterialTheme.typography.labelSmall) else AnimatedBar(
                height = gastosHeight,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.width(10.dp)
            )
            Spacer(modifier = Modifier.width(2.dp))
            if (incomeUnavailable) Text(stringResource(R.string.rate_missing_short), style = MaterialTheme.typography.labelSmall) else AnimatedBar(
                height = ingresosHeight,
                color = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.width(10.dp)
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = dayLabel,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun AnimatedBar(
    height: Dp,
    color: Color,
    modifier: Modifier = Modifier
) {
    var isVisible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        isVisible = true
    }

    val animatedHeight by animateDpAsState(
        targetValue = if (isVisible) height else 0.dp,
        animationSpec = tween(durationMillis = 600, easing = FastOutSlowInEasing),
        label = "barHeight"
    )

    Box(
        modifier = modifier
            .width(10.dp)
            .height(animatedHeight)
            .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
            .background(color)
    )
}

@Composable
internal fun conversionText(summary: com.gastos.domain.model.ConversionSummary?, fallback: Double, fmt: (Double) -> String): String {
    if (summary == null) return fmt(fallback)
    if (summary.amount == null) return stringResource(R.string.total_unavailable)
    return fmt(summary.amount!!) + if (summary.isPartial) " · " + stringResource(R.string.total_partial) else ""
}
