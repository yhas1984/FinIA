package com.gastos.feature.settings

import androidx.core.net.toUri
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gastos.extension.runBestEffort
import kotlinx.coroutines.delay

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
    val nowMs = System.currentTimeMillis()
    val isAiSessionLinked = aiSubscriptionLinked(
        session = accountState.session,
        accountDeleted = accountState.accountDeleted,
        nowMs = nowMs
    )
    val isAiSessionStale = aiSessionNeedsReverification(
        session = accountState.session,
        accountDeleted = accountState.accountDeleted,
        nowMs = nowMs
    )
    val planStatus = premiumPlanStatus(
        hasLifetimePro = uiState.hasLifetimePro,
        isAiSubscriptionActive = uiState.isAiSubscriptionActive,
        isAiSessionLinked = isAiSessionLinked,
        isAiSessionStale = isAiSessionStale,
        isPurchaseStateKnown = uiState.isPurchaseStateKnown
    )
    val context = LocalContext.current
    val staticPro = com.gastos.domain.onboarding.OnboardingConfig.STATIC_PRO_FLOW
    var showAccountFor by remember { mutableStateOf<ProFlowAction?>(null) }
    var forcedAccountMode by remember { mutableStateOf<ProAccountMode?>(null) }
    var pendingAiPlan by remember { mutableStateOf<String?>(null) }
    var linkAiSubscriptionAfterAuth by remember { mutableStateOf(false) }
    var showLegacyPreview by remember { mutableStateOf(false) }
    var showWaitlist by remember { mutableStateOf(false) }
    var previewState by remember { mutableStateOf<ProPurchaseState?>(null) }
    var showLegacyProBanner by remember { mutableStateOf(true) }
    var priceTimedOut by remember { mutableStateOf(false) }
    var priceRetryKey by remember { mutableIntStateOf(0) }
    var showRecoverDevice by remember { mutableStateOf(false) }

    val proPrice = uiState.productDetails?.oneTimePurchaseOfferDetails?.formattedPrice
    val monthlyPrice = uiState.aiPlanOffers
        .firstOrNull { it.basePlanId == BillingCatalog.AI_BASE_PLAN_MONTHLY }?.priceSummary
    val annualPrice = uiState.aiPlanOffers
        .firstOrNull { it.basePlanId == BillingCatalog.AI_BASE_PLAN_ANNUAL }?.priceSummary
    // Play puede no responder nunca en una build .dev sin SKU: sal del spinner y ofrece reintento.
    LaunchedEffect(uiState.isPriceLoading, priceRetryKey) {
        priceTimedOut = false
        if (uiState.isPriceLoading) {
            delay(7_000L)
            if (uiState.isPriceLoading) priceTimedOut = true
        }
    }
    val pricesLoading = uiState.isPriceLoading && !priceTimedOut
    // Cada reintento vuelve a mostrar el spinner y arranca un temporizador nuevo de 7 s.
    val retryPrices: () -> Unit = {
        priceTimedOut = false
        priceRetryKey += 1
        viewModel.refreshBilling()
    }

    val purchaseLifetimePro: () -> Unit = {
        if (uiState.hasLifetimePro || uiState.hasStoredLifetimePro || !uiState.isPurchaseStateKnown) {
            // Nunca se abre un checkout si la compra ya existe o aún no se ha comprobado.
            viewModel.refreshBilling()
        } else {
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
        }
    }
    val linkAiSubscription: () -> Unit = {
        if (!accountState.isSignedIn && proAccountModeFor(ProFlowAction.LINK) != null) {
            linkAiSubscriptionAfterAuth = true
            forcedAccountMode = ProAccountMode.LINK
            showAccountFor = ProFlowAction.LINK
        } else {
            accountViewModel.linkSubscription()
        }
    }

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
            val linkError = accountState.linkError
            (linkError ?: accountState.error)?.let { message ->
                Notice(
                    text = noticeSummary(message),
                    isError = true,
                    onDismiss = {
                        accountViewModel.clearMessage()
                        accountViewModel.clearLinkError()
                    },
                    actionLabel = if (linkError != null) "Reintentar" else null,
                    onAction = if (linkError != null) linkAiSubscription else null
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
            accountState.message?.let { message ->
                Notice(
                    text = message,
                    isError = false,
                    onDismiss = accountViewModel::clearMessage
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            if (uiState.isAiIncludedEnabled) {
                Text(
                    text = "Suscripción · IA Incluida",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                AiIncludedSection(
                    monthlyPrice = monthlyPrice,
                    annualPrice = annualPrice,
                    isLaunchOffer = uiState.aiPlanOffers.any { it.isLaunchOffer },
                    isPlayActive = uiState.isAiSubscriptionActive,
                    isLinked = isAiSessionLinked,
                    isSessionStale = isAiSessionStale,
                    isDeviceUnlinked = accountState.session.deviceUnlinked,
                    hasPendingPurchase = uiState.hasAiPendingPurchase,
                    warning = accountState.session.warning
                        .takeIf { accountState.linkError == null },
                    isPriceLoading = pricesLoading,
                    // La recomendación vuelve también al entrar desde Ajustes o Inicio; no se
                    // recomienda lo que el usuario ya tiene activo.
                    highlightFocus = focusAiIncluded ||
                        (!isAiSessionLinked && !isAiSessionStale && !uiState.hasLifetimePro),
                    onLink = linkAiSubscription,
                    onReconnect = accountViewModel::refreshSubscription,
                    onRecoverDevice = { showRecoverDevice = true },
                    onRetryPrices = retryPrices,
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
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "IA Incluida incluye todas las funciones Pro mientras esté activa; el pago único mantiene Pro para siempre.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(20.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(20.dp))
            }

            Text(
                text = "Pago único · FinAI Premium (Pro de por vida)",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(4.dp))

            when (planStatus) {
                PremiumPlanStatus.CHECKING -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        )
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Comprobando tu compra…",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Estamos confirmando tu compra de Pro con Google Play. " +
                                    "No hace falta comprar otra vez.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = { viewModel.restorePremiumPurchase() },
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text("Restaurar compra")
                    }
                    if (!staticPro) uiState.billingNotice?.let { notice ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                PremiumPlanStatus.LIFETIME_PRO -> {
                // S09.2 Estado activo: sin párrafo de venta repetido
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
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
                ProIncludedFeatureRow("Libro de facturas con NIF en Google Sheets")
                ProIncludedFeatureRow("Fotos de facturas en Drive")
                ProIncludedFeatureRow("Copia cifrada automática (hasta 5 versiones)")
                ProIncludedFeatureRow("Google Sheets")
                ProIncludedFeatureRow(
                    if (uiState.isAiIncludedEnabled) {
                        "10 turnos de chat con tu clave (6 en IA Incluida)"
                    } else {
                        "10 turnos de chat con tu clave"
                    }
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(
                    onClick = {
                        val intent = android.content.Intent(
                            android.content.Intent.ACTION_VIEW,
                            "https://play.google.com/store/account/orderhistory".toUri()
                        )
                        runBestEffort("Open external activity") { context.startActivity(intent) }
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
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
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
                    ProIncludedFeatureRow("Libro de facturas con NIF en Google Sheets")
                    ProIncludedFeatureRow("Fotos de facturas en Drive")
                    ProIncludedFeatureRow("Copia cifrada automática (hasta 5 versiones)")
                    ProIncludedFeatureRow("Google Sheets")
                    ProIncludedFeatureRow("6 turnos de chat en IA Incluida (10 con tu clave y Pro)")
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = {
                            val intent = android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                "https://play.google.com/store/account/subscriptions?package=com.gastos.ingresos".toUri()
                            )
                            runBestEffort("Open external activity") { context.startActivity(intent) }
                        },
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text("Gestionar suscripción en Play")
                    }
                    if (premiumBuyVisible(
                            hasLifetimePro = uiState.hasLifetimePro,
                            hasStoredLifetimePro = uiState.hasStoredLifetimePro,
                            isPurchaseStateKnown = uiState.isPurchaseStateKnown,
                            isBillingConnecting = uiState.isBillingConnecting,
                            hasPrice = proPrice != null,
                            staticFlow = staticPro
                        )
                    ) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = purchaseLifetimePro,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) {
                            Text("Comprar Pro de por vida · $proPrice")
                        }
                    } else if (!uiState.hasLifetimePro && !uiState.hasStoredLifetimePro && proPrice == null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        PriceLoadNotice(
                            isLoading = pricesLoading,
                            hasPrice = false,
                            onRetry = retryPrices,
                            retryLabel = stringResource(R.string.settings_retry_pro_price)
                        )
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
                PremiumPlanStatus.AI_INCLUDED_STALE -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        )
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.premium_ai_session_stale_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = stringResource(R.string.premium_ai_session_stale_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(
                                onClick = accountViewModel::refreshSubscription,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            ) { Text(stringResource(R.string.premium_ai_session_reconnect)) }
                        }
                    }
                }
                PremiumPlanStatus.NONE -> {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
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
                                text = "Disponible con Pro",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Estas son las funciones que incluye FinAI Pro.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Text(
                                text = proPrice ?: if (pricesLoading) "Cargando precio…" else "FinAI Pro de por vida",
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
                ProIncludedFeatureRow("Libro de facturas con NIF en Google Sheets")
                ProIncludedFeatureRow("Fotos de facturas en Drive")
                ProIncludedFeatureRow("Copia cifrada automática (hasta 5 versiones)")
                ProIncludedFeatureRow("Google Sheets")
                ProIncludedFeatureRow(
                    if (uiState.isAiIncludedEnabled) {
                        "10 turnos de chat con tu clave (6 en IA Incluida)"
                    } else {
                        "10 turnos de chat con tu clave"
                    }
                )

                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "El PDF del trimestre y el registro manual offline siguen siendo gratis.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (!staticPro && proPrice == null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    PriceLoadNotice(
                        isLoading = pricesLoading,
                        hasPrice = false,
                        onRetry = retryPrices,
                        retryLabel = stringResource(R.string.settings_retry_pro_price)
                    )
                }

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
                    if (premiumBuyVisible(
                            hasLifetimePro = uiState.hasLifetimePro,
                            hasStoredLifetimePro = uiState.hasStoredLifetimePro,
                            isPurchaseStateKnown = uiState.isPurchaseStateKnown,
                            isBillingConnecting = uiState.isBillingConnecting,
                            hasPrice = proPrice != null,
                            staticFlow = staticPro
                        )
                    ) {
                        Button(
                            onClick = purchaseLifetimePro,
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
                                    else -> "Comprar Pro de por vida · $proPrice"
                                }
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    } else if ((!uiState.isPurchaseStateKnown || uiState.isBillingConnecting) &&
                        uiState.purchaseError == null
                    ) {
                        Text(
                            text = if (uiState.isBillingConnecting) {
                                "Conectando con Google Play…"
                            } else {
                                "Comprobando tu compra en Google Play…"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    } else if (uiState.hasStoredLifetimePro && !uiState.hasLifetimePro) {
                        Text(
                            text = "Tu compra de Pro está guardada en este móvil, pero Google Play no la ha confirmado. Pulsa «Restaurar compra».",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }
                    if (!uiState.hasLifetimePro) {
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
            onDismiss = {
                showAccountFor = null
                forcedAccountMode = null
                linkAiSubscriptionAfterAuth = false
            },
            onBackToPro = {
                showAccountFor = null
                forcedAccountMode = null
                linkAiSubscriptionAfterAuth = false
            },
            onAuthenticated = {
                showAccountFor = null
                forcedAccountMode = null
                if (linkAiSubscriptionAfterAuth) {
                    linkAiSubscriptionAfterAuth = false
                    accountViewModel.linkSubscription()
                } else {
                    when (accountAction) {
                        ProFlowAction.PURCHASE ->
                            (context as? android.app.Activity)?.let { viewModel.purchasePremium(it) }
                        ProFlowAction.RESTORE -> viewModel.refreshBilling()
                        ProFlowAction.LINK -> accountViewModel.linkLegacyPro()
                        ProFlowAction.SUBSCRIBE -> pendingAiPlan?.let { plan ->
                            (context as? android.app.Activity)?.let { viewModel.purchaseAiSubscription(it, plan) }
                        }
                    }
                }
            },
            viewModel = accountViewModel
        )
    }

    if (showRecoverDevice) {
        AlertDialog(
            onDismissRequest = { showRecoverDevice = false },
            title = { Text("Recuperar este móvil") },
            text = { Text(DEVICE_RECOVERY_DIALOG_TEXT) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRecoverDevice = false
                        accountViewModel.recoverDeviceSlot()
                    }
                ) { Text("Recuperar") }
            },
            dismissButton = {
                TextButton(onClick = { showRecoverDevice = false }) { Text("Cancelar") }
            }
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
    val showReconnect: Boolean,
    val showPurchaseButtons: Boolean,
    val monthlyEnabled: Boolean,
    val annualEnabled: Boolean
)

/**
 * Vinculada solo si el gate real concede Pro: suscripción activa y estado reverificado dentro
 * de la ventana de 7 días. Una sesión sin comprobación fresca no se anuncia como activa.
 */
internal fun aiSubscriptionLinked(
    session: com.gastos.domain.account.AccountSessionState,
    accountDeleted: Boolean = false,
    nowMs: Long = System.currentTimeMillis()
): Boolean = BillingManager.sessionGrantsPro(session, accountDeleted, nowMs)

/** Sesión con forma activa a la que solo le falta la comprobación de los últimos 7 días. */
internal fun aiSessionNeedsReverification(
    session: com.gastos.domain.account.AccountSessionState,
    accountDeleted: Boolean = false,
    nowMs: Long = System.currentTimeMillis()
): Boolean = BillingManager.sessionNeedsReverification(session, accountDeleted, nowMs)

/**
 * Con una suscripción activa en Play pero sin vincular solo se ofrece «Vincular»:
 * lanzar otro checkout devolvería ITEM_ALREADY_OWNED o una compra duplicada. Si la sesión
 * existe pero está sin verificar, se ofrece reconectar, nunca comprar otra vez.
 */
internal fun aiIncludedPurchaseState(
    monthlyPrice: String?,
    annualPrice: String?,
    isPlayActive: Boolean,
    isLinked: Boolean,
    isSessionStale: Boolean = false,
    isDeviceUnlinked: Boolean = false,
    hasPendingPurchase: Boolean = false
): AiIncludedPurchaseState {
    val playUnlinked = isPlayActive && !isLinked
    val canBuy = !isLinked && !isPlayActive && !isSessionStale && !isDeviceUnlinked &&
        !hasPendingPurchase
    return AiIncludedPurchaseState(
        // Un móvil expulsado no debe comprar otra vez ni reintentar /status: la tarjeta
        // muestra «Recuperar este móvil» y llama a /session tras la confirmación.
        showLink = playUnlinked && !isSessionStale && !isDeviceUnlinked,
        showReconnect = isSessionStale && !isDeviceUnlinked,
        showPurchaseButtons = !playUnlinked && !isLinked && !isSessionStale && !isDeviceUnlinked,
        monthlyEnabled = monthlyPrice != null && canBuy,
        annualEnabled = annualPrice != null && canBuy
    )
}

/**
 * Texto único del diálogo de recuperación, compartido por Ajustes y Premium. Debe avisar de
 * que el móvil sustituido pierde el acceso, no solo de que entra en el puesto del más antiguo.
 */
internal const val DEVICE_RECOVERY_DIALOG_TEXT: String =
    "Este móvil sustituirá al que lleve más tiempo sin usarse, y ese móvil perderá el acceso " +
        "a la IA. Los otros dos seguirán vinculados."

/** «Ver planes» solo cuando falta el precio, no está cargando y el móvil no está expulsado. */
internal fun aiIncludedSeePlansVisible(
    monthlyPrice: String?,
    isPriceLoading: Boolean,
    isDeviceUnlinked: Boolean
): Boolean = monthlyPrice == null && !isPriceLoading && !isDeviceUnlinked

/**
 * Con `premium?focus=ai` la sección de IA Incluida va arriba, antes de la tarjeta Pro.
 * Sin foco se queda al final, como hasta ahora.
 */
internal fun premiumAiSectionAtTop(focusAiIncluded: Boolean, isAiIncludedEnabled: Boolean): Boolean =
    focusAiIncluded && isAiIncludedEnabled

/**
 * El checkout de Pro solo se ofrece cuando Play ya confirmó que no hay compra.
 * Con una compra guardada (aunque la verificación haya caducado) se restaura, no se compra.
 */
internal fun premiumBuyVisible(
    hasLifetimePro: Boolean,
    hasStoredLifetimePro: Boolean,
    isPurchaseStateKnown: Boolean,
    isBillingConnecting: Boolean,
    hasPrice: Boolean,
    staticFlow: Boolean
): Boolean = !staticFlow && !hasLifetimePro && !hasStoredLifetimePro &&
    isPurchaseStateKnown && !isBillingConnecting && hasPrice

/** Los estados que puede mostrar la cabecera de Premium. */
internal enum class PremiumPlanStatus { CHECKING, LIFETIME_PRO, AI_INCLUDED_PRO, AI_INCLUDED_STALE, NONE }

internal fun premiumPlanStatus(
    hasLifetimePro: Boolean,
    isAiSubscriptionActive: Boolean,
    isAiSessionLinked: Boolean,
    isAiSessionStale: Boolean = false,
    isPurchaseStateKnown: Boolean = true
): PremiumPlanStatus = when {
    // P1: una compra guardada no se pinta «Pro activo» hasta que Play responde.
    hasLifetimePro && !isPurchaseStateKnown -> PremiumPlanStatus.CHECKING
    hasLifetimePro -> PremiumPlanStatus.LIFETIME_PRO
    isAiSubscriptionActive || isAiSessionLinked -> PremiumPlanStatus.AI_INCLUDED_PRO
    isAiSessionStale -> PremiumPlanStatus.AI_INCLUDED_STALE
    else -> PremiumPlanStatus.NONE
}

/** A partir de 1,5× el chip «Recomendado» ocupa su propia línea para no partirse. */
internal fun aiIncludedBadgeOnOwnLine(fontScale: Float): Boolean = fontScale > 1.5f

@Composable
private fun RecommendedBadge() {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary
    ) {
        Text(
            text = "Recomendado",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
internal fun AiIncludedSection(
    monthlyPrice: String?,
    annualPrice: String?,
    isLaunchOffer: Boolean = false,
    isPlayActive: Boolean = false,
    isLinked: Boolean = false,
    isSessionStale: Boolean = false,
    isDeviceUnlinked: Boolean = false,
    hasPendingPurchase: Boolean = false,
    warning: String? = null,
    isPriceLoading: Boolean = false,
    highlightFocus: Boolean = false,
    onLink: () -> Unit = {},
    onReconnect: () -> Unit = {},
    onRecoverDevice: () -> Unit = {},
    onRetryPrices: () -> Unit = {},
    onActivate: (basePlanId: String) -> Unit
) {
    val purchaseState = aiIncludedPurchaseState(
        monthlyPrice = monthlyPrice,
        annualPrice = annualPrice,
        isPlayActive = isPlayActive,
        isLinked = isLinked,
        isSessionStale = isSessionStale,
        isDeviceUnlinked = isDeviceUnlinked,
        hasPendingPurchase = hasPendingPurchase
    )
    Card(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(
            if (highlightFocus) 2.dp else 1.dp,
            if (highlightFocus) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        ),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // A 200 % el chip no cabe junto al título y se partía en «Recomend/ado».
            // En ese tamaño baja a su propia línea; a 100 % se queda a la derecha como antes.
            if (aiIncludedBadgeOnOwnLine(LocalDensity.current.fontScale)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "IA Incluida",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    )
                    if (highlightFocus) RecommendedBadge()
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "IA Incluida",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    )
                    if (highlightFocus) RecommendedBadge()
                }
            }
            when {
                isDeviceUnlinked -> {
                    Text(
                        text = "Este móvil ya no está entre los 3 vinculados a tu IA. " +
                            "Recupéralo para volver a usarla.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    Button(
                        onClick = onRecoverDevice,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Recuperar este móvil", textAlign = TextAlign.Center) }
                }
                isSessionStale -> {
                    Text(
                        text = stringResource(R.string.premium_ai_session_stale_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = onReconnect,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text(stringResource(R.string.premium_ai_session_reconnect)) }
                }
                isLinked -> Text(
                    "Suscripción activa y vinculada. La IA usa la cuota gestionada sin configurar clave y también tienes todas las ventajas Pro: copia y fotos en tu Google Drive, Google Sheets, libro con NIF en Sheets, CSV y 6 turnos de chat (10 con tu clave y Pro).",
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
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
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
            if (monthlyPrice != null) {
                Text(
                    text = "Suscripción: $monthlyPrice",
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
                )
            } else if (isPriceLoading) {
                Text(
                    text = "Suscripción: cargando precio…",
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
                )
            } else if (aiIncludedSeePlansVisible(monthlyPrice, isPriceLoading, isDeviceUnlinked)) {
                // Quien ya paga no ve una invitación a contratar entre el aviso y su plan.
                TextButton(
                    onClick = onRetryPrices,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_see_plans),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Text(
                text = "150 escaneos/mes · 150 consultas/mes · Sin configurar clave",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                text = "Incluye todas las ventajas Pro mientras esté activa: copia automática y fotos en tu Google Drive, Google Sheets, libro con NIF en Sheets, CSV del resumen de IVA y 6 turnos de chat en IA Incluida (10 con tu clave y Pro).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "Se renueva cada mes o año. Cancela cuando quieras. Sin permanencia.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!isDeviceUnlinked) {
                warning?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
            if (hasPendingPurchase && purchaseState.showPurchaseButtons) {
                Text(
                    text = "Compra pendiente en Google Play. Los planes se activarán cuando Google la confirme; " +
                        "no se abrirá otro pago mientras tanto.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (purchaseState.showPurchaseButtons) {
                PriceLoadNotice(
                    isLoading = isPriceLoading,
                    hasPrice = monthlyPrice != null || annualPrice != null,
                    onRetry = onRetryPrices,
                    retryLabel = stringResource(R.string.settings_retry_ai_price)
                )
                if (monthlyPrice != null) {
                    Button(
                        onClick = { onActivate(BillingCatalog.AI_BASE_PLAN_MONTHLY) },
                        enabled = purchaseState.monthlyEnabled && !isPriceLoading,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Activar mensual · $monthlyPrice") }
                }
                if (annualPrice != null) {
                    OutlinedButton(
                        onClick = { onActivate(BillingCatalog.AI_BASE_PLAN_ANNUAL) },
                        enabled = purchaseState.annualEnabled && !isPriceLoading,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Activar anual · $annualPrice") }
                }
            }
        }
    }
}

/**
 * Nunca deja un botón de compra deshabilitado para siempre con «Consultando precio…»:
 * muestra un spinner legible y, si Play no responde o no devuelve el SKU, un reintento habilitado.
 */
@Composable
private fun PriceLoadNotice(
    isLoading: Boolean,
    hasPrice: Boolean,
    onRetry: () -> Unit,
    retryLabel: String = "Reintentar"
) {
    if (hasPrice) return
    if (isLoading) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            Text(
                text = "Cargando precio…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "No se pudo cargar el precio desde Google Play",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(
                onClick = onRetry,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text(retryLabel) }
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
