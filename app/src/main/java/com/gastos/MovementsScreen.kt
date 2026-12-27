package com.gastos

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.gastos.domain.model.MovementReference
import com.gastos.feature.incomes.IncomesScreen
import com.gastos.feature.invoices.InvoicesScreen

/** Destino «Movimientos» de la nav 2.0: gastos e ingresos en una sola pantalla. */
@Composable
internal fun MovementsScreen(
    isAutonomo: Boolean,
    onNavigateToExpense: (Long) -> Unit,
    onNavigateToIncome: (Long) -> Unit,
    onOpenMovement: (MovementReference) -> Unit,
    onExportForAdvisor: (Long?) -> Unit
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        PrimaryTabRow(selectedTabIndex = selectedTab) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text(stringResource(R.string.expenses_title)) }
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text(stringResource(R.string.income_title)) }
            )
        }
        if (selectedTab == 0) {
            InvoicesScreen(
                onNavigateToEdit = onNavigateToExpense,
                onOpenMovement = onOpenMovement,
                onExportForAdvisor = onExportForAdvisor,
                isAutonomo = isAutonomo,
                showHeader = false
            )
        } else {
            IncomesScreen(
                onNavigateToEdit = onNavigateToIncome,
                onOpenMovement = onOpenMovement,
                onExportForAdvisor = onExportForAdvisor,
                isAutonomo = isAutonomo,
                showHeader = false
            )
        }
    }
}
