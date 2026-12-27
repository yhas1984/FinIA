package com.gastos.ui.welcome

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gastos.domain.attribution.FinKitCampaign

data class WelcomeCampaignCopy(
    val title: String,
    val subtitle: String,
    val contextLabel: String
)

fun welcomeCopyFor(campaign: FinKitCampaign?, isAutonomo: Boolean = true): WelcomeCampaignCopy {
    // Particular no debe ver promesas fiscales aunque llegue por una campaña de IVA/IRPF.
    if (!isAutonomo) {
        return WelcomeCampaignCopy(
            title = "Tus gastos e ingresos, en orden.",
            subtitle = "Registro sin conexión: apunta en segundos, mira tu balance y decide con calma.",
            contextLabel = "Registro offline"
        )
    }
    return when (campaign) {
    FinKitCampaign.IVA -> WelcomeCampaignCopy(
        title = "Tu IVA, cuadrado antes de que llegue el trimestre.",
        subtitle = "Registra base y cuota de cada factura. FinAI te enseña el total y tú decides qué llevar a tu gestoría.",
        contextLabel = "Contexto: IVA trimestral"
    )
    FinKitCampaign.CUOTA_AUTONOMOS -> WelcomeCampaignCopy(
        title = "Calculaste tu cuota. Ahora ordena los gastos que la justifican.",
        subtitle = "Anota lo que pagas y mira tu rendimiento neto sin depender de una hoja de cálculo.",
        contextLabel = "Contexto: Cuota de autónomos"
    )
    FinKitCampaign.CUANTO_ME_QUEDA -> WelcomeCampaignCopy(
        title = "El cálculo no termina en la calculadora.",
        subtitle = "Guarda ingresos y gastos para que sepas qué te queda de verdad cada mes.",
        contextLabel = "Contexto: Rendimiento neto"
    )
    FinKitCampaign.IRPF_AUTONOMOS, FinKitCampaign.IRPF -> WelcomeCampaignCopy(
        title = "Tus retenciones y gastos, listos para el 130.",
        subtitle = "Registra la retención de cada factura y revisa tu trimestre sin sorpresas.",
        contextLabel = "Contexto: Retenciones IRPF"
    )
    else -> WelcomeCampaignCopy(
        title = "Gastos, IVA e IRPF en tu móvil.",
        subtitle = "Registro sin conexión: apunta en segundos y exporta cuando lo necesites.",
        contextLabel = "Registro offline"
    )
    }
}

/**
 * Beneficios de la bienvenida por modo. Particular no anuncia IVA, IRPF ni NIF.
 */
fun welcomeBenefitsFor(isAutonomo: Boolean): List<String> = if (isAutonomo) {
    listOf(
        "Registro manual 100 % offline, sin cuotas obligatorias.",
        "IVA e IRPF cuando los añadas.",
        "PDF gratis; CSV, libro con NIF en Sheets y Drive con Pro o IA Incluida."
    )
} else {
    listOf(
        "Registro manual 100 % offline, sin cuotas obligatorias.",
        "Calendario, balance y estadísticas de tu mes.",
        "Tus datos se quedan en tu móvil, sin cuenta obligatoria."
    )
}

sealed interface WelcomeRestoreState {
    data object Idle : WelcomeRestoreState
    data object Restoring : WelcomeRestoreState
    data object Success : WelcomeRestoreState
    data class Error(val message: String) : WelcomeRestoreState
}

@Composable
fun WelcomeScreen(
    campaign: FinKitCampaign?,
    isAutonomo: Boolean = true,
    restoreState: WelcomeRestoreState = WelcomeRestoreState.Idle,
    onRegisterFirstExpense: () -> Unit,
    onRestoreBackup: () -> Unit,
    onViewSummaryAfterRestore: () -> Unit = {},
    onDismiss: () -> Unit,
    onOpenPrivacy: () -> Unit = {}
) {
    val copy = welcomeCopyFor(campaign, isAutonomo)
    val isRestoring = restoreState is WelcomeRestoreState.Restoring

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Zona superior
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "FinAI",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Registro sin conexión",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Hero
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = copy.title,
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = copy.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Tarjeta de contexto de campaña
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = copy.contextLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            // 3 beneficios (heightIn(min = 48.dp), nunca altura fija)
            val benefits = welcomeBenefitsFor(isAutonomo)
            val benefitIcons = listOf(Icons.Default.Lock, Icons.Default.CheckCircle, Icons.Default.PictureAsPdf)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                benefits.forEachIndexed { index, text ->
                    WelcomeBenefitRow(icon = benefitIcons[index], text = text)
                }
            }

            // Estado de restauración si aplica
            when (restoreState) {
                WelcomeRestoreState.Idle -> Unit
                WelcomeRestoreState.Restoring -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = "Restaurando copia…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                WelcomeRestoreState.Success -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Copia restaurada",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Button(
                                onClick = onViewSummaryAfterRestore,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                            ) {
                                Text("Ver mi resumen")
                            }
                        }
                    }
                }
                is WelcomeRestoreState.Error -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "No pudimos abrir esa copia. Comprueba que sea un archivo .finai.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            OutlinedButton(
                                onClick = onRestoreBackup,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                            ) {
                                Text("Elegir otro archivo")
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.weight(1f, fill = false))

            // CTA principal
            Button(
                onClick = onRegisterFirstExpense,
                enabled = !isRestoring,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text(
                    text = "Registrar mi primer gasto",
                    style = MaterialTheme.typography.titleSmall
                )
            }

            // Secundario
            OutlinedButton(
                onClick = onRestoreBackup,
                enabled = !isRestoring,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text("Ya tengo una copia .finai")
            }

            // Salida
            TextButton(
                onClick = onDismiss,
                enabled = !isRestoring,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Text("Ahora no")
            }

            // Pie de confianza
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Por defecto, tus datos se quedan en este móvil. Solo salen si activas Drive, Sheets o IA.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = onOpenPrivacy,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Privacidad")
                }
            }
        }
    }
}

@Composable
private fun WelcomeBenefitRow(
    icon: ImageVector,
    text: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
