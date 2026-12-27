package com.gastos.feature.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gastos.common.design.brandTonalButtonColors
import com.gastos.common.design.EssentialHeader
import com.gastos.domain.model.MovementReference
import com.gastos.domain.model.formatMoney
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date

/**
 * S13 · Calendario mensual a pantalla completa + Hoja del día.
 * Margen horizontal de 8 dp en la rejilla para garantizar 7×48 dp en 360 dp de ancho.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarFullScreen(
    onNavigateBack: () -> Unit,
    onAddExpenseForDate: (Long) -> Unit,
    onAddIncomeForDate: (Long) -> Unit,
    onOpenMovement: (MovementReference) -> Unit,
    viewModel: DashboardViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val locale = LocalLocale.current.platformLocale
    var showMonthPicker by rememberSaveable { mutableStateOf(false) }

    val monthLabel = remember(uiState.selectedMonth, locale) {
        Calendar.getInstance(locale).apply {
            clear()
            set(Calendar.YEAR, uiState.selectedMonth.year)
            set(Calendar.MONTH, uiState.selectedMonth.month - 1)
            set(Calendar.DAY_OF_MONTH, 1)
        }.let { cal ->
            SimpleDateFormat("MMMM yyyy", locale).format(cal.time)
                .replaceFirstChar { it.uppercase(locale) }
        }
    }

    val todayDay = remember(uiState.selectedMonth) {
        val nowCal = Calendar.getInstance()
        if (nowCal.get(Calendar.YEAR) == uiState.selectedMonth.year &&
            nowCal.get(Calendar.MONTH) + 1 == uiState.selectedMonth.month
        ) {
            nowCal.get(Calendar.DAY_OF_MONTH)
        } else null
    }

    val dayDataByNumber = remember(uiState.calendarDays) { uiState.calendarDays.associateBy { it.day } }
    val gridDays = remember(uiState.selectedMonth) { calendarGridDays(uiState.selectedMonth) }
    val weekdays = listOf("LU", "MA", "MI", "JU", "VI", "SÁ", "DO")

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { EssentialHeader("Calendario", onNavigateBack) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Selector único de mes (56 dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = viewModel::previousMonth,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Mes anterior")
                }
                TextButton(
                    onClick = { showMonthPicker = true },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(
                        text = "$monthLabel ▾",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
                IconButton(
                    onClick = viewModel::nextMonth,
                    enabled = !uiState.isCurrentMonth,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Mes siguiente")
                }
            }

            // Cabecera días de la semana (32 dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 32.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                weekdays.forEach { dayName ->
                    Text(
                        text = dayName,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Rejilla 7x6 (margen 8 dp -> 49 dp por celda en 360 dp; min 52 dp de alto)
            if (uiState.isLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    gridDays.chunked(7).forEach { week ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            week.forEach { day ->
                                val data = day?.let(dayDataByNumber::get)
                                val isSelected = day != null && day == uiState.selectedDay
                                val isToday = day != null && day == todayDay
                                FullCalendarCell(
                                    day = day,
                                    data = data,
                                    isSelected = isSelected,
                                    isToday = isToday,
                                    onClick = { day?.let(viewModel::selectDay) }
                                )
                            }
                        }
                    }
                }
            }

            // Leyenda siempre visible
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                LegendDot(color = MaterialTheme.colorScheme.error, label = "Gastos")
                Spacer(modifier = Modifier.width(16.dp))
                LegendDot(color = MaterialTheme.colorScheme.secondary, label = "Ingresos")
            }

            if (!uiState.isLoading && uiState.calendarDays.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Sin movimientos en ${monthLabel.lowercase(locale)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FilledTonalButton(
                        onClick = {
                            val cal = Calendar.getInstance().apply {
                                set(Calendar.YEAR, uiState.selectedMonth.year)
                                set(Calendar.MONTH, uiState.selectedMonth.month - 1)
                                set(Calendar.DAY_OF_MONTH, 1)
                            }
                            onAddExpenseForDate(cal.timeInMillis)
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                        colors = brandTonalButtonColors()
                    ) {
                        Text("Añadir gasto")
                    }
                }
            }
        }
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

    val selectedDay = uiState.selectedDay
    if (selectedDay != null) {
        val dayEpoch = remember(uiState.selectedMonth, selectedDay) {
            Calendar.getInstance().apply {
                set(Calendar.YEAR, uiState.selectedMonth.year)
                set(Calendar.MONTH, uiState.selectedMonth.month - 1)
                set(Calendar.DAY_OF_MONTH, selectedDay)
                set(Calendar.HOUR_OF_DAY, 12)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }

        ModalBottomSheet(onDismissRequest = viewModel::clearSelectedDay) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Día $selectedDay · $monthLabel",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Titular: Neto del día (sin tercera fila de balance)
                val net = uiState.selectedDayBalance
                val netSign = if (net >= 0) "+" else "−"
                val netColor = if (net >= 0) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Neto del día",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = netSign + formatMoney(kotlin.math.abs(net), uiState.defaultCurrency, locale),
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = netColor
                    )
                }

                // Dos filas: Gastos e Ingresos
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 32.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Gastos", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = "−" + formatMoney(uiState.selectedDayExpenses, uiState.defaultCurrency, locale),
                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 32.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Ingresos", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = "+" + formatMoney(uiState.selectedDayIncomes, uiState.defaultCurrency, locale),
                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.secondary
                    )
                }

                // Acciones con la fecha del día
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            viewModel.clearSelectedDay()
                            onAddExpenseForDate(dayEpoch)
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) {
                        Text("Añadir gasto")
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.clearSelectedDay()
                            onAddIncomeForDate(dayEpoch)
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) {
                        Text("Añadir ingreso")
                    }
                }

                HorizontalDivider()

                if (uiState.dayMovements.isEmpty()) {
                    Text(
                        text = "Sin movimientos este día.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    uiState.dayMovements.forEach { item ->
                        val sign = if (item.isExpense) "−" else "+"
                        val itemCurrency = item.originalCurrency ?: uiState.defaultCurrency
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clickable(role = Role.Button) {
                                    item.reference?.let {
                                        viewModel.clearSelectedDay()
                                        onOpenMovement(it)
                                    }
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = if (item.isExpense) Icons.AutoMirrored.Filled.ReceiptLong else Icons.Default.Payments,
                                contentDescription = null,
                                tint = if (item.isExpense) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.descripcion.ifBlank { "Sin proveedor" }, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    DateFormat.getDateInstance(DateFormat.SHORT, locale).format(Date(item.fecha)),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = sign + formatMoney(kotlin.math.abs(item.monto), itemCurrency, locale),
                                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
                            )
                            Icon(Icons.Default.ChevronRight, contentDescription = null)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.FullCalendarCell(
    day: Int?,
    data: CalendarDayData?,
    isSelected: Boolean,
    isToday: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    val bg = when {
        day == null -> Color.Transparent
        isToday -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    }
    val cellDesc = buildString {
        if (day != null) {
            append("Día $day")
            if (isToday) append(", Hoy")
            if (data != null) {
                if (data.gastos > 0.0) append(", con gastos")
                if (data.ingresos > 0.0) append(", con ingresos")
            }
        }
    }

    Box(
        modifier = Modifier
            .weight(1f)
            .heightIn(min = 52.dp)
            .clip(shape)
            .background(bg)
            .then(
                if (isSelected && day != null) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape)
                } else {
                    Modifier
                }
            )
            .then(
                if (day != null) {
                    Modifier
                        .semantics { contentDescription = cellDesc }
                        .clickable(role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                }
            )
            .padding(vertical = 6.dp, horizontal = 2.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        if (day != null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = day.toString(),
                    fontSize = 14.sp,
                    fontWeight = if (isToday || isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (data != null && (data.gastos > 0.0 || data.ingresos > 0.0)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (data.gastos > 0.0) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.error)
                            )
                        }
                        if (data.ingresos > 0.0) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.secondary)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
