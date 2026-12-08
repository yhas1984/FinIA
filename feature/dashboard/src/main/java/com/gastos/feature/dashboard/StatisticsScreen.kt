package com.gastos.feature.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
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
    viewModel: DashboardViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val locale = LocalLocale.current.platformLocale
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
            item {
                InteractiveAnalyticsCard(
                    type = uiState.analyticsType,
                    total = fmt(uiState.analyticsTotal),
                    slices = uiState.analyticsSlices,
                    emptyMessage = stringResource(R.string.no_movements_month),
                    fmt = fmt,
                    onTypeChange = viewModel::setAnalyticsType,
                    onSliceClick = viewModel::selectCategory
                )
            }
        }
    }
}
