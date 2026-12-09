package com.gastos.ui.welcome

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Elección de IA del onboarding. Manual sigue siendo la salida gratuita. */
enum class AiModeChoice {
    FINAI_SERVICE,
    OWN_GOOGLE_AI,
    MANUAL
}

/**
 * Ruta que se abre al terminar el onboarding de IA. `null` deja al usuario en Inicio
 * (modo manual): no hay nada que configurar.
 */
fun postOnboardingRouteFor(choice: AiModeChoice): String? = when (choice) {
    AiModeChoice.FINAI_SERVICE -> "premium?focus=ai"
    AiModeChoice.OWN_GOOGLE_AI -> "settings/GEMINI"
    AiModeChoice.MANUAL -> null
}

/**
 * Paso 2 opcional del onboarding: elegir entre el servicio gestionado de FinAI, la cuenta
 * propia de Google AI o seguir gratis en manual. No guarda nada: MainActivity decide.
 */
@Composable
fun AiModeChoiceScreen(
    monthlyPrice: String?,
    onChoose: (AiModeChoice) -> Unit,
    onBack: () -> Unit
) {
    var selected by rememberSaveable { mutableStateOf<AiModeChoice?>(null) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.background) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Button(
                        onClick = { selected?.let(onChoose) },
                        enabled = selected != null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(
                            text = when (selected) {
                                AiModeChoice.FINAI_SERVICE -> "Activar servicio FinAI"
                                AiModeChoice.OWN_GOOGLE_AI -> "Configurar mi clave de Google AI"
                                AiModeChoice.MANUAL, null -> "Elige una opción para continuar"
                            },
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                        )
                    }
                    TextButton(
                        onClick = { onChoose(AiModeChoice.MANUAL) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(
                            text = "Ahora no, empezar en manual · 0 €",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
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
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            TextButton(
                onClick = onBack,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Atrás",
                    modifier = Modifier.padding(start = 6.dp),
                    style = MaterialTheme.typography.labelLarge
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "¿Cómo quieres usar la IA?",
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Tienes ambas opciones. También puedes usar FinAI gratis en modo manual y cambiar después en Ajustes.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AiModeOptionCard(
                title = "Usar el servicio de FinAI (IA Incluida)",
                badge = "Sin configurar clave",
                highlights = listOf(
                    "Listo en segundos, sin claves ni cuentas de Google AI",
                    "150 escaneos y 150 consultas/mes · ${monthlyPrice ?: "Suscripción en Google Play"} · Sin permanencia",
                    "Incluye todas las ventajas Pro: Drive automático, fotos en Drive, Sheets y CSV"
                ),
                icon = Icons.Outlined.AutoAwesome,
                selected = selected == AiModeChoice.FINAI_SERVICE,
                onClick = { selected = AiModeChoice.FINAI_SERVICE }
            )

            AiModeOptionCard(
                title = "Usar mi propia cuenta de Google AI",
                badge = "Tu propia clave",
                highlights = listOf(
                    "Conecta tu clave API personal de Google AI Studio (cifrada en este móvil)",
                    "Sin cuota mensual de FinAI; los límites o costes dependen de tu cuenta de Google"
                ),
                icon = Icons.Outlined.Key,
                selected = selected == AiModeChoice.OWN_GOOGLE_AI,
                onClick = { selected = AiModeChoice.OWN_GOOGLE_AI }
            )

            Text(
                text = "Tus movimientos se quedan en este móvil. Puedes cambiar entre tu cuenta y el servicio de FinAI en Ajustes.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun AiModeOptionCard(
    title: String,
    badge: String,
    highlights: List<String>,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    val accent = MaterialTheme.colorScheme.primary
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val borderColor = if (selected) accent else MaterialTheme.colorScheme.outlineVariant

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(if (selected) 2.dp else 1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(28.dp)
                    )
                    Column {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelMedium,
                            color = accent
                        )
                    }
                }
                RadioButton(
                    selected = selected,
                    onClick = null,
                    modifier = Modifier.size(24.dp),
                    colors = RadioButtonDefaults.colors(selectedColor = accent)
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                highlights.forEach { item ->
                    Text(
                        text = "• $item",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
