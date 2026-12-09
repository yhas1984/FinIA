package com.gastos.feature.chatbot

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

enum class AiJitTrigger {
    SCAN,
    VOICE,
    CHAT
}

private enum class JitChoice { FINAI, OWN_KEY }

/**
 * S10.2 · Just-in-time sheet cuando el usuario pide IA sin clave ni plan activo.
 * Explica las tres vías (servicio FinAI, cuenta propia o manual) y deja siempre la salida manual.
 *
 * El CTA primario sigue a la tarjeta seleccionada: antes el único botón lleno era el manual y
 * quien elegía FinAI acababa en la opción gratuita.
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
    val contextLine = when (trigger) {
        AiJitTrigger.SCAN -> "La IA lee el ticket y te propone base, IVA y total. Tú revisas antes de guardar."
        AiJitTrigger.VOICE -> "Dicta un gasto o ingreso por voz y revísalo antes de guardar."
        AiJitTrigger.CHAT -> "Pregunta o registra por chat. Tú revisas antes de guardar."
    }
    var selected by rememberSaveable(isAiIncludedEnabled) {
        mutableStateOf(if (isAiIncludedEnabled) JitChoice.FINAI else JitChoice.OWN_KEY)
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
                text = "¿Cómo quieres usar la IA?",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
            )
            Text(
                text = "Elige el servicio de FinAI, tu propia cuenta de Google AI o el modo manual. $contextLine",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (isAiIncludedEnabled) {
                JitOptionCard(
                    title = "Servicio FinAI (IA Incluida)",
                    badge = "Suscripción",
                    description = (aiMonthlyPrice?.let { "$it · " } ?: "") +
                        "150 escaneos y 150 consultas/mes. Sin configurar clave. Incluye todas las ventajas Pro: Drive, fotos, Sheets, libro con NIF en Sheets y CSV.",
                    enabled = !isOffline,
                    selected = selected == JitChoice.FINAI,
                    onClick = { selected = JitChoice.FINAI }
                )
                TextButton(
                    onClick = {
                        onDismiss()
                        onActivateAiIncluded()
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text("Ver planes", color = MaterialTheme.colorScheme.primary)
                }
            }

            JitOptionCard(
                title = "Mi cuenta de Google AI",
                badge = "Tu propia clave",
                description = "Se guarda cifrada en este móvil. Sin cuota mensual de FinAI; en el EEE requiere facturación activa en Google.",
                enabled = !isOffline,
                selected = selected == JitChoice.OWN_KEY,
                onClick = { selected = JitChoice.OWN_KEY }
            )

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

            val selectedAction: () -> Unit = {
                onDismiss()
                when (selected) {
                    JitChoice.FINAI -> onActivateAiIncluded()
                    JitChoice.OWN_KEY -> onUseOwnGeminiKey()
                }
            }
            Button(
                onClick = selectedAction,
                enabled = !isOffline,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text(
                    when (selected) {
                        JitChoice.FINAI -> "Continuar con IA Incluida"
                        JitChoice.OWN_KEY -> "Continuar con mi clave"
                    }
                )
            }

            TextButton(
                onClick = {
                    onDismiss()
                    onContinueManual()
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Text("Seguir en manual · 0 €", color = MaterialTheme.colorScheme.primary)
            }

            TextButton(
                onClick = {
                    onDismiss()
                    onOpenPrivacyInfo()
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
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
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick
            ),
        shape = RoundedCornerShape(16.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = BorderStroke(
            if (selected) 2.dp else 1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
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
                Spacer(Modifier.width(8.dp))
                RadioButton(
                    selected = selected,
                    onClick = null,
                    modifier = Modifier.size(24.dp),
                    colors = RadioButtonDefaults.colors(selectedColor = MaterialTheme.colorScheme.primary)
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
