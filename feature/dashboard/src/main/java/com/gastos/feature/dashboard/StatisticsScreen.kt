package com.gastos.feature.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.gastos.domain.model.DisplayRegion
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gastos.common.design.EssentialHeader
import com.gastos.domain.model.formatMoney

/** Estadísticas del mes para el carril 4 de la nav 2.0 (Particular). */
@Composable
fun StatisticsScreen(
    defaultCurrency: String = "EUR",
    onOpen: (com.gastos.domain.model.MovementReference) -> Unit = {},
    viewModel: DashboardViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val locale = DisplayRegion.locale()
    val summary = uiState.conversions["analyticsTotal"]
    val missing = listOf("totalGastosMes", "totalIngresosMes").flatMap {
        uiState.conversions[it]?.excluded.orEmpty()
    }
    val fmt: (Double) -> String = { amount -> formatMoney(amount, defaultCurrency, locale) }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { EssentialHeader(stringResource(R.string.analytics)) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (missing.isNotEmpty()) item {
                androidx.compose.material3.OutlinedCard(Modifier.fillMaxWidth()) {
                    androidx.compose.foundation.layout.Column(Modifier.padding(16.dp)) {
                        androidx.compose.material3.Text(stringResource(R.string.partial_charts_notice))
                        missing.groupBy { it.currency }.forEach { (currency, rows) ->
                            androidx.compose.material3.Text("${rows.size} · " +
                                formatMoney(rows.sumOf { kotlin.math.abs(it.amount) }, currency, locale))
                        }
                        androidx.compose.material3.TextButton(viewModel::refreshRates) {
                            androidx.compose.material3.Text(stringResource(R.string.refresh_exchange_rates))
                        }
                    }
                }
            }
            item {
                FinancialCalendarCard(uiState.selectedMonth, uiState.selectedMonthLabel, uiState.isCurrentMonth,
                    uiState.calendarDays, uiState.selectedDay,
                    if (uiState.isCurrentMonth) java.time.LocalDate.now().dayOfMonth else null,
                    viewModel::selectDay, viewModel::previousMonth, viewModel::nextMonth, fmt)
            }
            if (uiState.selectedDay != null) {
                items(uiState.dayMovements.size) { index ->
                    val row = uiState.dayMovements[index]
                    androidx.compose.material3.TextButton({ row.reference?.let(onOpen) }) {
                        androidx.compose.material3.Text(row.descripcion + " · " +
                            formatMoney(row.monto, row.originalCurrency ?: defaultCurrency, locale))
                    }
                }
            }
            item {
                InteractiveAnalyticsCard(
                    type = uiState.analyticsType,
                    total = conversionText(summary, uiState.analyticsTotal, fmt),
                    slices = uiState.analyticsSlices,
                    emptyMessage = stringResource(if (summary?.isUnavailable == true) R.string.total_unavailable else R.string.no_movements_month),
                    fmt = fmt,
                    onTypeChange = viewModel::setAnalyticsType,
                    onSliceClick = viewModel::selectCategory
                )
            }
        }
    }

    uiState.categoryDetail?.let { detail ->
        AnalyticsDrillDownSheet(type = uiState.analyticsType, monthLabel = uiState.selectedMonthLabel,
            detail = detail, selectedSubcategory = uiState.selectedSubcategory,
            subcategoryValueToLabel = { it.orEmpty() }, movements = uiState.movements, fmt = fmt,
            onBack = viewModel::resetDrillDown, onSelectSubcategory = viewModel::selectSubcategory,
            onOpenMovement = { it.reference?.let(onOpen) }, onDismiss = viewModel::resetDrillDown)
    }
}
