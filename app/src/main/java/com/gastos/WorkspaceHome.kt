package com.gastos

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gastos.domain.model.*
import com.gastos.feature.dashboard.*
import com.gastos.feature.dashboard.ReviewIssue
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private val Teal = Color(0xFF00676D)
private val Corners = RoundedCornerShape(16.dp)
private val homePadding = PaddingValues(start = 14.dp, end = 14.dp, top = 18.dp, bottom = 14.dp)
@Composable
private fun Modifier.homeContent() = fillMaxSize().windowInsetsPadding(
        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    )

@Composable
internal fun Brand() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Image(painterResource(R.drawable.finai_badge), null, Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)))
        Text("FinAI", fontWeight = FontWeight.ExtraBold, fontSize = 26.sp)
    }
}

@Composable
private fun WorkspaceHeader(work: Boolean, currency: String, onSpace: () -> Unit, businessLabel: String? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Brand()
        Spacer(Modifier.width(8.dp))
        FilledTonalButton(onSpace, Modifier.testTag("space_picker"),
            colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onSurface),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
            if (businessLabel != null) {
                Text(businessLabel, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(" · $currency", maxLines = 1)
            } else Text(if (work) words("Autónomo · ES", "Self-employed · ES") else "Personal · $currency")
            Icon(Icons.Outlined.ExpandMore, null, Modifier.size(20.dp))
        }
    }
}

@Composable
private fun Panel(work: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val colors = if (work) listOf(Color(0xFF00848B), Color(0xFF003840))
        else listOf(Color(0xFF8843ED), Color(0xFF47139A))
    Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(colors), Corners)) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            repeat(7) { i ->
                val x = w * (.91f + i * .032f)
                val path = Path().apply {
                    moveTo(x, 0f)
                    cubicTo(x, h * .31f, x - .24f * w, h * .17f, x - .24f * w, h * .61f)
                }
                drawPath(path, Brush.verticalGradient(listOf(Color.White.copy(alpha = .32f), Color.Transparent), endY = h * .62f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
            }
        }
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 13.dp), content = content)
        }
    }
}

@Composable
private fun Figure(label: String, big: Boolean = false, ink: Color = Color.White) {
    Text(label, color = ink, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.fillMaxWidth(),
        autoSize = TextAutoSize.StepBased(11.sp, if (big) 42.sp else 21.sp))
}

@Composable
private fun BalancePanel(work: Boolean, period: String, income: Double?, spent: Double?, currency: String) {
    fun amount(value: Double?) = value?.let { formatMoney(it, currency) } ?: "—"
    Panel(work) {
        Text(if (work) words("Resultado del trimestre", "Quarterly balance") else words("Balance del mes", "Monthly balance"),
            fontWeight = FontWeight.Bold, fontSize = 19.sp)
        Text(period)
        Spacer(Modifier.height(9.dp))
        Figure(amount(if (income != null && spent != null) income - spent else null), true)
        HorizontalDivider(Modifier.padding(vertical = 9.dp), color = Color.White.copy(.55f))
        Row(Modifier.height(IntrinsicSize.Min)) {
            Column(Modifier.weight(1f)) {
                Text(words("Ingresos", "Income"), fontSize = 14.sp)
                Figure(amount(income), ink = Color(0xFFAEFF9B))
            }
            VerticalDivider(color = Color.White.copy(.55f))
            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                Text(words("Gastos", "Expenses"), fontSize = 14.sp)
                Figure(amount(spent))
            }
        }
        if (spent == null || income == null) Text(words("Faltan tipos de cambio", "Missing exchange rates"))
    }
}

@Composable
private fun RowScope.ActionTile(icon: ImageVector, label: String, description: String, onClick: () -> Unit) {
    Surface(onClick = onClick, modifier = Modifier.weight(1f).semantics { contentDescription = description },
        shape = Corners, color = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.padding(vertical = 11.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, Modifier.size(33.dp), tint = MaterialTheme.colorScheme.primary)
            Text(label, modifier = Modifier.padding(top = 5.dp), fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun RowItem(icon: ImageVector, name: String, value: String = "", note: String? = null,
                    ink: Color = Teal, positive: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 7.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.background(ink.copy(.13f).compositeOver(Color.White), RoundedCornerShape(12.dp)).size(38.dp),
            contentAlignment = Alignment.Center) { Icon(icon, null, tint = ink) }
        Column(Modifier.weight(1f)) {
            Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall)
        }
        if (value.isNotEmpty()) Text(value, fontWeight = FontWeight.SemiBold,
            color = if (positive) MaterialTheme.colorScheme.secondary else LocalContentColor.current)
        else Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null)
    }
}

@Composable
private fun ProgressCard(title: String, count: String, progress: Float, status: String, work: Boolean, click: () -> Unit) {
    OutlinedCard(onClick = click, shape = Corners, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 15.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row {
                Text(title, Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(count)
            }
            LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(13.dp),
                trackColor = MaterialTheme.colorScheme.primaryContainer,
                color = if (work) Color(0xFF008289) else MaterialTheme.colorScheme.primary, drawStopIndicator = {})
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(status, Modifier.weight(1f))
                if (work) Text(words("Revisar", "Review"), fontWeight = FontWeight.Bold)
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun Budget(spent: Double?, currency: String, limit: Double?, save: (Double?) -> Unit) {
    var edit by remember { mutableStateOf(false) }
    val left = if (spent != null && limit != null) limit.toBigDecimal() - spent.toBigDecimal() else null
    val status = when {
        limit == null -> words("Definir presupuesto", "Set a budget")
        left == null -> words("Faltan tipos de cambio", "Missing exchange rates")
        else -> (if (left.signum() < 0) words("Exceso de ", "Over by ") else words("Quedan ", "Remaining ")) +
            formatMoney(left.abs().toDouble(), currency)
    }
    ProgressCard(words("Presupuesto del mes", "Monthly budget"), "",
        if (limit != null && spent != null) (spent / limit).toFloat() else 0f, status, false) { edit = true }
    if (edit) {
        var input by remember { mutableStateOf(limit?.toString().orEmpty()) }
        val value = input.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
        AlertDialog(onDismissRequest = { edit = false },
            title = { Text(words("Presupuesto mensual", "Monthly budget")) },
            text = { OutlinedTextField(input, { input = it }, singleLine = true, label = { Text(currency) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)) },
            confirmButton = { Button({ save(value); edit = false }, enabled = value != null) { Text(words("Guardar", "Save")) } },
            dismissButton = {
                if (limit != null) TextButton({ save(null); edit = false }) { Text(words("Quitar límite", "Remove limit")) }
                TextButton({ edit = false }) { Text(words("Cancelar", "Cancel")) }
            })
    }
}

@Composable
internal fun WorkspaceHome(
    state: DashboardUiState, quarter: QuarterOverview?, period: String, currency: String,
    budget: Double?, businessLabel: String?, onBudget: (Double?) -> Unit, onSpace: () -> Unit,
    onAdd: () -> Unit, onScan: () -> Unit, onAsk: () -> Unit, onAll: () -> Unit,
    onOpen: (MovementReference) -> Unit, onReview: () -> Unit, onAutomation: () -> Unit, promo: @Composable () -> Unit
) {
    val work = quarter != null
    val locale = LocalConfiguration.current.locales[0]
    val month = java.time.YearMonth.of(state.selectedMonth.year, state.selectedMonth.month)
        .format(DateTimeFormatter.ofPattern("MMMM yyyy", locale)).replaceFirstChar { it.uppercase(locale) }
    val spent = if (work) quarter.expenses else state.conversions["totalGastosMes"]?.takeUnless { it.isPartial }?.amount
    val income = if (work) quarter.income else state.conversions["totalIngresosMes"]?.takeUnless { it.isPartial }?.amount
    LazyColumn(Modifier.homeContent().testTag("dashboard_list"), contentPadding = homePadding) {
        item { WorkspaceHeader(work, currency, onSpace, businessLabel); Spacer(Modifier.height(14.dp)) }
        // Do not flash a hidden balance before DataStore delivers the saved layout.
        val cards = if (state.widgetOrder.isEmpty()) emptyList()
            else workspaceCards(state.widgetOrder, work).filterNot(state.hiddenWidgets::contains)
        fun androidx.compose.foundation.lazy.LazyListScope.actions() {
            item {
                Row(Modifier.fillMaxWidth().padding(vertical = 15.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    ActionTile(Icons.Outlined.Add, words("Añadir", "Add"), stringResource(R.string.add_movement_title), onAdd)
                    ActionTile(Icons.Outlined.CropFree, words("Escanear", "Scan"), words("Escanear tique", "Scan receipt"), onScan)
                    ActionTile(Icons.Outlined.ChatBubbleOutline, words("Preguntar", "Ask"), stringResource(R.string.open_ai_assistant), onAsk)
                }
            }
        }
        // Keep primary commands visible even if every optional card is hidden.
        if (cards.firstOrNull() != "balance") actions()
        cards.forEachIndexed { index, id ->
            when (id) {
                "balance" -> {
                    item {
                        if (state.isLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else BalancePanel(work, if (work) period else month, income, spent, currency)
                    }
                    if (index == 0) actions()
                }
                "monthly_limits" -> {
                    item { Spacer(Modifier.height(8.dp)) }
                    item {
                        if (quarter == null) Budget(spent, currency, budget, onBudget)
                        else ProgressCard(words("Facturas revisadas", "Invoices reviewed"), quarter.countLabel(),
                            quarter.fraction(), "${quarter.pending.size} " + words("pendientes", "pending") +
                                " · ${quarter.excluded.size} " + words("fuera del cálculo", "excluded"), true, onReview)
                    }
                }
                "recent" -> {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                            Text(if (work) words("Actividad profesional", "Business activity") else words("Últimos movimientos", "Recent transactions"),
                                fontWeight = FontWeight.Bold, fontSize = 19.sp, modifier = Modifier.weight(1f))
                            TextButton(onAll) { Text(words("Ver todos", "See all")) }
                        }
                    }
                    if (state.recentMovements.isEmpty()) item {
                        Text(words("Añade tu primer movimiento o escanea un tique.", "Add your first transaction or scan a receipt."))
                    }
                    items(state.recentMovements) { row ->
                        val (icon, tint) = when {
                            !row.isExpense -> Icons.AutoMirrored.Outlined.ArrowForward to Color(0xFF117732)
                            work -> Icons.Outlined.Description to Teal
                            row.descripcion.contains("caf", true) -> Icons.Outlined.LocalCafe to Color(0xFF994800)
                            else -> Icons.Outlined.ShoppingBasket to Color(0xFFBC2153)
                        }
                        val net = if (row.isExpense) -row.monto else row.monto
                        RowItem(icon, row.descripcion, (if (net < 0) "−" else "+") + formatMoney(abs(net), row.originalCurrency ?: currency),
                            ink = tint, positive = net > 0) { row.reference?.let(onOpen) }
                        HorizontalDivider()
                    }
                }
                "recurring" -> {
                    if (!work && state.recurring.isNotEmpty()) {
                        item { Section(words("Posibles gastos recurrentes", "Possible recurring payments")) }
                        items(state.recurring) { row ->
                            RowItem(Icons.Outlined.Autorenew, row.proveedor, formatMoney(row.total, row.moneda),
                                words("Tres meses seguidos", "Three consecutive months")) { onOpen(row.movementReference()) }
                        }
                    }
                }
            }
        }
        item { promo() }
        item { TextButton(onAutomation) { Text(words("Categorías y límites", "Categories and limits")) } }
    }
}

@Composable
private fun Section(title: String) {
    Text(title, Modifier.padding(vertical = 12.dp), fontSize = 19.sp, fontWeight = FontWeight.Bold)
}
private fun QuarterOverview.fraction() = (reviewed).toFloat() / documents.coerceAtLeast(1)
@Composable private fun QuarterOverview.countLabel() =
    "${reviewed} " + words("de", "of") + " $documents"

@Composable
internal fun QuarterClose(
    data: QuarterOverview, period: String, currency: String, onSpace: () -> Unit, onPeriod: () -> Unit,
    onOpen: (MovementReference) -> Unit, onExport: () -> Unit, onLedger: (Boolean) -> Unit, onTax: () -> Unit
) {
    LazyColumn(Modifier.homeContent().testTag("quarter_close"), contentPadding = homePadding) {
        item {
            WorkspaceHeader(true, currency, onSpace)
            Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(words("Cierre trimestral", "Quarterly review"), fontWeight = FontWeight.Bold, fontSize = 22.sp,
                    modifier = Modifier.weight(1f))
                OutlinedButton(onPeriod) { Text(period); Icon(Icons.Outlined.ExpandMore, null) }
            }
            Panel(true) {
                Figure(data.countLabel(), true)
                Text(words("Facturas revisadas", "Invoices reviewed"))
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(progress = { data.fraction() }, modifier = Modifier.fillMaxWidth().height(14.dp),
                    color = Color(0xFF8CFFD0), trackColor = Color.White.copy(.24f), drawStopIndicator = {})
            }
            Text(words("Balance de actividad con importes brutos. Solo se incluyen documentos en euros en la estimación fiscal.",
                "Business balance at gross amounts. Only euro documents enter the tax estimate."))
            if (data.excluded.isNotEmpty()) Section(words("Fuera de la estimación", "Outside the estimate"))
        }
        items(data.excluded) { row ->
            RowItem(Icons.AutoMirrored.Outlined.ReceiptLong, row.name,
                note = words("Moneda distinta de EUR", "Non-euro currency")) { onOpen(row.reference) }
        }
        item {
            Section(words("Pendientes de revisión", "Needs review"))
            if (data.pending.isEmpty()) Text(words("Sin documentos pendientes", "No documents pending"))
        }
        items(data.pending) { row ->
            val reason = when (row.issue) {
                ReviewIssue.RECEIPT -> words("Falta justificante", "Missing receipt")
                ReviewIssue.AMOUNT -> words("Comprobar importe", "Check amount")
                ReviewIssue.SCOPE -> words("Confirmar uso profesional", "Confirm business use")
                ReviewIssue.TAX -> words("Revisar impuestos", "Review tax details")
                ReviewIssue.FOREIGN -> words("Moneda distinta de EUR", "Non-euro currency")
                ReviewIssue.RATE -> words("Falta tipo de cambio", "Missing exchange rate")
            }
            RowItem(Icons.AutoMirrored.Outlined.ReceiptLong, row.name, note = reason, ink = Color(0xFF955000)) { onOpen(row.reference) }
            HorizontalDivider()
        }
        item {
            Section(words("Para la gestoría", "For your accountant"))
            OutlinedCard(shape = Corners) {
                RowItem(Icons.Outlined.TableChart, words("Libro de gastos", "Expense ledger"), note = "CSV · Pro", onClick = { onLedger(false) })
                HorizontalDivider()
                RowItem(Icons.Outlined.TableChart, words("Libro de ingresos", "Income ledger"), note = "CSV · Pro", onClick = { onLedger(true) })
            }
            Spacer(Modifier.height(16.dp))
            Button({ data.pending.firstOrNull()?.let { onOpen(it.reference) } ?: onExport() },
                Modifier.fillMaxWidth(), shape = Corners, colors = ButtonDefaults.buttonColors(containerColor = Teal)) {
                Text(if (data.pending.isEmpty()) words("Exportar", "Export") else words("Revisar pendientes", "Review pending"))
            }
            TextButton(onTax) { Text(words("Estimaciones orientativas de IVA e IRPF", "Indicative VAT and income tax estimates")) }
        }
    }
}

internal fun workspaceCards(order: List<String>, work: Boolean): List<String> {
    val defaults = listOf("balance", "monthly_limits", "recent") + if (work) emptyList() else listOf("recurring")
    return (order.filter(defaults::contains) + defaults).distinct()
}

@Composable
internal fun WorkspaceEditor(state: DashboardUiState, work: Boolean, model: DashboardViewModel, close: () -> Unit) {
    val cards = workspaceCards(state.widgetOrder, work)
    val titles = mapOf(
        "balance" to if (work) words("Resultado del trimestre", "Quarterly balance") else words("Balance del mes", "Monthly balance"),
        "monthly_limits" to if (work) words("Facturas revisadas", "Invoices reviewed") else words("Presupuesto del mes", "Monthly budget"),
        "recent" to if (work) words("Actividad profesional", "Business activity") else words("Últimos movimientos", "Recent transactions"),
        "recurring" to words("Posibles gastos recurrentes", "Possible recurring payments")
    )
    LazyColumn(Modifier.homeContent(), contentPadding = homePadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(com.gastos.common.R.string.essential_personalize), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge)
                TextButton(close) { Text(stringResource(com.gastos.feature.dashboard.R.string.done)) }
            }
        }
        items(cards, key = { it }) { id ->
            val position = cards.indexOf(id)
            val title = titles.getValue(id)
            val shown = id !in state.hiddenWidgets
            fun move(to: Int) = model.orderWorkspaceCards(cards.toMutableList().apply { removeAt(position); add(to, id) })
            OutlinedCard(Modifier.fillMaxWidth(), shape = Corners) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f))
                    Switch(shown, { if (it) model.restoreWidget(id) else model.hideWidget(id) },
                        Modifier.testTag("show_$id").semantics { contentDescription = title })
                }
                Row(Modifier.padding(horizontal = 6.dp)) {
                    TextButton({ move(position - 1) }, enabled = position > 0) { Text(words("Subir", "Move up")) }
                    TextButton({ move(position + 1) }, enabled = position < cards.lastIndex) { Text(words("Bajar", "Move down")) }
                }
            }
        }
        item { TextButton({ model.resetLayout() }) { Text(words("Restablecer diseño", "Reset layout")) } }
    }
}
