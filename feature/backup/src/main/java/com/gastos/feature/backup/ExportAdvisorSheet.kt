package com.gastos.feature.backup

import com.gastos.domain.model.DisplayRegion.text as bilingual

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

enum class AdvisorExportDocument {
    VAT_SUMMARY,
    EXPENSE_LEDGER
}

/**
 * S07 · Exportar para gestoría (ModalBottomSheet).
 * Defaults: Resumen de IVA + PDF.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportAdvisorSheet(
    summary: FiscalSummary?,
    isPro: Boolean,
    isFiscalLoading: Boolean = false,
    isExporting: Boolean,
    errorMessage: String?,
    onExportSummaryPdf: () -> Unit,
    onExportSummaryCsv: () -> Unit,
    onExportLedgerCsv: () -> Unit,
    onOpenPro: () -> Unit,
    onReviewExcluded: () -> Unit,
    onRegisterExpense: () -> Unit,
    onShareOtherReport: () -> Unit,
    onRetryFiscal: () -> Unit = {},
    onCancelExport: () -> Unit,
    onDismiss: () -> Unit
) {
    var selectedDoc by rememberSaveable { mutableStateOf(AdvisorExportDocument.VAT_SUMMARY) }
    var selectedFormat by rememberSaveable { mutableStateOf(ReportFormat.PDF) }

    val totalDocs = (summary?.output?.documents ?: 0) + (summary?.input?.documents ?: 0)
    val excludedCount = summary?.totalExcluded ?: 0
    val isEmpty = summary == null || (totalDocs == 0 && excludedCount == 0)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = bilingual("Exportar para gestoría", "Export for accountant"),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
            )
            if (summary != null) {
                Text(
                    text = formatExportSummarySubtitle(summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (isFiscalLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = "Calculando resumen del trimestre…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (summary == null) {
                Text(
                    text = "No pudimos calcular el trimestre.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
                OutlinedButton(
                    onClick = onRetryFiscal,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text(bilingual("Reintentar", "Retry")) }
            } else if (isEmpty) {
                Text(
                    text = "No hay documentos en este trimestre.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = { onDismiss(); onRegisterExpense() },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text(bilingual("Registrar gasto", "Record expense"))
                }
            } else {
                // Documento (2 tarjetas con heightIn(min = 72.dp))
                ExportDocOptionCard(
                    title = bilingual("Resumen de IVA", "VAT summary"),
                    subtitle = bilingual("Mismo cálculo que la tarjeta", "Same calculation as the overview"),
                    badge = bilingual("PDF gratis; CSV con Pro", "Free PDF · CSV with Pro"),
                    selected = selectedDoc == AdvisorExportDocument.VAT_SUMMARY,
                    onClick = { selectedDoc = AdvisorExportDocument.VAT_SUMMARY }
                )
                ExportDocOptionCard(
                    title = bilingual("Libro de facturas recibidas", "Purchase invoice ledger"),
                    subtitle = bilingual("Solo gastos de actividad · CSV con Pro", "Business expenses only · CSV with Pro"),
                    badge = bilingual("Los excluidos se listan aparte y no suman", "Excluded documents are listed separately"),
                    selected = selectedDoc == AdvisorExportDocument.EXPENSE_LEDGER,
                    onClick = { selectedDoc = AdvisorExportDocument.EXPENSE_LEDGER }
                )

                // Formato
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.RadioButton) { selectedFormat = ReportFormat.PDF },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = selectedFormat == ReportFormat.PDF, onClick = null)
                        Spacer(Modifier.width(6.dp))
                        Text("PDF", style = MaterialTheme.typography.titleSmall)
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.RadioButton) { selectedFormat = ReportFormat.CSV },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = selectedFormat == ReportFormat.CSV, onClick = null)
                        Spacer(Modifier.width(6.dp))
                        Text("CSV", style = MaterialTheme.typography.titleSmall)
                        if (!isPro) {
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.Default.Lock, contentDescription = "Pro", modifier = Modifier.size(16.dp))
                        }
                    }
                }

                if (excludedCount > 0) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                            Text(
                                text = if (excludedCount == 1) {
                                    "1 documento no entra en el cálculo."
                                } else {
                                    "$excludedCount documentos no entran en el cálculo."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { onDismiss(); onReviewExcluded() },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(bilingual("Revisar", "Review"), color = MaterialTheme.colorScheme.onErrorContainer)
                            }
                        }
                    }
                }

                Text(
                    text = "El PDF es un resumen informativo, no una factura ni una autoliquidación.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                errorMessage?.let {
                    Text(
                        text = "No pudimos crear el archivo.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                if (isExporting) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    OutlinedButton(
                        onClick = onCancelExport,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text(bilingual("Cancelar", "Cancel")) }
                } else {
                    val isLedgerPdf = selectedDoc == AdvisorExportDocument.EXPENSE_LEDGER && selectedFormat == ReportFormat.PDF
                    val needsPro = selectedFormat == ReportFormat.CSV && !isPro
                    val ctaLabel = when {
                        isLedgerPdf -> "El libro solo está disponible en CSV."
                        needsPro -> bilingual("CSV · con Pro", "CSV · Pro")
                        selectedDoc == AdvisorExportDocument.VAT_SUMMARY && selectedFormat == ReportFormat.PDF -> bilingual("Exportar PDF", "Export PDF")
                        selectedDoc == AdvisorExportDocument.VAT_SUMMARY && selectedFormat == ReportFormat.CSV -> bilingual("Exportar CSV", "Export CSV")
                        else -> bilingual("Exportar libro CSV", "Export CSV ledger")
                    }

                    Button(
                        onClick = {
                            when {
                                needsPro -> { onDismiss(); onOpenPro() }
                                selectedDoc == AdvisorExportDocument.VAT_SUMMARY && selectedFormat == ReportFormat.PDF -> {
                                    onDismiss(); onExportSummaryPdf()
                                }
                                selectedDoc == AdvisorExportDocument.VAT_SUMMARY && selectedFormat == ReportFormat.CSV -> {
                                    onDismiss(); onExportSummaryCsv()
                                }
                                else -> {
                                    onDismiss(); onExportLedgerCsv()
                                }
                            }
                        },
                        enabled = !isLedgerPdf,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(ctaLabel)
                    }

                    if (needsPro) {
                        Text(
                            text = "El PDF sigue gratis.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            TextButton(
                onClick = { onDismiss(); onShareOtherReport() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Text(bilingual("Compartir otro informe", "Share another report"))
            }
        }
    }
}

internal fun formatExportSummarySubtitle(summary: FiscalSummary): String {
    val included = summary.output.documents + summary.input.documents
    val excluded = summary.totalExcluded
    val total = included + excluded
    val totalLabel = if (total == 1) "1 documento" else "$total documentos"
    val includedLabel = if (included == 1) "1 incluido" else "$included incluidos"
    val excludedLabel = if (excluded == 1) "1 excluido" else "$excluded excluidos"
    return if (excluded > 0) {
        "${summary.period.label()} · $totalLabel ($includedLabel · $excludedLabel)"
    } else {
        "${summary.period.label()} · $totalLabel"
    }
}

@Composable
private fun ExportDocOptionCard(
    title: String,
    subtitle: String,
    badge: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clickable(role = Role.RadioButton, onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            RadioButton(selected = selected, onClick = null)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(badge, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
