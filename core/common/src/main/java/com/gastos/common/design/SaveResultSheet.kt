package com.gastos.common.design

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gastos.domain.model.formatMoney

sealed interface FirstSaveEvent {
    data class FirstExpense(
        val invoiceId: Long = 0L,
        val provider: String,
        val total: Double,
        val currency: String,
        val vatPercent: Double?,
        val dateMillis: Long
    ) : FirstSaveEvent

    data class FirstIncome(
        val concept: String,
        val amount: Double,
        val currency: String,
        val irpfPercent: Double
    ) : FirstSaveEvent
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaveResultSheet(
    event: FirstSaveEvent,
    isAutonomo: Boolean = true,
    onExportForAdvisor: (Long) -> Unit,
    onAddVat: (Long) -> Unit,
    onViewSummary: () -> Unit,
    onContinueRegistering: () -> Unit,
    onDismiss: () -> Unit
) {
    val locale = LocalLocale.current.platformLocale
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (event) {
                is FirstSaveEvent.FirstExpense -> {
                    val hasVat = event.vatPercent != null && event.vatPercent > 0.0
                    val vatText = if (event.vatPercent != null) "IVA ${event.vatPercent.toInt()} %" else "Sin IVA"
                    Text(
                        text = "Primer gasto guardado",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                    )
                    Text(
                        text = if (isAutonomo) {
                            "${event.provider.ifBlank { "Sin proveedor" }} · ${formatMoney(event.total, event.currency, locale)} · $vatText"
                        } else {
                            "${event.provider.ifBlank { "Sin proveedor" }} · ${formatMoney(event.total, event.currency, locale)}"
                        },
                        style = MaterialTheme.typography.titleMedium
                    )
                    Button(
                        onClick = {
                            onDismiss()
                            when {
                                !isAutonomo -> onViewSummary()
                                hasVat -> onExportForAdvisor(event.dateMillis)
                                else -> onAddVat(event.invoiceId)
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text(
                            when {
                                !isAutonomo -> "Ver mi resumen"
                                hasVat -> "Exportar para gestoría"
                                else -> "Añadir IVA"
                            }
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onContinueRegistering()
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text("Seguir registrando")
                    }
                    Text(
                        text = if (isAutonomo) {
                            "Tu resumen está en este móvil. Puedes exportarlo cuando quieras."
                        } else {
                            "Tu resumen está guardado en este móvil."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                is FirstSaveEvent.FirstIncome -> {
                    val irpfText = if (event.irpfPercent > 0.0) "IRPF ${event.irpfPercent.toInt()} %" else "Sin retención"
                    Text(
                        text = "Primer ingreso guardado",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                    )
                    Text(
                        text = if (isAutonomo) {
                            "${event.concept} · ${formatMoney(event.amount, event.currency, locale)} · $irpfText"
                        } else {
                            "${event.concept} · ${formatMoney(event.amount, event.currency, locale)}"
                        },
                        style = MaterialTheme.typography.titleMedium
                    )
                    Button(
                        onClick = {
                            onDismiss()
                            onViewSummary()
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text("Ver mi resumen")
                    }
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onContinueRegistering()
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text("Seguir registrando")
                    }
                }
            }
        }
    }
}
