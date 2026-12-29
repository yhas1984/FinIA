package com.gastos.feature.chatbot

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class ReceiptRow(val uuid: String, val product: Long, val shop: String, val date: String,
                      val quantity: String, val amount: String, val price: String?)

@Serializable
data class ReceiptReport(val name: String, val period: String, val total: String, val quantity: String,
                         val estimated: Boolean, val rows: List<ReceiptRow>, val previous: String?,
                         val previousPeriod: String? = null, val currency: String? = null, val amount: Double? = null) {
    fun encode(): String = PREFIX + Json.encodeToString(serializer(), this)
    companion object {
        private const val PREFIX = "local-receipts-v1/"
        fun decode(text: String?): ReceiptReport? {
            if (text == null || !text.startsWith(PREFIX)) return null
            return runCatching { Json.decodeFromString(serializer(), text.removePrefix(PREFIX)) }.getOrNull()
        }
    }
}

@Composable
internal fun ReceiptReportCard(report: ReceiptReport, open: (String, Long) -> Unit, compare: suspend (ReceiptReport) -> String) {
    val es = LocalConfiguration.current.locales[0].language == "es"
    val scope = rememberCoroutineScope()
    var comparison by remember(report) { mutableStateOf<String?>(null) }
    var loading by remember(report) { mutableStateOf(false) }
    var prices by remember(report) { mutableStateOf(false) }
    var expanded by remember(report) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("receipt_report"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(14.dp)) {
                        Icon(Icons.AutoMirrored.Outlined.ReceiptLong, null, Modifier.padding(12.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                    Column {
                        Text(report.name, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text(report.period)
                    }
                }
                Text(report.total, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                val count = report.rows.distinctBy { it.uuid }.size
                val label = if (es) { if (count == 1) "compra" else "compras" } else if (count == 1) "purchase" else "purchases"
                val suffix = if (!report.estimated) "" else if (es) " (estimación)" else " (estimate)"
                Text("$count $label · ${report.quantity}$suffix")
                report.rows.take(if (expanded) report.rows.size else 4).forEach { row ->
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth().clickable { open(row.uuid, row.product) }.heightIn(min = 52.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.AutoMirrored.Outlined.ReceiptLong, null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f)) {
                            Text(row.shop, fontWeight = FontWeight.SemiBold)
                            Text("${row.date} · ${row.quantity}", style = MaterialTheme.typography.bodySmall)
                            if (prices) Text(row.price ?: "—", color = MaterialTheme.colorScheme.primary)
                        }
                        Text(row.amount, fontWeight = FontWeight.Bold)
                        Icon(Icons.Outlined.ChevronRight, null)
                    }
                }
                if (!expanded && report.rows.size > 4) TextButton({ expanded = true }) { Text(if (es) "Ver todas" else "See all") }
                if (report.estimated) Text(if (es) "Algún tique no indica la unidad. La cantidad es estimada."
                    else "A receipt omits the unit. The quantity is estimated.", style = MaterialTheme.typography.bodySmall)
                if (report.rows.any { it.price != null }) TextButton({ prices = !prices }) {
                    Text(if (es) "Precios por comercio" else "Unit prices by store")
                }
            }
        }
        report.previous?.takeIf { report.previousPeriod != null }?.let { month ->
            comparison?.let { Text(it, Modifier.testTag("comparison_result"), fontWeight = FontWeight.SemiBold) }
            OutlinedButton(onClick = {
                loading = true
                scope.launch {
                    try {
                        comparison = compare(report)
                    } finally {
                        loading = false
                    }
                }
            }, enabled = !loading, modifier = Modifier.fillMaxWidth().testTag("compare_previous"), shape = RoundedCornerShape(14.dp)) {
                Text(if (es) "Comparar con $month" else "Compare with $month")
            }
        }
    }
}
