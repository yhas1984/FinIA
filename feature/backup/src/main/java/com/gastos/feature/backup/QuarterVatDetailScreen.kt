package com.gastos.feature.backup

import com.gastos.domain.model.DisplayRegion.text as bilingual

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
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
    manualInputs: FiscalManualInputs? = null,
    onSaveManualInputs: (FiscalManualInputs) -> Unit = {},
    showFiscalSetupNotice: Boolean = false,
    onDismissFiscalSetupNotice: () -> Unit = {},
    onNavigateBack: () -> Unit,
    onExportForAdvisor: () -> Unit,
    onReviewExpenses: () -> Unit,
    onRegisterExpense: () -> Unit,
    onOpenRegionalSettings: () -> Unit,
    onRetry: () -> Unit,
    contentWindowInsets: WindowInsets = ScaffoldDefaults.contentWindowInsets
) {
    val locale = LocalLocale.current.platformLocale
    var showOverflow by remember { mutableStateOf(false) }
    var showHowCalculated by rememberSaveable { mutableStateOf(false) }

    val periodLabel = summary?.period?.label() ?: ""
    val headerTitle = if (periodLabel.isNotBlank()) "IVA · $periodLabel" else "Detalle de IVA"

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = contentWindowInsets,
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
                            text = { Text(bilingual("Cambiar país o moneda", "Change country or currency")) },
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
        Column(Modifier.fillMaxSize().padding(padding)) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
            when {
                isLoading -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(bilingual("Calculando resumen de IVA…", "Calculating VAT…"), style = MaterialTheme.typography.bodyMedium)
                }
                summary == null -> {
                    Text(
                        text = "No pudimos calcular el IVA.",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    OutlinedButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(bilingual("Reintentar", "Retry"))
                    }
                }
                !summary.hasRegisteredDocuments -> {
                    summary.quarter?.let { quarter ->
                        QuarterSpanishCards(
                            quarter = quarter,
                            showFiscalSetupNotice = showFiscalSetupNotice,
                            onConfigure = onOpenRegionalSettings,
                            onDismissNotice = onDismissFiscalSetupNotice,
                            locale = locale
                        )
                    }
                    Text(
                        text = "Aún no hay documentos en este trimestre.",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Button(
                        onClick = onRegisterExpense,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text(bilingual("Registrar gasto", "Record expense"))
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
                                Text(bilingual("Documentos incluidos", "Included documents"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("${summary.output.documents + summary.input.documents}", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold))
                            }
                            Row(Modifier.fillMaxWidth()
                                .clickable(enabled = summary.totalExcluded > 0) { onReviewExpenses() },
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(bilingual("Incidencias", "Issues"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    if (summary.totalExcluded > 0) "${summary.totalExcluded} · Revisar" else "0",
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
                                )
                            }
                        }
                    }

                    summary.quarter?.let { quarter ->
                        QuarterSpanishCards(
                            quarter = quarter,
                            showFiscalSetupNotice = showFiscalSetupNotice,
                            onConfigure = onOpenRegionalSettings,
                            onDismissNotice = onDismissFiscalSetupNotice,
                            locale = locale
                        )
                        if (quarter.supports303 || quarter.supports130) {
                            ManualInputsCard(quarter, manualInputs, onSaveManualInputs, locale)
                        }
                    }
                    VatBlockCard(title = bilingual("Repercutido", "Output VAT"), block = summary.output, currency = summary.currency)
                    VatBlockCard(
                        title = if (summary.alignedWith303) "Soportado deducible (303)" else bilingual("Soportado", "Input VAT"),
                        block = summary.input,
                        currency = summary.currency
                    )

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
                                    Text(bilingual("Revisar", "Review"), color = MaterialTheme.colorScheme.onErrorContainer)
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
                        Text(bilingual("Exportar para gestoría", "Export for accountant"))
                    }

                    // Acordeón bilingual("Cómo se calcula", "How it works") + disclaimer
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
                                Text(bilingual("Cómo se calcula", "How it works"), style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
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
            summary?.quarter?.let { NoIncludedCard(it.notIncluded) }
        }
        Surface(Modifier.fillMaxWidth(), tonalElevation = 2.dp) {
            Text(
                "Resumen informativo. No es una autoliquidación, no sustituye a un gestor y FinAI no presenta modelos.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
    }
    }
}

@Composable
private fun QuarterSpanishCards(
    quarter: QuarterFiscalSummary,
    showFiscalSetupNotice: Boolean,
    onConfigure: () -> Unit,
    onDismissNotice: () -> Unit,
    locale: java.util.Locale
) {
    val noticeShown = showFiscalSetupNotice && quarter.setupWarning != null
    if (noticeShown) {
        FiscalSetupNoticeCard(
            quarter = quarter,
            onConfigure = onConfigure,
            onDismiss = onDismissNotice
        )
    }
    QuarterFiscalSection(quarter, locale, showConfigureButton = !noticeShown, onConfigure = onConfigure)
}

@Composable
private fun FiscalSetupNoticeCard(
    quarter: QuarterFiscalSummary,
    onConfigure: () -> Unit,
    onDismiss: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (quarter.setupConfirmed) bilingual("Tu situación fiscal no encaja en el 303/130 del MVP", "Your tax profile is outside the supported 303/130 scenarios")
                else bilingual("Confirma tu situación fiscal", "Confirm your tax profile"),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
            )
            Text(
                quarter.setupWarning.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onConfigure, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(bilingual("Configurar", "Set up"))
                }
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(bilingual("Entendido", "Got it"))
                }
            }
        }
    }
}

@Composable
private fun QuarterFiscalSection(
    quarter: QuarterFiscalSummary,
    locale: java.util.Locale,
    showConfigureButton: Boolean = false,
    onConfigure: () -> Unit = {}
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!quarter.supports303 && !quarter.supports130) {
                Text(
                    if (quarter.setupConfirmed) bilingual("Libro sin modelos", "Ledger without tax forms") else bilingual("Confirma tu situación fiscal", "Confirm your tax profile"),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                )
                Text(
                    if (quarter.setupConfirmed) bilingual("Tu situación fiscal no encaja en el 303/130 del MVP. El libro conserva tus datos y las columnas fiscales, pero no calcula modelos.", "This profile is outside the supported 303/130 scenarios. Your ledger retains the data and tax columns.")
                    else bilingual("Aún no has confirmado tu situación fiscal. El libro conserva tus datos y las columnas fiscales; el 303/130 aparecerá cuando la confirmes en Ajustes.", "Confirm your tax profile in Settings to enable supported 303/130 estimates. The ledger retains the data and tax columns."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                quarter.setupWarning?.let { warning ->
                    Text(warning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (showConfigureButton) {
                    OutlinedButton(onClick = onConfigure, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(bilingual("Configurar", "Set up"))
                    }
                }
            } else if (quarter.setupWarning != null) {
                Text(quarter.setupWarning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (quarter.supports303) {
                Text(bilingual("303 estimado · parámetros ${quarter.period.year}", "Estimated form 303 · ${quarter.period.year}"), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                QuarterFiscalRow("Total devengado (27)", quarter.v303.outputQuota, locale)
                QuarterFiscalRow("Total a deducir (45)", quarter.v303.inputTotal, locale)
                QuarterFiscalRow("Resultado del régimen general (46)", quarter.v303.result46, locale)
                QuarterFiscalRow("Compensación pendiente (110)", quarter.v303.compensation110, locale)
                QuarterFiscalRow("Compensación aplicada (78)", quarter.v303.applied78, locale)
                QuarterFiscalRow("Pendiente para después (87)", quarter.v303.pending87, locale)
                QuarterFiscalRow("Resultado (69)", quarter.v303.result69, locale)
                QuarterFiscalRow("Resultado final (71)", quarter.v303.result71, locale, emphasized = true)
                Text("Exenta art. 20 ${formatMoney(quarter.v303.exemptBase.toDouble(), "EUR", locale)} · No sujeta ${formatMoney(quarter.v303.outOfScopeBase.toDouble(), "EUR", locale)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
            }
            if (quarter.supports130) {
                Text(bilingual("130 estimado · acumulado", "Estimated form 130 · year to date"), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                QuarterFiscalRow("01 Ingresos", quarter.v130.income01, locale)
                QuarterFiscalRow("02 Gastos", quarter.v130.expenses02, locale)
                QuarterFiscalRow("03 Rendimiento", quarter.v130.net03, locale)
                QuarterFiscalRow("04 (${quarter.v130.ratePercent.stripTrailingZeros().toPlainString()} %)", quarter.v130.rate04, locale)
                QuarterFiscalRow("05 Pagos previos", quarter.v130.previous05, locale)
                QuarterFiscalRow("06 Retenciones", quarter.v130.withholdings06, locale)
                QuarterFiscalRow("07 Resultado previo", quarter.v130.result07, locale)
                QuarterFiscalRow("12", quarter.v130.box12, locale)
                QuarterFiscalRow("13 Minoración año anterior", quarter.v130.minoracion13, locale)
                QuarterFiscalRow("14", quarter.v130.box14, locale)
                QuarterFiscalRow("15 Negativos anteriores", quarter.v130.previousNegatives15, locale)
                QuarterFiscalRow("16 Vivienda habitual", quarter.v130.box16, locale)
                QuarterFiscalRow("17", quarter.v130.box17, locale)
                QuarterFiscalRow("18 Complementaria", quarter.v130.box18, locale)
                QuarterFiscalRow("19 Resultado final", quarter.v130.result19, locale, emphasized = true)
            }
            if (quarter.supports303 || quarter.supports130) {
                quarter.parametersNote?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun NoIncludedCard(items: List<String>) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(bilingual("No incluye", "Excludes"), style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
            items.forEach { item ->
                Text("· $item", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun QuarterFiscalRow(label: String, value: java.math.BigDecimal, locale: java.util.Locale, emphasized: Boolean = false) {
    val stacked = LocalDensity.current.fontScale > 1.3f
    val valueStyle = if (emphasized) MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold)
    else MaterialTheme.typography.bodySmall
    if (stacked) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth())
            Text(formatMoney(value.toDouble(), "EUR", locale), style = valueStyle,
                maxLines = 1, softWrap = false, textAlign = TextAlign.End)
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).padding(end = 8.dp))
            Text(formatMoney(value.toDouble(), "EUR", locale), style = valueStyle,
                maxLines = 1, softWrap = false, textAlign = TextAlign.End)
        }
    }
}

@Composable
private fun ManualInputsCard(
    quarter: QuarterFiscalSummary,
    manual: FiscalManualInputs?,
    onSave: (FiscalManualInputs) -> Unit,
    locale: java.util.Locale
) {
    var amortizations by remember(quarter.period.year, quarter.period.quarter, manual) {
        mutableStateOf((manual?.amortizations ?: java.math.BigDecimal.ZERO).toPlainString())
    }
    var previous by remember(quarter.period.year, quarter.period.quarter, manual) {
        mutableStateOf(manual?.previous130Payments?.toPlainString().orEmpty())
    }
    var compensation by remember(quarter.period.year, quarter.period.quarter, manual) {
        mutableStateOf((manual?.vatCompensation ?: java.math.BigDecimal.ZERO).toPlainString())
    }
    var priorNegatives by remember(quarter.period.year, quarter.period.quarter, manual) {
        mutableStateOf((manual?.prior130NegativeBalance ?: java.math.BigDecimal.ZERO).toPlainString())
    }
    fun parse(value: String): java.math.BigDecimal? =
        value.trim().replace(',', '.').toBigDecimalOrNull()?.takeIf { it.signum() >= 0 }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(bilingual("Datos manuales del trimestre", "Manual quarterly entries"), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
            Text(bilingual("Se guardan en la app por año y trimestre; no se escriben en celdas del libro.", "Stored in the app by year and quarter. Spreadsheet cells are left unchanged."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            buildList<Pair<String, Pair<String, (String) -> Unit>>> {
                if (quarter.supports130) {
                    add("Amortizaciones acumuladas del ejercicio" to (amortizations to { value: String -> amortizations = value }))
                    if ((quarter.period.quarter ?: 1) > 1) {
                        add("Pagos 130 previos (05) · vacío = automático" to (previous to { value: String -> previous = value }))
                        add("Negativos 130 anteriores (15)" to (priorNegatives to { value: String -> priorNegatives = value }))
                    }
                }
                if (quarter.supports303) add("Compensación 303 (110)" to (compensation to { value: String -> compensation = value }))
            }.forEach { (label, pair) ->
                OutlinedTextField(
                    value = pair.first,
                    onValueChange = pair.second,
                    label = { Text(label) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Button(
                onClick = {
                    val amort = parse(amortizations) ?: return@Button
                    val prev = previous.trim().let { text ->
                        if (text.isEmpty()) null else parse(text) ?: return@Button
                    }
                    val comp = parse(compensation) ?: return@Button
                    val negatives = parse(priorNegatives) ?: return@Button
                    onSave(FiscalManualInputs(quarter.period.year, quarter.period.quarter ?: 1,
                        amortizations = amort,
                        previous130Payments = prev, vatCompensation = comp,
                        prior130NegativeBalance = negatives))
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text(bilingual("Guardar datos manuales", "Save entries")) }
        }
    }
}

@Composable
private fun VatBlockCard(title: String, block: VatBlock, currency: String) {
    val locale = LocalLocale.current.platformLocale
    val stacked = LocalDensity.current.fontScale > 1.3f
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
            if (stacked) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                    Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.fillMaxWidth())
                    Text(
                        text = formatMoney(block.quota.toDouble(), currency, locale),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                        maxLines = 1, softWrap = false, textAlign = TextAlign.End
                    )
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.weight(1f).padding(end = 8.dp))
                    Text(
                        text = formatMoney(block.quota.toDouble(), currency, locale),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                        maxLines = 1, softWrap = false, textAlign = TextAlign.End
                    )
                }
            }
            if (block.lines.isEmpty()) {
                Text(bilingual("Sin cuotas registradas", "No tax amounts recorded"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                block.lines.forEach { line ->
                    val label = "IVA ${FiscalSummaryText.rate(line.rate)} · Base ${formatMoney(line.base.toDouble(), currency, locale)}"
                    val amount = formatMoney(line.quota.toDouble(), currency, locale)
                    if (stacked) {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                            Text(label, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.fillMaxWidth())
                            Text(amount, style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                maxLines = 1, softWrap = false, textAlign = TextAlign.End)
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f).padding(end = 8.dp))
                            Text(amount, style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                maxLines = 1, softWrap = false, textAlign = TextAlign.End)
                        }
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
