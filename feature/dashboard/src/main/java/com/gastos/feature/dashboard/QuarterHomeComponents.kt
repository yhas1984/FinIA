package com.gastos.feature.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gastos.common.design.brandFilterChipColors
import com.gastos.common.design.EssentialHeader
import com.gastos.common.design.brandTonalButtonColors
import com.gastos.domain.model.formatMoney
import com.gastos.common.design.extended
import java.text.DateFormat
import java.util.Date

enum class QuarterVatResultKind { PAY, REFUND, ZERO }

data class QuarterVatUiState(
    val periodLabel: String = "",
    val year: Int = 2026,
    val quarter: Int = 4,
    val outputQuota: Double = 0.0,
    val inputQuota: Double = 0.0,
    val result: Double = 0.0,
    val resultKind: QuarterVatResultKind = QuarterVatResultKind.ZERO,
    val outputDocuments: Int = 0,
    val inputDocuments: Int = 0,
    val totalExcluded: Int = 0,
    val currency: String = "EUR",
    val isQuarterly: Boolean = true,
    val availableYears: List<Int> = emptyList(),
    val isLoading: Boolean = false,
    val hasError: Boolean = false,
    val isOfflineWithPendingConversion: Boolean = false,
    val expensesWithoutVatInQuarter: Int? = null
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuarterVatCard(
    state: QuarterVatUiState,
    expensesWithoutVatCount: Int,
    onPickQuarter: () -> Unit,
    onOpenDetail: () -> Unit,
    onExport: () -> Unit,
    onReviewExpenses: () -> Unit,
    onRegisterExpense: () -> Unit,
    onRetry: () -> Unit
) {
    val locale = LocalLocale.current.platformLocale
    val isLargeFont = LocalDensity.current.fontScale >= 1.3f
    val totalDocs = state.outputDocuments + state.inputDocuments
    val missingVatCount = state.expensesWithoutVatInQuarter ?: expensesWithoutVatCount

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .wrapContentHeight(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val headerTitle = if (state.isQuarterly) "IVA DEL TRIMESTRE" else "IVA DEL PERIODO"
            if (isLargeFont) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = headerTitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AssistChip(
                            onClick = onPickQuarter,
                            label = { Text(state.periodLabel.ifBlank { "T${state.quarter} ${state.year}" }) },
                            modifier = Modifier.heightIn(min = 32.dp)
                        )
                        IconButton(
                            onClick = onOpenDetail,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = "Cómo se calcula",
                                modifier = Modifier.size(24.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 32.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = headerTitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        AssistChip(
                            onClick = onPickQuarter,
                            label = { Text(state.periodLabel.ifBlank { "T${state.quarter} ${state.year}" }) },
                            modifier = Modifier.heightIn(min = 32.dp)
                        )
                    }
                    IconButton(
                        onClick = onOpenDetail,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = "Cómo se calcula",
                            modifier = Modifier.size(24.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            when {
                state.isLoading -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = "Calculando IVA del trimestre…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                state.hasError -> {
                    Text(
                        text = "No pudimos calcular el IVA.",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    OutlinedButton(
                        onClick = onRetry,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Reintentar")
                    }
                }
                totalDocs == 0 && missingVatCount > 0 -> {
                    Text(
                        text = "Aún no hay IVA registrado",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val missingLabel = if (missingVatCount == 1) "1 gasto sin IVA" else "$missingVatCount gastos sin IVA"
                    Text(
                        text = "Tienes $missingLabel. Añádelo para ver el trimestre.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (isLargeFont) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = onReviewExpenses,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                colors = brandTonalButtonColors()
                            ) { Text("Revisar gastos") }
                            TextButton(
                                onClick = onRegisterExpense,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            ) { Text("Registrar gasto") }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TextButton(
                                onClick = onReviewExpenses,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Revisar gastos") }
                            FilledTonalButton(
                                onClick = onRegisterExpense,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                colors = brandTonalButtonColors()
                            ) { Text("Registrar gasto") }
                        }
                    }
                }
                else -> {
                    val resultText = formatMoney(kotlin.math.abs(state.result), state.currency, locale)
                    val resultLabel = when (state.resultKind) {
                        QuarterVatResultKind.PAY -> "A ingresar"
                        QuarterVatResultKind.REFUND -> "A compensar o devolver"
                        QuarterVatResultKind.ZERO -> "Sin cuota"
                    }
                    val outputFormatted = formatMoney(state.outputQuota, state.currency, locale)
                    val inputFormatted = if (state.inputQuota == 0.0) {
                        formatMoney(0.0, state.currency, locale)
                    } else {
                        "−" + formatMoney(kotlin.math.abs(state.inputQuota), state.currency, locale)
                    }
                    val accessibilitySummary =
                        "IVA del trimestre ${state.periodLabel}: $resultText $resultLabel. Estimado. " +
                            "Repercutido $outputFormatted; soportado $inputFormatted; " +
                            "$totalDocs documentos, ${state.totalExcluded} incidencias."

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clearAndSetSemantics { contentDescription = accessibilitySummary },
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        VatResultText(text = resultText)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = resultLabel,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (state.totalExcluded > 0) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.extended.warningContainer
                                ) {
                                    Text(
                                        text = "Cálculo parcial",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.extended.onWarningContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = if (state.totalExcluded > 0) {
                                "Estimado · Orientativo · Resultado con lo registrado"
                            } else {
                                "Estimado · Orientativo"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        VatQuotaRow(label = "Repercutido", value = outputFormatted)
                        VatQuotaRow(label = "Soportado", value = inputFormatted)
                    }

                    if (state.isOfflineWithPendingConversion) {
                        Text(
                            text = "Sin conexión. El cálculo usa tus datos locales.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (state.totalExcluded > 0) {
                        VatQualityBanner(
                            excludedCount = state.totalExcluded,
                            onReview = onOpenDetail
                        )
                    }

                    if (isLargeFont) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics(mergeDescendants = false) {},
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledTonalButton(
                                onClick = onExport,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                colors = brandTonalButtonColors()
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Exportar")
                            }
                            TextButton(
                                onClick = onOpenDetail,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            ) {
                                Text("Ver detalle")
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics(mergeDescendants = false) {},
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = onOpenDetail,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Ver detalle")
                            }
                            FilledTonalButton(
                                onClick = onExport,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                colors = brandTonalButtonColors()
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Exportar")
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Cifra principal de IVA sin AutoSize para respetar la escala del sistema a 200 %.
 */
@Composable
fun VatResultText(
    text: String,
    modifier: Modifier = Modifier
) {
    Text(
        text = text,
        modifier = modifier.fillMaxWidth(),
        style = MaterialTheme.typography.displaySmall.copy(
            fontWeight = FontWeight.Bold,
            fontFeatureSettings = "tnum"
        ),
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 3,
        softWrap = true
    )
}

@Composable
private fun VatQuotaRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 32.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum"
            ),
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
fun VatQualityBanner(
    excludedCount: Int,
    onReview: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.extended.warningContainer
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.extended.onWarningContainer,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = if (excludedCount == 1) {
                    "1 documento no incluido en el cálculo"
                } else {
                    "$excludedCount documentos no incluidos en el cálculo"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.extended.onWarningContainer,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onReview,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Revisar", color = MaterialTheme.extended.onWarningContainer)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuarterPickerSheet(
    selectedYear: Int,
    selectedQuarter: Int,
    availableYears: List<Int>,
    currentYear: Int,
    currentQuarter: Int,
    onSelectQuarter: (Int, Int) -> Unit,
    onDismiss: () -> Unit
) {
    val years = (availableYears + listOf(selectedYear, currentYear)).distinct().sortedDescending()
    var pickedYear by remember(selectedYear) { mutableIntStateOf(selectedYear) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Elegir trimestre",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
            )

            // Todos los años con datos
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                years.forEach { yr ->
                    FilterChip(
                        selected = pickedYear == yr,
                        onClick = { pickedYear = yr },
                        label = { Text(yr.toString()) },
                        modifier = Modifier.heightIn(min = 48.dp),
                        colors = brandFilterChipColors()
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                (1..4).forEach { q ->
                    val isSelected = pickedYear == selectedYear && q == selectedQuarter
                    val isCurrent = pickedYear == currentYear && q == currentQuarter
                    OutlinedButton(
                        onClick = {
                            onSelectQuarter(pickedYear, q)
                            onDismiss()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                        border = BorderStroke(
                            width = if (isSelected) 2.dp else 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        colors = if (isSelected) {
                            ButtonDefaults.outlinedButtonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        } else {
                            ButtonDefaults.outlinedButtonColors()
                        }
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Text("T$q")
                            }
                            if (isCurrent) {
                                Text(
                                    text = "Actual",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }
            }

            TextButton(
                onClick = {
                    onSelectQuarter(currentYear, currentQuarter)
                    onDismiss()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Text("Ir al trimestre actual")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MonthPickerSheet(
    currentMonth: MonthRef,
    maxMonth: MonthRef,
    onSelect: (Int, Int) -> Unit,
    onDismiss: () -> Unit
) {
    val locale = LocalLocale.current.platformLocale
    var pickedYear by remember(currentMonth.year) { mutableIntStateOf(currentMonth.year) }
    val monthNames = remember(locale) {
        (0..11).map { m ->
            java.util.Calendar.getInstance(locale).apply {
                clear()
                set(java.util.Calendar.MONTH, m)
                set(java.util.Calendar.DAY_OF_MONTH, 1)
            }.let { cal ->
                java.text.SimpleDateFormat("MMM", locale).format(cal.time).replaceFirstChar { it.uppercase(locale) }
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Elegir mes",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { pickedYear-- }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.ChevronLeft, contentDescription = "Año anterior")
                }
                Text(
                    text = pickedYear.toString(),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                )
                IconButton(
                    onClick = { if (pickedYear < maxMonth.year) pickedYear++ },
                    enabled = pickedYear < maxMonth.year,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Default.ChevronRight, contentDescription = "Año siguiente")
                }
            }

            (0..2).forEach { rowIdx ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    (1..4).forEach { colIdx ->
                        val monthNum = rowIdx * 4 + colIdx
                        val enabled = pickedYear < maxMonth.year || monthNum <= maxMonth.month
                        val isCurrent = pickedYear == maxMonth.year && monthNum == maxMonth.month
                        val isSelected = pickedYear == currentMonth.year && monthNum == currentMonth.month
                        FilledTonalButton(
                            onClick = {
                                onSelect(pickedYear, monthNum)
                                onDismiss()
                            },
                            enabled = enabled,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            colors = if (isSelected) {
                                ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            } else {
                                brandTonalButtonColors()
                            }
                        ) {
                            Text(if (isCurrent) "Actual" else monthNames[monthNum - 1])
                        }
                    }
                }
            }

            TextButton(
                onClick = {
                    onSelect(maxMonth.year, maxMonth.month)
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Text("Ir al mes actual")
            }
        }
    }
}

@Composable
fun ActivityCard(
    monthLabel: String,
    totalIncomes: Double,
    totalExpenses: Double,
    netBalance: Double,
    currency: String,
    hasMovementsInMonth: Boolean,
    onPickMonth: () -> Unit,
    onOpenAnalytics: () -> Unit,
    onRegisterExpense: () -> Unit
) {
    val locale = LocalLocale.current.platformLocale
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 156.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Actividad del mes",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                )
                AssistChip(
                    onClick = onPickMonth,
                    label = { Text("$monthLabel ▾") },
                    modifier = Modifier.heightIn(min = 32.dp)
                )
            }

            if (!hasMovementsInMonth) {
                Text(
                    text = "Sin movimientos en ${monthLabel.lowercase(locale)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = onRegisterExpense,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Registrar gasto")
                }
            } else {
                ActivityAmountRow(
                    label = "Ingresos",
                    value = "+" + formatMoney(totalIncomes, currency, locale),
                    color = MaterialTheme.colorScheme.secondary
                )
                ActivityAmountRow(
                    label = "Gastos",
                    value = "−" + formatMoney(totalExpenses, currency, locale),
                    color = MaterialTheme.colorScheme.error
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 32.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Neto",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                    val netSign = if (netBalance >= 0) "+" else "−"
                    Text(
                        text = netSign + formatMoney(kotlin.math.abs(netBalance), currency, locale),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum"
                        )
                    )
                }
                TextButton(
                    onClick = onOpenAnalytics,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Ver estadísticas")
                }
            }
        }
    }
}

@Composable
private fun ActivityAmountRow(
    label: String,
    value: String,
    color: androidx.compose.ui.graphics.Color
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 32.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum"
            ),
            color = color
        )
    }
}

@Composable
fun TrustRow(
    lastBackupSummary: String?,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (lastBackupSummary != null) {
                    "Guardado en este móvil · Copia cifrada: $lastBackupSummary"
                } else {
                    "Sin copia todavía · Crear copia"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun RecentMovementsCard(
    movements: List<AnalyticsMovement>,
    defaultCurrency: String,
    onOpenMovement: (AnalyticsMovement) -> Unit,
    onViewAll: () -> Unit
) {
    if (movements.isEmpty()) return
    val locale = LocalLocale.current.platformLocale

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 232.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Últimos movimientos",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                )
                TextButton(
                    onClick = onViewAll,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Ver todos")
                }
            }

            movements.take(3).forEach { item ->
                val currency = item.originalCurrency ?: defaultCurrency
                val sign = if (item.isExpense) "−" else "+"
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable(role = Role.Button) { onOpenMovement(item) }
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
                        Text(
                            text = item.descripcion.ifBlank { "Sin proveedor" },
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = DateFormat.getDateInstance(DateFormat.SHORT, locale).format(Date(item.fecha)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = sign + formatMoney(kotlin.math.abs(item.monto), currency, locale),
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = if (item.isExpense) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.secondary
                    )
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
fun AiEntryRow(onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.SmartToy,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Asistente IA",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = "Opcional",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = "Escanea, dicta o pregunta. Con tu clave o plan opcional.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun CalendarEntryRow(onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.CalendarMonth,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Calendario financiero",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                )
                Text(
                    text = "Consulta un día",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * §5.13 Ajustes → Inicio: máximo 3 tarjetas + calendario como fila secundaria.
 */
@Composable
fun PersonalizeHomeScreen(
    activityVisible: Boolean,
    recentVisible: Boolean,
    calendarVisible: Boolean,
    onToggleActivity: (Boolean) -> Unit,
    onToggleRecent: (Boolean) -> Unit,
    onToggleCalendar: (Boolean) -> Unit,
    onReset: () -> Unit,
    onNavigateBack: () -> Unit
) {
    Scaffold(
        topBar = { EssentialHeader("Personalizar inicio", onNavigateBack) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Inicio muestra como máximo tres tarjetas. El IVA del trimestre siempre está visible.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("IVA del trimestre", style = MaterialTheme.typography.titleSmall)
                            Text("Siempre visible", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Actividad del mes", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Switch(checked = activityVisible, onCheckedChange = onToggleActivity)
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Últimos movimientos", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Switch(checked = recentVisible, onCheckedChange = onToggleRecent)
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Calendario", style = MaterialTheme.typography.titleSmall)
                        Text("Fila secundaria en Inicio", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = calendarVisible, onCheckedChange = onToggleCalendar)
                }
            }

            OutlinedButton(
                onClick = onReset,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Text("Restablecer")
            }
        }
    }
}
