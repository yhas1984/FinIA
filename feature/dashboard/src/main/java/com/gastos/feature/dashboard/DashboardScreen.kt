package com.gastos.feature.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gastos.common.design.EssentialHeader
import com.gastos.domain.model.MovementReference
import java.text.SimpleDateFormat
import java.util.Calendar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel = hiltViewModel(),
    limitsModel: MonthlyLimitsViewModel = hiltViewModel(),
    defaultCurrency: String = "EUR",
    quarterVatState: QuarterVatUiState = QuarterVatUiState(currency = defaultCurrency),
    isPro: Boolean = false,
    calendarRowEnabled: Boolean = true,
    lastBackupSummary: String? = null,
    onSelectQuarter: (Int, Int) -> Unit = { _, _ -> },
    onOpenVatDetail: () -> Unit = {},
    onExportForAdvisor: () -> Unit = {},
    onRetryVat: () -> Unit = {},
    onRegisterExpense: () -> Unit = {},
    onRegisterIncome: () -> Unit = {},
    onRestoreBackup: () -> Unit = {},
    onReviewExpenses: () -> Unit = {},
    onOpenCalendar: () -> Unit = {},
    onToggleCalendarRow: (Boolean) -> Unit = {},
    onNavigateToChat: () -> Unit = {},
    onNavigateToSettings: () -> Unit = {},
    onNavigateToBackup: () -> Unit = {},
    onOpenMovement: (isExpense: Boolean, id: Long) -> Unit = { _, _ -> },
    onOpenReference: ((MovementReference) -> Unit)? = null,
    customizationOnly: Boolean = false,
    onNavigateBack: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val appLocale = LocalLocale.current.platformLocale

    val activityVisible = DashboardWidget.BALANCE.id !in uiState.hiddenWidgets
    val recentVisible = DashboardWidget.CASHFLOW.id !in uiState.hiddenWidgets

    if (customizationOnly) {
        PersonalizeHomeScreen(
            activityVisible = activityVisible,
            recentVisible = recentVisible,
            calendarVisible = calendarRowEnabled,
            onToggleActivity = { enabled ->
                if (enabled) viewModel.restoreWidget(DashboardWidget.BALANCE.id)
                else viewModel.hideWidget(DashboardWidget.BALANCE.id)
            },
            onToggleRecent = { enabled ->
                if (enabled) viewModel.restoreWidget(DashboardWidget.CASHFLOW.id)
                else viewModel.hideWidget(DashboardWidget.CASHFLOW.id)
            },
            onToggleCalendar = onToggleCalendarRow,
            onReset = {
                viewModel.restoreWidget(DashboardWidget.BALANCE.id)
                viewModel.restoreWidget(DashboardWidget.CASHFLOW.id)
                onToggleCalendarRow(true)
            },
            onNavigateBack = onNavigateBack
        )
        return
    }

    var showQuarterPicker by rememberSaveable { mutableStateOf(false) }
    var showMonthPicker by rememberSaveable { mutableStateOf(false) }
    var showAnalyticsSheet by rememberSaveable { mutableStateOf(false) }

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

    val isFirstUse = !uiState.isLoading && uiState.totalFacturas == 0 && uiState.totalIngresosCount == 0

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            EssentialHeader(
                title = "FinAI",
                onBack = null
            ) {
                if (isPro) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = "Pro",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                }
                IconButton(
                    onClick = onNavigateToSettings,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.settings))
                }
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
        ) {
            if (isFirstUse) {
                // Modo primer uso (§5.6)
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "Tu primer gasto, en menos de 30 segundos.",
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                            )
                            Text(
                                text = "Solo necesitas el importe y el proveedor. IVA 21 % ya está puesto; puedes cambiarlo.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = onRegisterExpense,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                Text("Registrar gasto")
                            }
                            OutlinedButton(
                                onClick = onRegisterIncome,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                Text("Registrar ingreso")
                            }
                            TextButton(
                                onClick = onRestoreBackup,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            ) {
                                Text("Restaurar una copia .finai")
                            }
                            Text(
                                text = "Por defecto, tus datos se quedan en este móvil.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                item { AiEntryRow(onClick = onNavigateToChat) }
            } else {
                // 1. QuarterVatCard (por encima del pliegue)
                item {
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

                // 2. Acción rápida: Registrar gasto (visible sin scroll a 100%)
                item {
                    FilledTonalButton(
                        onClick = onRegisterExpense,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Registrar gasto")
                    }
                }

                // 3. ActivityCard (único selector de mes en Inicio)
                if (activityVisible) {
                    item {
                        val hasMovementsInMonth = uiState.totalGastosMes > 0.0 || uiState.totalIngresosMes > 0.0
                        ActivityCard(
                            monthLabel = selectedMonthLabel,
                            totalIncomes = uiState.totalIngresosMes,
                            totalExpenses = uiState.totalGastosMes,
                            netBalance = uiState.balanceMes,
                            currency = defaultCurrency,
                            hasMovementsInMonth = hasMovementsInMonth,
                            onPickMonth = { showMonthPicker = true },
                            onOpenAnalytics = { showAnalyticsSheet = true },
                            onRegisterExpense = onRegisterExpense
                        )
                    }
                }

                // 4. TrustRow
                item {
                    TrustRow(
                        lastBackupSummary = lastBackupSummary,
                        onClick = onNavigateToBackup
                    )
                }

                // 5. RecentMovementsCard (máximo 3 filas)
                if (recentVisible && uiState.recentMovements.isNotEmpty()) {
                    item {
                        RecentMovementsCard(
                            movements = uiState.recentMovements,
                            defaultCurrency = defaultCurrency,
                            onOpenMovement = { mov ->
                                val ref = mov.reference
                                if (ref != null && onOpenReference != null) {
                                    onOpenReference(ref)
                                } else {
                                    onOpenMovement(mov.isExpense, mov.id)
                                }
                            },
                            onViewAll = onReviewExpenses
                        )
                    }
                }

                // 6. AiEntryRow (único punto IA en Inicio, sin FAB)
                item {
                    AiEntryRow(onClick = onNavigateToChat)
                }

                // 7. CalendarEntryRow (fila secundaria a S13)
                if (calendarRowEnabled) {
                    item {
                        CalendarEntryRow(onClick = onOpenCalendar)
                    }
                }
            }
        }
    }

    if (showQuarterPicker) {
        val cal = Calendar.getInstance()
        val currentYear = cal.get(Calendar.YEAR)
        val currentQuarter = (cal.get(Calendar.MONTH) / 3) + 1
        QuarterPickerSheet(
            selectedYear = quarterVatState.year,
            selectedQuarter = quarterVatState.quarter,
            availableYears = (quarterVatState.availableYears + uiState.availableYears).distinct().sortedDescending(),
            currentYear = currentYear,
            currentQuarter = currentQuarter,
            onSelectQuarter = onSelectQuarter,
            onDismiss = { showQuarterPicker = false }
        )
    }

    if (showMonthPicker) {
        val currentCal = Calendar.getInstance()
        MonthPickerSheet(
            currentMonth = uiState.selectedMonth,
            maxMonth = MonthRef(currentCal.get(Calendar.YEAR), currentCal.get(Calendar.MONTH) + 1),
            onSelect = { year, month ->
                viewModel.selectMonth(year, month)
                showMonthPicker = false
            },
            onDismiss = { showMonthPicker = false }
        )
    }

    if (showAnalyticsSheet) {
        ModalBottomSheet(onDismissRequest = { showAnalyticsSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp)
            ) {
                InteractiveAnalyticsCard(
                    type = uiState.analyticsType,
                    total = com.gastos.domain.model.formatMoney(uiState.analyticsTotal, defaultCurrency, appLocale),
                    slices = uiState.analyticsSlices,
                    emptyMessage = "Sin datos en este periodo",
                    fmt = { amt -> com.gastos.domain.model.formatMoney(amt, defaultCurrency, appLocale) },
                    onTypeChange = viewModel::setAnalyticsType,
                    onSliceClick = { category ->
                        showAnalyticsSheet = false
                        viewModel.selectCategory(category)
                    }
                )
            }
        }
    }
}

@Composable
fun AutoSizeMonetaryText(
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
