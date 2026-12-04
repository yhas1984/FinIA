package com.gastos.feature.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PremiumScreen(
    onNavigateBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showAccountRequired by remember { mutableStateOf(false) }

    Scaffold(
        topBar = { com.gastos.common.design.EssentialHeader(stringResource(R.string.settings_premium_title), onNavigateBack) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Icono principal
            Icon(
                Icons.Filled.Star,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(16.dp))

            if (uiState.isPremium) {
                // S09.2 Estado activo: sin párrafo de venta repetido
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                modifier = Modifier.size(28.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column {
                                Text(
                                    text = "Pro activo",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Pago único",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                ProIncludedFeatureRow("CSV del resumen de IVA")
                ProIncludedFeatureRow("Libro de facturas con NIF")
                ProIncludedFeatureRow("Fotos en Drive y copia automática")
                ProIncludedFeatureRow(
                    if (uiState.isAiIncludedEnabled) {
                        "Chat con más memoria (con tu clave o IA Incluida)"
                    } else {
                        "Chat con más memoria (con tu clave)"
                    }
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(
                    onClick = {
                        val intent = android.content.Intent(
                            android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse("https://play.google.com/store/account/orderhistory")
                        )
                        runCatching { context.startActivity(intent) }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text("Ver compra en Play")
                }
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(
                    onClick = { viewModel.refreshBilling() },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text("Restaurar compra")
                }
                Text(
                    text = "No se renueva. El registro manual sigue gratis y sin cuotas obligatorias.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                uiState.billingNotice?.let { notice ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                val price = uiState.productDetails?.oneTimePurchaseOfferDetails?.formattedPrice

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    )
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = price ?: "Consultando precio…",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Pago único · No se renueva.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                ProIncludedFeatureRow("CSV del resumen de IVA")
                ProIncludedFeatureRow("Libro de facturas con NIF")
                ProIncludedFeatureRow("Fotos en Drive y copia automática")
                ProIncludedFeatureRow(
                    if (uiState.isAiIncludedEnabled) {
                        "Chat con más memoria (con tu clave o IA Incluida)"
                    } else {
                        "Chat con más memoria (con tu clave)"
                    }
                )

                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "El PDF del trimestre y el registro manual offline siguen siendo gratis.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(16.dp))

                uiState.purchaseError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                uiState.billingNotice?.let { notice ->
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }

                Button(
                    onClick = {
                        // Solo Premium pedirá cuenta (Fase B); el uso gratuito no.
                        val step = com.gastos.domain.onboarding.OnboardingConfig.premiumNextStep(
                            hasPremium = false,
                            hasAccount = false
                        )
                        when (step) {
                            com.gastos.domain.onboarding.OnboardingConfig.PremiumStep.REGISTER ->
                                showAccountRequired = true
                            else -> (context as? android.app.Activity)?.let { activity ->
                                viewModel.purchasePremium(activity)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    enabled = uiState.productDetails != null && !uiState.isBillingConnecting && !uiState.hasPendingPurchase
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        when {
                            uiState.hasPendingPurchase -> "Compra pendiente de confirmación."
                            uiState.isBillingConnecting -> "Procesando compra…"
                            price == null -> "Consultando precio…"
                            else -> "Comprar Pro"
                        }
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                TextButton(
                    onClick = { viewModel.refreshBilling() },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text("Restaurar compra")
                }
            }

            // Bloque IA Incluida (solo visible cuando el feature flag está activo)
            if (uiState.isAiIncludedEnabled) {
                Spacer(modifier = Modifier.height(24.dp))
                AiIncludedSection(
                    monthlyPrice = uiState.productDetails?.subscriptionOfferDetails?.firstOrNull()?.pricingPhases?.pricingPhaseList?.firstOrNull()?.formattedPrice,
                    annualPrice = null,
                    onActivate = { /* Detrás de flag; sin productos en Play todavía */ }
                )
            }

            Spacer(modifier = Modifier.height(32.dp))
        }
    }

if (showAccountRequired) {
        AlertDialog(
            onDismissRequest = { showAccountRequired = false },
            title = { Text("Cuenta necesaria para Pro") },
            text = {
                Text(
                    "La compra y tu estado Pro se guardan en tu cuenta para poder restaurarlos en otro móvil. " +
                        "Podrás crearla aquí mismo cuando el registro esté disponible."
                )
            },
            confirmButton = {
                TextButton(onClick = { showAccountRequired = false }) { Text("Entendido") }
            }
        )
    }
}

@Composable
private fun ProIncludedFeatureRow(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 36.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = Icons.Default.Check,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Text(text = text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun AiIncludedSection(
    monthlyPrice: String?,
    annualPrice: String?,
    onActivate: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "IA Incluida · opcional",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
            val priceText = listOfNotNull(
                monthlyPrice?.let { "$it/mes" },
                annualPrice?.let { "$it/año" }
            ).joinToString(" · ").ifBlank { "Consultando precio…" }
            Text(text = priceText, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text("150 escaneos/mes · 150 consultas/mes · Sin configurar clave", style = MaterialTheme.typography.bodySmall)
            Text(
                text = "Se renueva cada mes o año. Cancela cuando quieras. Sin permanencia.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(
                onClick = onActivate,
                enabled = monthlyPrice != null || annualPrice != null,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Text("Activar IA Incluida")
            }
        }
    }
}

@Composable
private fun PremiumFeatureRow(feature: PremiumFeature) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                feature.icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = stringResource(feature.titleRes),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = stringResource(feature.descriptionRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** Catálogo de funciones premium mostradas en la pantalla de compra. */
enum class PremiumFeature(
    val icon: ImageVector,
    val titleRes: Int,
    val descriptionRes: Int
) {
    VAT_SUMMARY(
        Icons.Outlined.RequestQuote,
        R.string.premium_features_vat_title,
        R.string.premium_features_vat_desc
    ),
    SHEETS(
        Icons.Outlined.TableChart,
        R.string.premium_features_sheets_title,
        R.string.premium_features_sheets_desc
    ),
    DRIVE_PHOTOS(
        Icons.Outlined.CloudUpload,
        R.string.premium_features_drive_title,
        R.string.premium_features_drive_desc
    ),
    CHAT(
        Icons.Outlined.SmartToy,
        R.string.premium_features_chat_title,
        R.string.premium_features_chat_desc
    ),
    CLOUD_BACKUP(
        Icons.Outlined.CloudSync,
        R.string.premium_features_backup_title,
        R.string.premium_features_backup_desc
    )
}
