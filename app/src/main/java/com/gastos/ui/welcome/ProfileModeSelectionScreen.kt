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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gastos.domain.model.UserProfileMode
import com.gastos.domain.onboarding.OnboardingConfig

/**
 * Selector de perfil v4.1: sin selección por defecto, CTA deshabilitada hasta elegir y
 * preselección de Autónomo solo con una campaña de FinKit.
 */
@Composable
fun ProfileModeSelectionScreen(
    onSelectMode: (UserProfileMode) -> Unit,
    onRestoreBackup: () -> Unit = {},
    campaign: String? = null,
    onAccountRequired: (UserProfileMode) -> Unit = {}
) {
    var selected by rememberSaveable { mutableStateOf<UserProfileMode?>(null) }
    var userTouchedSelection by rememberSaveable { mutableStateOf(false) }
    var showComparison by rememberSaveable { mutableStateOf(false) }

    // La atribución del Install Referrer puede llegar después de componer la pantalla.
    val preselectAutonomo = OnboardingConfig.shouldPreselectAutonomo(campaign)
    LaunchedEffect(preselectAutonomo) {
        if (preselectAutonomo && !userTouchedSelection && selected == null) {
            selected = UserProfileMode.AUTONOMO
        }
    }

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
                    Text(
                        text = if (selected == null) {
                            "Sin selección. Elige Particular o Autónomo."
                        } else {
                            "La cuenta será obligatoria cuando el registro esté disponible."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            selected?.let { mode ->
                                when (OnboardingConfig.nextStep(profileSelected = true, hasAccount = false)) {
                                    OnboardingConfig.NextStep.HOME -> onSelectMode(mode)
                                    OnboardingConfig.NextStep.REGISTER -> onAccountRequired(mode)
                                    OnboardingConfig.NextStep.PROFILE -> Unit
                                }
                            }
                        },
                        enabled = selected != null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(
                            text = if (selected == null) {
                                "Elige un perfil para continuar"
                            } else {
                                "Continuar"
                            },
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                        )
                    }
                    TextButton(
                        onClick = onRestoreBackup,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(
                            text = "¿Ya tienes una copia .finai? Restaurar",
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
                .padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "FinAI",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "¿Cómo quieres usar FinAI?",
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Elige tu punto de partida. Podrás cambiarlo después en Ajustes.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            TextButton(
                onClick = { showComparison = true },
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = "Comparar qué incluye cada perfil",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            ProfileModeOptionCard(
                title = "Particular",
                subtitle = "Tu día a día, en orden.",
                highlights = listOf(
                    "Gastos e ingresos personales, calendario y balance",
                    "Sin IVA, IRPF, NIF ni exportación fiscal"
                ),
                icon = Icons.Outlined.Person,
                selected = selected == UserProfileMode.PARTICULAR,
                onClick = {
                    userTouchedSelection = true
                    selected = UserProfileMode.PARTICULAR
                }
            )

            ProfileModeOptionCard(
                title = "Autónomo",
                subtitle = "Tu trimestre, resuelto.",
                highlights = listOf(
                    "Todo lo de Particular y, además, IVA e IRPF",
                    "Cierre trimestral y exportación para gestoría"
                ),
                icon = Icons.Outlined.ReceiptLong,
                selected = selected == UserProfileMode.AUTONOMO,
                onClick = {
                    userTouchedSelection = true
                    selected = UserProfileMode.AUTONOMO
                }
            )
        }
    }

    if (showComparison) {
        ProfileComparisonSheet(onDismiss = { showComparison = false })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileComparisonSheet(onDismiss: () -> Unit) {
    val rows = listOf(
        "Calendario y movimientos" to (true to true),
        "Balance y estadísticas" to (true to true),
        "IVA e IRPF" to (false to true),
        "Cierre y exportación para gestoría" to (false to true)
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Qué incluye cada perfil",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(modifier = Modifier.fillMaxWidth()) {
                Text("", modifier = Modifier.weight(1.6f))
                Text(
                    "Particular",
                    modifier = Modifier.weight(0.7f),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Autónomo",
                    modifier = Modifier.weight(0.7f),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            rows.forEach { (label, included) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = label,
                        modifier = Modifier.weight(1.6f),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    ComparisonMark(
                        included = included.first,
                        modifier = Modifier.weight(0.7f)
                    )
                    ComparisonMark(
                        included = included.second,
                        modifier = Modifier.weight(0.7f)
                    )
                }
            }
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Text("Cerrar", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun ComparisonMark(included: Boolean, modifier: Modifier = Modifier) {
    Text(
        text = if (included) "✓" else "—",
        modifier = modifier.semantics {
            contentDescription = if (included) "Incluido" else "No incluido"
        },
        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
        color = if (included) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun ProfileModeOptionCard(
    title: String,
    subtitle: String,
    highlights: List<String>,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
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
                        tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(28.dp)
                    )
                    Column {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (selected) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = "Seleccionado",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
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
