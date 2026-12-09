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
    viewModel: SettingsViewModel = hiltViewModel(),
    accountViewModel: AccountViewModel = hiltViewModel(),
    focusAiIncluded: Boolean = false
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val accountState by accountViewModel.uiState.collectAsStateWithLifecycle()
    val showTopAiSection = premiumAiSectionAtTop(focusAiIncluded, uiState.isAiIncludedEnabled)
    val planStatus = premiumPlanStatus(
        hasLifetimePro = uiState.hasLifetimePro,
        isAiSubscriptionActive = uiState.isAiSubscriptionActive,
        isAiSessionLinked = aiSubscriptionLinked(accountState.session)
    )
    val context = LocalContext.current
    val staticPro = com.gastos.domain.onboarding.OnboardingConfig.STATIC_PRO_FLOW
    var showAccountFor by remember { mutableStateOf<ProFlowAction?>(null) }
    var forcedAccountMode by remember { mutableStateOf<ProAccountMode?>(null) }
    var pendingAiPlan by remember { mutableStateOf<String?>(null) }
    var showLegacyPreview by remember { mutableStateOf(false) }
    var showWaitlist by remember { mutableStateOf(false) }
    var previewState by remember { mutableStateOf<ProPurchaseState?>(null) }
    var showLegacyProBanner by remember { mutableStateOf(true) }

    // Estados reales de Play Billing (BillingManager) mapeados a la hoja estática v4.4.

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
            if (uiState.hasLifetimePro && !accountState.isSignedIn && showLegacyProBanner) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "Ya tienes Pro sin cuenta",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Tus datos locales están intactos. Vincula una cuenta para no perder Pro.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    // Pro existente: vincular cuenta, nunca volver a comprar.
                                    forcedAccountMode = ProAccountMode.LINK
                                    showAccountFor = ProFlowAction.LINK
                                },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            ) { Text("Vincular") }
                            TextButton(
                                onClick = { showLegacyProBanner = false },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            ) { Text("Más tarde") }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
            accountState.linkError?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
            accountState.error?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
            accountState.message?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            if (showTopAiSection) {
                AiIncludedSection(
                    monthlyPrice = uiState.aiPlanOffers
                        .firstOrNull { it.basePlanId == BillingCatalog.AI_BASE_PLAN_MONTHLY }?.priceSummary,
                    annualPrice = uiState.aiPlanOffers
                        .firstOrNull { it.basePlanId == BillingCatalog.AI_BASE_PLAN_ANNUAL }?.priceSummary,
                    isLaunchOffer = uiState.aiPlanOffers.any { it.isLaunchOffer },
                    isPlayActive = uiState.isAiSubscriptionActive,
                    isLinked = aiSubscriptionLinked(accountState.session),
                    warning = accountState.session.warning,
                    onLink = { accountViewModel.linkSubscription() },
                    onActivate = { basePlanId ->
                        val activity = context as? android.app.Activity
                        if (!accountState.isSignedIn && proAccountModeFor(ProFlowAction.SUBSCRIBE) != null) {
                            pendingAiPlan = basePlanId
                            forcedAccountMode = ProAccountMode.REGISTER
                            showAccountFor = ProFlowAction.SUBSCRIBE
                        } else if (activity != null) {
                            viewModel.purchaseAiSubscription(activity, basePlanId)
                        }
                    }
                )
                Spacer(modifier = Modifier.height(20.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(20.dp))
            }

            // Icono principal
            Icon(
                Icons.Filled.Star,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(16.dp))

            when (planStatus) {
                PremiumPlanStatus.LIFETIME_PRO -> {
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
                ProIncludedFeatureRow("Fotos de facturas en Drive")
                ProIncludedFeatureRow("Copia cifrada automática (hasta 5 versiones)")
                ProIncludedFeatureRow("Google Sheets")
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
                    onClick = {
                        if (com.gastos.domain.onboarding.OnboardingConfig.STATIC_PRO_FLOW) {
                            previewState = ProPurchaseState.RESTORE_SUCCESS
                        } else if (!accountState.isSignedIn && proAccountModeFor(ProFlowAction.RESTORE) != null) {
                            showAccountFor = ProFlowAction.RESTORE
                        } else {
                            viewModel.refreshBilling()
                        }
                    },
                    enabled = !com.gastos.domain.onboarding.OnboardingConfig.STATIC_PRO_FLOW,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .minimumInteractiveComponentSize()
                ) {
                    Text("Restaurar compra")
                }
                Text(
                    text = "No se renueva. El registro manual sigue gratis y sin cuotas obligatorias.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!staticPro) uiState.billingNotice?.let { notice ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                }
                PremiumPlanStatus.AI_INCLUDED_PRO -> {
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
                                        text = "Pro incluido con tu Suscripción IA",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Activo mientras tu suscripción IA esté vigente",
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
                    ProIncludedFeatureRow("Fotos de facturas en Drive")
                    ProIncludedFeatureRow("Copia cifrada automática (hasta 5 versiones)")
                    ProIncludedFeatureRow("Google Sheets")
                    ProIncludedFeatureRow("Chat con más memoria")
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = {
                            val intent = android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(
                                    "https://play.google.com/store/account/subscriptions?package=com.gastos.ingresos"
                                )
                            )
                            runCatching { context.startActivity(intent) }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text("Gestionar suscripción en Play")
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Las ventajas Pro van incluidas en IA Incluida. Tus facturas siguen en este móvil y en tu Google Drive.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!staticPro) uiState.billingNotice?.let { notice ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                PremiumPlanStatus.NONE -> {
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
                        if (staticPro) {
                            Text(
                                text = "Próximamente",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "La compra de FinAI Pro aún no está disponible. Estas son las funciones que incluirá.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Text(
                                text = price ?: "Precio de Google Play",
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
                }

                Spacer(modifier = Modifier.height(16.dp))

                ProIncludedFeatureRow("CSV del resumen de IVA")
                ProIncludedFeatureRow("Libro de facturas con NIF")
                ProIncludedFeatureRow("Fotos de facturas en Drive")
                ProIncludedFeatureRow("Copia cifrada automática (hasta 5 versiones)")
                ProIncludedFeatureRow("Google Sheets")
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

                if (!staticPro) uiState.purchaseError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                if (!staticPro) uiState.billingNotice?.let { notice ->
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }

                if (!staticPro) {
                Button(
                        onClick = {
                            // Con STATIC_PRO_FLOW activo (Fase A) no hay ningún camino a Play Billing.
                            val accountMode = if (accountState.isSignedIn) null else proAccountModeFor(ProFlowAction.PURCHASE)
                            when (proPurchaseDecision(
                                accountRequired = accountMode != null,
                                hasProduct = uiState.productDetails != null
                            )) {
                                ProPurchaseDecision.NotOperative -> previewState = ProPurchaseState.NOT_OPERATIVE
                                ProPurchaseDecision.Account -> showAccountFor = ProFlowAction.PURCHASE
                                ProPurchaseDecision.Billing -> (context as? android.app.Activity)?.let { activity ->
                                    viewModel.purchasePremium(activity)
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp)
                            .minimumInteractiveComponentSize(),
                        enabled = !uiState.isBillingConnecting && !uiState.hasPendingPurchase
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            when {
                                uiState.hasPendingPurchase -> "Compra pendiente de confirmación."
                                uiState.isBillingConnecting -> "Procesando compra…"
                                price == null -> "Comprar Pro · vista previa"
                                else -> "Comprar Pro"
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    TextButton(
                        onClick = {
                            if (com.gastos.domain.onboarding.OnboardingConfig.STATIC_PRO_FLOW) {
                                previewState = ProPurchaseState.RESTORE_NOT_FOUND
                            } else if (!accountState.isSignedIn && proAccountModeFor(ProFlowAction.RESTORE) != null) {
                                showAccountFor = ProFlowAction.RESTORE
                            } else {
                                viewModel.refreshBilling()
                            }
                        },
                        enabled = !com.gastos.domain.onboarding.OnboardingConfig.STATIC_PRO_FLOW,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .minimumInteractiveComponentSize()
                    ) {
                        Text("Restaurar compra")
                    }
                }
                Spacer(modifier = Modifier.height(20.dp))
                if (staticPro) {
                    // Nota antes del CTA para que se lea incluso a 200 % sin depender del scroll.
                    Text(
                        PRO_WAITLIST_NOTE,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = { showWaitlist = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .minimumInteractiveComponentSize()
                    ) { Text(PRO_WAITLIST_CTA) }
                }
                }
            }

            // Bloque IA Incluida (solo visible cuando el feature flag está activo y no está ya arriba)
            if (uiState.isAiIncludedEnabled && !showTopAiSection) {
                Spacer(modifier = Modifier.height(24.dp))
                AiIncludedSection(
                    monthlyPrice = uiState.aiPlanOffers
                        .firstOrNull { it.basePlanId == BillingCatalog.AI_BASE_PLAN_MONTHLY }?.priceSummary,
                    annualPrice = uiState.aiPlanOffers
                        .firstOrNull { it.basePlanId == BillingCatalog.AI_BASE_PLAN_ANNUAL }?.priceSummary,
                    isLaunchOffer = uiState.aiPlanOffers.any { it.isLaunchOffer },
                    isPlayActive = uiState.isAiSubscriptionActive,
                    isLinked = aiSubscriptionLinked(accountState.session),
                    warning = accountState.session.warning,
                    onLink = { accountViewModel.linkSubscription() },
                    onActivate = { basePlanId ->
                        val activity = context as? android.app.Activity
                        if (!accountState.isSignedIn && proAccountModeFor(ProFlowAction.SUBSCRIBE) != null) {
                            pendingAiPlan = basePlanId
                            forcedAccountMode = ProAccountMode.REGISTER
                            showAccountFor = ProFlowAction.SUBSCRIBE
                        } else if (activity != null) {
                            viewModel.purchaseAiSubscription(activity, basePlanId)
                        }
                    }
                )
            }

            Spacer(modifier = Modifier.height(32.dp))
        }
    }

    if (showWaitlist) {
        var waitlistEmail by remember { mutableStateOf(uiState.settings.proWaitlistEmail.orEmpty()) }
        var waitlistSaved by remember { mutableStateOf(!uiState.settings.proWaitlistEmail.isNullOrBlank()) }
        AlertDialog(
            onDismissRequest = { showWaitlist = false },
            title = { Text(PRO_WAITLIST_CTA) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(PRO_WAITLIST_DIALOG_HELP)
                    OutlinedTextField(
                        value = waitlistEmail,
                        onValueChange = { waitlistEmail = it; waitlistSaved = false },
                        label = { Text("Correo") },
                        singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Email),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    )
                    if (waitlistSaved) {
                        Text(PRO_WAITLIST_SAVED, color = MaterialTheme.colorScheme.primary)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = waitlistSaved || waitlistEmail.contains("@"),
                    onClick = {
                        if (waitlistSaved && waitlistEmail.trim() == uiState.settings.proWaitlistEmail) {
                            showWaitlist = false
                        } else if (waitlistEmail.contains("@")) {
                            viewModel.saveProWaitlistEmail(waitlistEmail.trim())
                            waitlistSaved = true
                        }
                    }
                ) { Text(if (waitlistSaved) "Cerrar" else "Guardar") }
            },
            dismissButton = {
                TextButton(onClick = { showWaitlist = false }) { Text("Ahora no") }
            }
        )
    }

    val accountAction = showAccountFor
    if (accountAction != null) {
        val mode = forcedAccountMode ?: proAccountModeFor(accountAction) ?: ProAccountMode.REGISTER
        ProAccountSheet(
            mode = mode,
            action = accountAction,
            onDismiss = { showAccountFor = null; forcedAccountMode = null },
            onBackToPro = { showAccountFor = null; forcedAccountMode = null },
            onAuthenticated = {
                showAccountFor = null
                forcedAccountMode = null
                when (accountAction) {
                    ProFlowAction.PURCHASE ->
                        (context as? android.app.Activity)?.let { viewModel.purchasePremium(it) }
                    ProFlowAction.RESTORE -> viewModel.refreshBilling()
                    ProFlowAction.LINK -> accountViewModel.linkLegacyPro()
                    ProFlowAction.SUBSCRIBE -> pendingAiPlan?.let { plan ->
                        (context as? android.app.Activity)?.let { viewModel.purchaseAiSubscription(it, plan) }
                    }
                }
            },
            viewModel = accountViewModel
        )
    }

    previewState?.let { state ->
        ProStateSheet(
            state = state,
            onPrimary = {
                previewState = null
                if (state == ProPurchaseState.ACTIVATED || state == ProPurchaseState.RESTORE_SUCCESS) {
                    onNavigateBack()
                }
            },
            onSecondary = { previewState = null },
            onDismiss = { previewState = null }
        )
    }
}

/** Vista previa de los estados de compra/restauración de la v4.4 (sin cobros). */
@Composable
private fun ProStatesPreview(
    onPick: (ProPurchaseState) -> Unit,
    onShowLegacyBanner: () -> Unit = {}
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "Estados de compra · vista previa",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                "Diseño de Fase A. No se realiza ningún cobro ni se crea ninguna cuenta.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val states = listOf(
                ProPurchaseState.PENDING to "Compra pendiente",
                ProPurchaseState.NETWORK_ERROR to "Error de red · reintentar",
                ProPurchaseState.CANCELLED to "Compra cancelada",
                ProPurchaseState.REJECTED to "Pago rechazado",
                ProPurchaseState.ACTIVATING to "Pago recibido · activando",
                ProPurchaseState.RESTORE_NOT_FOUND to "Restauración sin compra",
                ProPurchaseState.RESTORE_SUCCESS to "Restauración con éxito"
            )
            states.forEach { (state, label) ->
                TextButton(
                    onClick = { onPick(state) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text(label) }
            }
            TextButton(
                onClick = onShowLegacyBanner,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Vista previa · Ya tienes Pro sin cuenta") }
        }
    }
}

@Composable
private fun ProIncludedFeatureRow(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 36.dp)
            .padding(vertical = 4.dp),
        // A 200 % el texto ocupa varias líneas: el check se alinea con la primera, no con el centro.
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = Icons.Default.Check,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 2.dp).size(20.dp)
        )
        Text(text = text, style = MaterialTheme.typography.bodyMedium)
    }
}

internal data class AiIncludedPurchaseState(
    val showLink: Boolean,
    val showPurchaseButtons: Boolean,
    val monthlyEnabled: Boolean,
    val annualEnabled: Boolean
)

/**
 * Vinculada si la suscripción está activa; el modo gestionado solo cubre sesiones antiguas
 * sin detalle de suscripción. La cuota agotada no cambia el vínculo.
 */
internal fun aiSubscriptionLinked(session: com.gastos.domain.account.AccountSessionState): Boolean =
    session.sessionToken != null &&
        !session.needsRelink &&
        (session.hasActiveSubscription || (session.subscription == null && session.managedAiEnabled))

/**
 * Con una suscripción activa en Play pero sin vincular solo se ofrece «Vincular»:
 * lanzar otro checkout devolvería ITEM_ALREADY_OWNED o una compra duplicada.
 */
internal fun aiIncludedPurchaseState(
    monthlyPrice: String?,
    annualPrice: String?,
    isPlayActive: Boolean,
    isLinked: Boolean
): AiIncludedPurchaseState {
    val playUnlinked = isPlayActive && !isLinked
    val canBuy = !isLinked && !isPlayActive
    return AiIncludedPurchaseState(
        showLink = playUnlinked,
        showPurchaseButtons = !playUnlinked,
        monthlyEnabled = monthlyPrice != null && canBuy,
        annualEnabled = annualPrice != null && canBuy
    )
}

/**
 * Con `premium?focus=ai` la sección de IA Incluida va arriba, antes de la tarjeta Pro.
 * Sin foco se queda al final, como hasta ahora.
 */
internal fun premiumAiSectionAtTop(focusAiIncluded: Boolean, isAiIncludedEnabled: Boolean): Boolean =
    focusAiIncluded && isAiIncludedEnabled

/** Los tres estados que puede mostrar la cabecera de Premium. */
internal enum class PremiumPlanStatus { LIFETIME_PRO, AI_INCLUDED_PRO, NONE }

internal fun premiumPlanStatus(
    hasLifetimePro: Boolean,
    isAiSubscriptionActive: Boolean,
    isAiSessionLinked: Boolean
): PremiumPlanStatus = when {
    hasLifetimePro -> PremiumPlanStatus.LIFETIME_PRO
    isAiSubscriptionActive || isAiSessionLinked -> PremiumPlanStatus.AI_INCLUDED_PRO
    else -> PremiumPlanStatus.NONE
}

@Composable
internal fun AiIncludedSection(
    monthlyPrice: String?,
    annualPrice: String?,
    isLaunchOffer: Boolean = false,
    isPlayActive: Boolean = false,
    isLinked: Boolean = false,
    warning: String? = null,
    onLink: () -> Unit = {},
    onActivate: (basePlanId: String) -> Unit
) {
    val purchaseState = aiIncludedPurchaseState(
        monthlyPrice = monthlyPrice,
        annualPrice = annualPrice,
        isPlayActive = isPlayActive,
        isLinked = isLinked
    )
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
            when {
                isLinked -> Text(
                    "Suscripción activa y vinculada. La IA usa la cuota gestionada sin configurar clave y también tienes todas las ventajas Pro: copia y fotos en tu Google Drive, Google Sheets, CSV y memoria ampliada.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
                purchaseState.showLink -> {
                    Text(
                        "Google Play tiene una suscripción activa, pero aún no está vinculada a tu cuenta FinAI.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                    OutlinedButton(
                        onClick = onLink,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Vincular mi suscripción") }
                }
            }
            if (isLaunchOffer) {
                Text(
                    "Oferta de lanzamiento para nuevos suscriptores",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = "150 escaneos/mes · 150 consultas/mes · Sin configurar clave",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                text = "Incluye todas las ventajas Pro mientras esté activa: copia automática y fotos en tu Google Drive, Google Sheets, CSV del resumen de IVA y chat con más memoria.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "Se renueva cada mes o año. Cancela cuando quieras. Sin permanencia.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            warning?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (purchaseState.showPurchaseButtons) {
                OutlinedButton(
                    onClick = { onActivate(BillingCatalog.AI_BASE_PLAN_MONTHLY) },
                    enabled = purchaseState.monthlyEnabled,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("Activar mensual · ${monthlyPrice ?: "Consultando precio…"}") }
                OutlinedButton(
                    onClick = { onActivate(BillingCatalog.AI_BASE_PLAN_ANNUAL) },
                    enabled = purchaseState.annualEnabled,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("Activar anual · ${annualPrice ?: "Consultando precio…"}") }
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
