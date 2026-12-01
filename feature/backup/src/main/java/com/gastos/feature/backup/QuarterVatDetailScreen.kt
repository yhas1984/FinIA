package com.gastos.feature.backup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gastos.common.design.EssentialHeader
import com.gastos.domain.model.formatMoney

/**
 * S03 · Detalle de IVA:
 * Consume exactamente el mismo [FiscalSummary] que S02 y S07.
 */
@Composable
fun QuarterVatDetailScreen(
    summary: FiscalSummary?,
    countryCode: String,
    isLoading: Boolean = false,
    onNavigateBack: () -> Unit,
    onExportForAdvisor: () -> Unit,
    onReviewExpenses: () -> Unit,
    onRegisterExpense: () -> Unit,
    onOpenRegionalSettings: () -> Unit,
    onRetry: () -> Unit
) {
    val locale = LocalLocale.current.platformLocale
    var showOverflow by remember { mutableStateOf(false) }
    var showHowCalculated by rememberSaveable { mutableStateOf(false) }

    val periodLabel = summary?.period?.label() ?: ""
    val headerTitle = if (periodLabel.isNotBlank()) "IVA · $periodLabel" else "Detalle de IVA"

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            EssentialHeader(headerTitle, onNavigateBack) {
                Box {
                    IconButton(
                        onClick = { showOverflow = true },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Ajustes del informe")
                    }
                    DropdownMenu(
                        expanded = showOverflow,
                        onDismissRequest = { showOverflow = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Cambiar país o moneda") },
                            onClick = {
                                showOverflow = false
                                onOpenRegionalSettings()
                            }
                        )
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when {
                isLoading -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text("Calculando resumen de IVA…", style = MaterialTheme.typography.bodyMedium)
                }
                summary == null -> {
                    Text(
                        text = "No pudimos calcular el IVA.",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    OutlinedButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Reintentar")
                    }
                }
                summary.output.documents == 0 && summary.input.documents == 0 && summary.totalExcluded == 0 -> {
                    Text(
                        text = "Aún no hay documentos en este trimestre.",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Button(
                        onClick = onRegisterExpense,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text("Registrar gasto")
                    }
                }
                else -> {
                    val resultLabel = when (summary.resultKind) {
                        VatResultKind.PAYABLE -> "A ingresar"
                        VatResultKind.REFUNDABLE -> "A compensar o devolver"
                        VatResultKind.ZERO -> "Sin cuota"
                    }

                    // Resultado principal (idéntico a S02)
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = formatMoney(summary.result.abs().toDouble(), summary.currency, locale),
                                style = MaterialTheme.typography.displaySmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontFeatureSettings = "tnum"
                                ),
                                maxLines = 3,
                                softWrap = true
                            )
                            Text(resultLabel, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                            Text(
                                text = "Estimado · Orientativo",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(4.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Documentos incluidos", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("${summary.output.documents + summary.input.documents}", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold))
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Incidencias", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("${summary.totalExcluded}", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold))
                            }
                        }
                    }

                    // Desglose Repercutido y Soportado
                    VatBlockCard(title = "Repercutido", block = summary.output, currency = summary.currency)
                    VatBlockCard(title = "Soportado", block = summary.input, currency = summary.currency)

                    // Excluidos agrupados por motivo
                    if (summary.totalExcluded > 0) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.errorContainer
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                                    Text(
                                        text = "${summary.totalExcluded} documentos no incluidos",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                                val missingVat = summary.excluded[VatExclusion.MISSING_TAX_DATA] ?: 0
                                val missingRate = summary.excluded[VatExclusion.MISSING_RATE] ?: 0
                                val foreignCurr = summary.excluded[VatExclusion.FOREIGN_CURRENCY] ?: 0
                                val exempt = summary.excluded[VatExclusion.EXEMPT] ?: 0
                                if (missingVat > 0) ExcludedReasonRow("Sin datos de IVA", missingVat)
                                if (missingRate > 0) ExcludedReasonRow("Sin tipo", missingRate)
                                if (foreignCurr > 0) ExcludedReasonRow("Otra moneda", foreignCurr)
                                if (exempt > 0) ExcludedReasonRow("Exento", exempt)
                                TextButton(
                                    onClick = onReviewExpenses,
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("Revisar", color = MaterialTheme.colorScheme.onErrorContainer)
                                }
                            }
                        }
                    }

                    // CTA Exportar para gestoría
                    Button(
                        onClick = onExportForAdvisor,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Exportar para gestoría")
                    }

                    // Acordeón "Cómo se calcula" + disclaimer
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Cómo se calcula", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
                                IconButton(
                                    onClick = { showHowCalculated = !showHowCalculated },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = if (showHowCalculated) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = if (showHowCalculated) "Ocultar explicación" else "Ver explicación"
                                    )
                                }
                            }
                            if (showHowCalculated) {
                                Spacer(Modifier.height(8.dp))
                                val disclaimer = if (countryCode.equals("ES", ignoreCase = true)) {
                                    "Estimado a partir de tus documentos. No es una autoliquidación ni sustituye al modelo 303."
                                } else {
                                    stringResource(R.string.fiscal_disclaimer_generic)
                                }
                                Text(
                                    text = disclaimer,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VatBlockCard(title: String, block: VatBlock, currency: String) {
    val locale = LocalLocale.current.platformLocale
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                Text(
                    text = formatMoney(block.quota.toDouble(), currency, locale),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
                )
            }
            if (block.lines.isEmpty()) {
                Text("Sin cuotas registradas", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                block.lines.forEach { line ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = "IVA ${FiscalSummaryText.rate(line.rate)} · Base ${formatMoney(line.base.toDouble(), currency, locale)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = formatMoney(line.quota.toDouble(), currency, locale),
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExcludedReasonRow(reason: String, count: Int) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
        Text("$count", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.onErrorContainer)
    }
}
