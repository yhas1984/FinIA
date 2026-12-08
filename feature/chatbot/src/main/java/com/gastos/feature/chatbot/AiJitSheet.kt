package com.gastos.feature.chatbot

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

enum class AiJitTrigger {
    SCAN,
    VOICE,
    CHAT
}

/**
 * S10.2 · Just-in-time sheet cuando el usuario pide IA sin clave ni plan activo.
 * Título genérico "Usar IA" + subtítulo contextual por entrada.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiJitSheet(
    trigger: AiJitTrigger,
    isAiIncludedEnabled: Boolean,
    aiMonthlyPrice: String? = null,
    isOffline: Boolean = false,
    onUseOwnGeminiKey: () -> Unit,
    onActivateAiIncluded: () -> Unit = {},
    onContinueManual: () -> Unit,
    onOpenPrivacyInfo: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val subtitle = when (trigger) {
        AiJitTrigger.SCAN -> "La IA lee el ticket y te propone base, IVA y total. Tú revisas antes de guardar."
        AiJitTrigger.VOICE -> "Dicta un gasto o ingreso por voz y revísalo antes de guardar."
        AiJitTrigger.CHAT -> "Pregunta o registra por chat. Tú revisas antes de guardar."
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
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
                text = "Usar IA",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Opción A: BYOK
            JitOptionCard(
                title = "Usar mi clave de Gemini",
                badge = "Tu clave",
                description = "Se guarda cifrada en este móvil. En el EEE necesitas una clave con facturación activa.",
                enabled = !isOffline,
                onClick = {
                    onDismiss()
                    onUseOwnGeminiKey()
                }
            )

            // Opción B: IA Incluida (solo si feature flag activo)
            if (isAiIncludedEnabled) {
                val priceLabel = aiMonthlyPrice?.let { "$it/mes" } ?: "Opcional"
                JitOptionCard(
                    title = "IA Incluida · $priceLabel",
                    badge = "Sin configurar clave",
                    description = "150 escaneos y 150 consultas/mes. Sin permanencia.",
                    enabled = !isOffline,
                    onClick = {
                        onDismiss()
                        onActivateAiIncluded()
                    }
                )
            }

            // Opción C: Manual (siempre disponible y >= 48 dp)
            Button(
                onClick = {
                    onDismiss()
                    onContinueManual()
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text("Seguir en manual · 0 €")
            }

            Text(
                text = "Si usas tu clave, el documento se envía a Google con esa clave. FinAI no recibe tus facturas.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (isAiIncludedEnabled) {
                Text(
                    text = "Con IA Incluida, el documento se envía al servicio proxy de FinAI para extraer los datos y no se almacena.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            TextButton(
                onClick = {
                    onDismiss()
                    onOpenPrivacyInfo()
                },
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Saber cómo se usan mis datos")
            }
        }
    }
}

@Composable
private fun JitOptionCard(
    title: String,
    badge: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1
                )
            }
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
