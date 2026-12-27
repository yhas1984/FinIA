package com.gastos.feature.settings

import android.app.Activity
import android.content.Context
import android.content.pm.ApplicationInfo
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.gastos.extension.SafeLog
import com.gastos.domain.account.AccountSessionState
import com.gastos.domain.account.AiSessionAccess
import com.gastos.domain.account.SubscriptionPurchase
import com.gastos.extension.runBestEffort
import com.gastos.repository.AccountPurchaseProvider
import com.gastos.repository.AccountSessionStore
import com.gastos.repository.PremiumStatusProvider
import com.gastos.repository.PremiumVerification
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BillingManager internal constructor(
    @ApplicationContext private val context: Context,
    private val acknowledgeScheduler: BillingAcknowledgeScheduler,
    private val entitlementClient: BillingEntitlementClient,
    private val prefs: BillingPreferences,
    /** Sesión IA verificada en este móvil: concede Pro aunque Play no tenga la compra local. */
    private val accountSessionStore: AccountSessionStore? = null
) : PurchasesUpdatedListener, BillingClientStateListener, PremiumStatusProvider, AccountPurchaseProvider {

    @Inject constructor(
        @ApplicationContext context: Context,
        acknowledgeScheduler: BillingAcknowledgeScheduler,
        entitlementClient: BillingEntitlementClient,
        accountSessionStore: AccountSessionStore
    ) : this(
        context,
        acknowledgeScheduler,
        entitlementClient,
        openBillingPreferences(
            openEncrypted = { createEncryptedBillingPreferences(context) },
            legacy = SharedPreferencesBillingPreferences(
                context.getSharedPreferences(LEGACY_BILLING_PREFS, Context.MODE_PRIVATE)
            ),
            fallback = ::InMemoryBillingPreferences
        ),
        accountSessionStore
    )

    companion object {
        private const val TAG = "BillingManager"
        private const val KEY_IS_PREMIUM = "is_premium"
        private const val KEY_PLAY_PREMIUM = "play_premium"
        private const val KEY_DEBUG_PREMIUM = "debug_premium"
        private const val KEY_SIGNED_GRANT = "signed_grant"
        private const val KEY_GRANT_SUBJECT = "grant_subject"
        private const val KEY_LAST_VERIFIED_AT = "last_verified_at"
        private const val KEY_LAST_SYNC_AT = "last_sync_at"
        private const val KEY_HAS_PENDING_PURCHASE = "has_pending_purchase"
        /** Pendiente de la suscripción IA, separada del pago único para que uno no borre el otro. */
        private const val KEY_AI_HAS_PENDING_PURCHASE = "ai_has_pending_purchase"
        /**
         * Marca de la concesión optimista de Pro cuando Play ya cobró pero el servidor
         * aún no ha verificado. Caduca sola: nunca sustituye a `last_verified_at`.
         */
        private const val KEY_UNVERIFIED_PLAY_PREMIUM_UNTIL = "unverified_play_premium_until"
        /** Token que ya consumió su única gracia optimista: no se rearma al caducar. */
        private const val KEY_OPTIMISTIC_GRACE_TOKEN = "optimistic_grace_token"
        /** Token que el servidor confirmó como revocado: Play no debe volver a concederlo. */
        private const val KEY_REVOKED_TOKEN = "revoked_purchase_token"
        /** Token que el servidor rechazó como inválido: no recibe gracia optimista. */
        private const val KEY_DENIED_TOKEN = "denied_purchase_token"
        /**
         * Marca local sin datos personales que impide reconectar con Play y volver a
         * guardar tokens después de borrar la cuenta, aunque el proceso se reinicie.
         */
        private const val KEY_ACCOUNT_DELETED = ACCOUNT_DELETED_PREF
        private const val KEY_ACK_TOKEN = "ack_token"
        private const val KEY_ACK_ATTEMPT = "ack_attempt"
        private const val KEY_ACK_NEXT_AT = "ack_next_at"
        private const val KEY_AI_ACTIVE = "ai_subscription_active"
        private const val KEY_AI_LAST_SYNC_AT = "last_ai_sync_at"
        private const val KEY_AI_BASE_PLAN = "ai_subscription_base_plan"
        private const val KEY_AI_ACK_TOKEN = "ai_ack_token"
        private const val KEY_AI_ACK_ATTEMPT = "ai_ack_attempt"
        private const val KEY_AI_ACK_NEXT_AT = "ai_ack_next_at"
        private const val AUTO_REFRESH_DEBOUNCE_MS = 5_000L
        private const val STALE_VERIFICATION_MS = 24L * 60L * 60L * 1000L
        private const val QUERY_PURCHASES_TIMEOUT_MS = 10_000L
        /** Una caché fría de Play puede devolver vacío una vez; la segunda consulta confirma. */
        private const val EMPTY_PURCHASE_RETRY_MS = 3_000L
        /**
         * Gracia del Pro optimista tras un cobro confirmado por Play mientras el servidor
         * no responde. Es corta y nunca renueva `last_verified_at`.
         */
        private const val OPTIMISTIC_PLAY_GRACE_MS = 24L * 60L * 60L * 1000L
        /** Si el servidor no verifica, se reintenta sin retirar el acceso dentro de la gracia. */
        private const val VERIFICATION_RETRY_MS = 30_000L
        private const val MAX_VERIFICATION_RETRIES = 3
        /**
         * Un checkout abierto no debe sufrir la reconexión de la consulta vacía.
         * Pasado este margen se considera abandonado y la reconexión vuelve a permitirse.
         */
        private const val PURCHASE_FLOW_TIMEOUT_MS = 5L * 60L * 1000L
        internal const val AI_CACHE_TTL_MS = AiSessionAccess.CACHE_TTL_MS
        const val PREMIUM_SKU = BillingCatalog.PREMIUM_PRODUCT_ID
        const val AI_SUBSCRIPTION_SKU = BillingCatalog.AI_SUBSCRIPTION_PRODUCT_ID

        internal fun resolvePremium(
            isDebugBuild: Boolean,
            playEntitled: Boolean,
            debugOverride: Boolean,
            aiSubscriptionActive: Boolean = false,
            sessionEntitled: Boolean = false
        ): Boolean {
            return playEntitled || aiSubscriptionActive || sessionEntitled ||
                (isDebugBuild && debugOverride)
        }

        /**
         * Fuente única de entitlement de la sesión IA: token verificado, sin relink pendiente,
         * con suscripción activa o modo gestionado heredado y con el estado reverificado dentro
         * de la ventana de 7 días. Un `account_deleted` lo anula todo.
         *
         * La caducidad del JWT de sesión (24 h) **no** limita Pro: solo obliga a renovar el token
         * para llamar a los endpoints `/v2/ai`. La vigencia real la marcan `finPeriodoPlay` (fin del periodo
         * pagado que devuelve el servidor) y la frescura de `lastStatusAtMs`. Un reloj hacia atrás
         * (timestamp futuro) nunca concede Pro.
         */
        internal fun sessionGrantsPro(
            session: AccountSessionState,
            accountDeleted: Boolean,
            nowMs: Long = System.currentTimeMillis()
        ): Boolean = AiSessionAccess.grantsPro(session, accountDeleted, nowMs)

        /**
         * La sesión tiene forma de suscripción vigente pero le falta una comprobación fresca
         * (sin timestamp, con más de 7 días o con reloj hacia atrás). La UI debe pedir reconexión,
         * no afirmar «activa y vinculada». Un periodo ya vencido no es «pendiente», es inactivo.
         */
        internal fun sessionNeedsReverification(
            session: AccountSessionState,
            accountDeleted: Boolean,
            nowMs: Long = System.currentTimeMillis()
        ): Boolean = AiSessionAccess.needsReverification(session, accountDeleted, nowMs)

        internal fun playPeriodEnded(raw: String?, nowMs: Long): Boolean =
            AiSessionAccess.playPeriodEnded(raw, nowMs)

        /**
         * Traduce el resultado de la comprobación fresca: si el estado local ya concede Pro, o
         * Play confirmó una compra, es ACTIVE; si Play respondió sin compra, INACTIVE; si no hubo
         * respuesta (timeout, sin cliente, cuenta sellada), UNVERIFIED.
         */
        internal fun resolvePremiumVerification(
            isPremium: Boolean,
            queryCompleted: Boolean
        ): PremiumVerification = when {
            isPremium -> PremiumVerification.ACTIVE
            queryCompleted -> PremiumVerification.INACTIVE
            else -> PremiumVerification.UNVERIFIED
        }

        /**
         * El flag local `ai_subscription_active` solo concede Pro durante 7 días desde la última
         * consulta **exitosa** de suscripciones a Play. Una consulta fallida no renueva la ventana.
         */
        internal fun aiCacheFresh(lastSyncAtMs: Long, nowMs: Long): Boolean =
            lastSyncAtMs > 0L && nowMs >= lastSyncAtMs &&
                nowMs - lastSyncAtMs <= AI_CACHE_TTL_MS

        internal fun resolveLifetimePro(
            isDebugBuild: Boolean,
            playEntitled: Boolean,
            debugOverride: Boolean
        ): Boolean = playEntitled || (isDebugBuild && debugOverride)

        internal fun nextAckDelayMillis(attempt: Int): Long = when (attempt.coerceAtLeast(0)) {
            0 -> 60_000L
            1 -> 5 * 60_000L
            2 -> 15 * 60_000L
            3 -> 60 * 60_000L
            4 -> 6 * 60 * 60_000L
            else -> 24 * 60 * 60_000L
        }

        internal fun buildVerificationNotice(playEntitled: Boolean, lastVerifiedAt: Long?, hasFailure: Boolean): String? {
            if (!hasFailure || !playEntitled) return null
            val verifiedAt = lastVerifiedAt ?: return "No se pudo verificar Premium con Google Play. Se conserva el acceso actual."
            return if (System.currentTimeMillis() - verifiedAt > STALE_VERIFICATION_MS) {
                "Premium sigue activo, pero Google Play no se pudo verificar desde hace tiempo. Abre la app con conexión para resincronizar."
            } else {
                "Premium sigue activo. Google Play no pudo verificarse ahora y FinAI conservará el acceso actual temporalmente."
            }
        }
    }

    /** Resultado de una consulta explícita a Play; [completed] separa «sin compra» de «sin respuesta». */
    data class AiSubscriptionQuery(
        val purchase: SubscriptionPurchase?,
        val completed: Boolean,
        val pending: Boolean = false
    )

    val isDebugBuild: Boolean = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    /**
     * Se lee de ambos almacenes: el cifrado puede no estar disponible (Keystore caído)
     * y el wipe local borra el heredado, así que el sello debe sobrevivir en el otro.
     */
    @Volatile private var accountDeleted: Boolean =
        prefs.getBoolean(KEY_ACCOUNT_DELETED, false) ||
            legacyPreferences().getBoolean(KEY_ACCOUNT_DELETED, false)
    private val legacyPremium = prefs.getBoolean(KEY_IS_PREMIUM, false)
    /**
     * P1: una marca antigua de `play_premium` no concede Pro por sí sola. Solo un grant
     * verificado o una gracia optimista de esta sesión pueden hacerlo; el resto se
     * confirma con la primera consulta a Play.
     */
    private var playEntitled: Boolean =
        (!entitlementClient.isRequired || entitlementClient.isEnabled) && cachedAccessValid()
    private var debugOverride: Boolean = prefs.getBoolean(KEY_DEBUG_PREMIUM, if (isDebugBuild) legacyPremium else false)
    private var isStartingConnection: Boolean = false
    private var lastAutomaticRefreshAt: Long = 0L
    private val initialAiActive = !accountDeleted &&
        prefs.getBoolean(KEY_AI_ACTIVE, false) &&
        aiCacheFresh(prefs.getLong(KEY_AI_LAST_SYNC_AT, 0L), System.currentTimeMillis())
    private val _hasLifetimePro = MutableStateFlow(
        !accountDeleted && resolveLifetimePro(isDebugBuild, playEntitled, debugOverride)
    )
    /** Pro de por vida: pago único o override de debug. No incluye la suscripción IA. */
    val hasLifetimePro: StateFlow<Boolean> = _hasLifetimePro.asStateFlow()
    /**
     * Compra de Pro guardada en este móvil, aunque su verificación haya caducado.
     * Mientras esté activa no se ofrece volver a comprar: se comprueba o se restaura.
     */
    private val _hasStoredLifetimePro = MutableStateFlow(
        !accountDeleted && (
            prefs.getBoolean(KEY_PLAY_PREMIUM, legacyPremium) ||
                prefs.getString(KEY_SIGNED_GRANT, null) != null
            )
    )
    override val hasStoredLifetimePro: StateFlow<Boolean> = _hasStoredLifetimePro.asStateFlow()
    /**
     * Play ya respondió si hay o no una compra. Arranca en false siempre: una compra
     * guardada no se presenta como activa hasta que Play responde en esta sesión.
     * Mientras sea false la UI no debe enseñar «Comprar Pro» ni «Pro activo».
     */
    private val _isPurchaseStateKnown = MutableStateFlow(false)
    override val isPurchaseStateKnown: StateFlow<Boolean> = _isPurchaseStateKnown.asStateFlow()
    private var premiumEmptyQueryStreak = 0
    private var premiumConfirmationPending = false
    /** Anula el reintento INAPP ya programado cuando otra vía resuelve la confirmación. */
    private var premiumConfirmationToken = 0L
    /**
     * Generación del estado de la suscripción IA. Se eleva al aplicar un PURCHASED,
     * al confirmar una ausencia y al borrar la cuenta. Una consulta lanzada antes
     * de esa elevación ya no puede reabrir, desactivar ni confirmar la suscripción.
     */
    private var aiStateGeneration = 0L
    // La IA se inicializa antes que Premium para que el primer valor ya incluya el acceso efectivo.
    private val _isAiSubscriptionActive = MutableStateFlow(initialAiActive)
    val isAiSubscriptionActive: StateFlow<Boolean> = _isAiSubscriptionActive.asStateFlow()
    private val _isPremium = MutableStateFlow(
        if (accountDeleted) false else resolvePremium(
            isDebugBuild = isDebugBuild,
            playEntitled = playEntitled,
            debugOverride = debugOverride,
            aiSubscriptionActive = initialAiActive,
            sessionEntitled = sessionGrantsProNow()
        )
    )
    override val isPremium: StateFlow<Boolean> = _isPremium.asStateFlow()
    private val _isPriceLoading = MutableStateFlow(true)
    val isPriceLoading: StateFlow<Boolean> = _isPriceLoading.asStateFlow()
    private val _productDetails = MutableStateFlow<ProductDetails?>(null)
    val productDetails: StateFlow<ProductDetails?> = _productDetails.asStateFlow()
    private val _aiProductDetails = MutableStateFlow<ProductDetails?>(null)
    private val _aiPlanOffers = MutableStateFlow<List<AiPlanOffer>>(emptyList())
    val aiPlanOffers: StateFlow<List<AiPlanOffer>> = _aiPlanOffers.asStateFlow()
    private val _aiSubscriptionPurchase = MutableStateFlow<SubscriptionPurchase?>(null)
    override val aiSubscriptionPurchase: StateFlow<SubscriptionPurchase?> = _aiSubscriptionPurchase.asStateFlow()
    private val _premiumPurchaseToken = MutableStateFlow<String?>(null)
    override val premiumPurchaseToken: StateFlow<String?> = _premiumPurchaseToken.asStateFlow()
    private val _isConnecting = MutableStateFlow(false)
    val isConnecting: StateFlow<Boolean> = _isConnecting.asStateFlow()
    private val _purchaseError = MutableStateFlow<String?>(null)
    val purchaseError: StateFlow<String?> = _purchaseError.asStateFlow()
    private val _hasPendingPurchase = MutableStateFlow(prefs.getBoolean(KEY_HAS_PENDING_PURCHASE, false))
    val hasPendingPurchase: StateFlow<Boolean> = _hasPendingPurchase.asStateFlow()
    /** Pendiente de la suscripción IA: ni el pago único ni su revocación lo tocan. */
    private val _hasAiPendingPurchase = MutableStateFlow(prefs.getBoolean(KEY_AI_HAS_PENDING_PURCHASE, false))
    val hasAiPendingPurchase: StateFlow<Boolean> = _hasAiPendingPurchase.asStateFlow()
    private val _billingNotice = MutableStateFlow<String?>(null)
    val billingNotice: StateFlow<String?> = _billingNotice.asStateFlow()
    private var billingClient: BillingClient? = null
    /** Checkout abierto: la reconexión de la consulta vacía debe esperar a que Play responda. */
    private var purchaseFlowActive = false
    private var purchaseFlowStartedAt = 0L
    /** Vacíos consecutivos de la consulta de suscripciones antes de soltar el pendiente de IA. */
    private var aiEmptyQueryStreak = 0
    /** Conexión donde se vio el primer vacío: el segundo debe llegar tras reconectar. */
    private var aiEmptyQueryConnectionGeneration = 0L
    /** Identificador de la conexión de Billing; cambia con cada setup correcto. */
    private var billingConnectionGeneration = 0L
    private var aiEmptyQueryReconnectScheduled = false
    private var aiEmptyQueryReconnectToken = 0L
    private var entitlementScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var verificationGeneration = 0L
    private var verificationToken: String? = null

    init {
        // Una cuenta borrada no debe reconectar, repoblar tokens ni mantener el
        // vigilante de expiración hasta que se rearme con un inicio de sesión.
        if (!accountDeleted) {
            startEntitlementWatch()
            observeAccountSession()
            refreshBillingNotice(hasFailure = false)
            startConnection()
            prefs.getString(KEY_ACK_TOKEN, null)?.let {
                acknowledgeScheduler.schedule(prefs.getLong(KEY_ACK_NEXT_AT, 0L) - System.currentTimeMillis())
            }
        } else {
            // Aunque queden claves antiguas, una cuenta sellada no expone Premium ni IA.
            playEntitled = false
            debugOverride = false
            _hasLifetimePro.value = false
            _hasStoredLifetimePro.value = false
            _isPurchaseStateKnown.value = true
            premiumEmptyQueryStreak = 0
            premiumConfirmationPending = false
            _isPremium.value = false
            _isAiSubscriptionActive.value = false
            _hasPendingPurchase.value = false
            _hasAiPendingPurchase.value = false
            aiEmptyQueryStreak = 0
            setAiSubscriptionPurchase(null)
            setPremiumPurchaseToken(null)
        }
    }

    private fun startEntitlementWatch() {
        entitlementScope.launch {
            while (true) {
                expireCachedAccess()
                delay(30_000L)
            }
        }
    }

    fun startConnection() {
        if (accountDeleted) return
        if (billingClient == null) {
            billingClient = BillingClient.newBuilder(context)
                .setListener(this)
                .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
                .enableAutoServiceReconnection()
                .build()
        }
        if (billingClient?.isReady == true || isStartingConnection) return
        isStartingConnection = true
        _isConnecting.value = true
        billingClient?.startConnection(this)
    }

    override fun onBillingSetupFinished(billingResult: BillingResult) {
        isStartingConnection = false
        _isConnecting.value = false
        if (accountDeleted) return
        if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
            SafeLog.d(TAG, "BillingClient conectado")
            // Una conexión nueva es la consulta distinta que confirma el vacío anterior:
            // la racha se conserva para que el siguiente vacío sí cuente.
            billingConnectionGeneration += 1
            cancelAiEmptyQueryReconnect()
            refreshNow(force = true)
        } else {
            _isPriceLoading.value = false
            SafeLog.e(TAG, "Error conectando billing: ${billingResult.responseCode}")
            _purchaseError.value = "No se pudo conectar con Google Play (código ${billingResult.responseCode})."
            refreshBillingNotice(hasFailure = playEntitled)
        }
    }

    override fun onBillingServiceDisconnected() {
        SafeLog.w(TAG, "BillingClient desconectado")
        isStartingConnection = false
        _isConnecting.value = false
        if (!accountDeleted) refreshBillingNotice(hasFailure = playEntitled)
    }

    fun refreshNow(force: Boolean = false) {
        if (accountDeleted) return
        val now = System.currentTimeMillis()
        if (!force && now - lastAutomaticRefreshAt < AUTO_REFRESH_DEBOUNCE_MS) return
        if (!force) lastAutomaticRefreshAt = now
        val client = billingClient
        if (client == null || !client.isReady) {
            startConnection()
            return
        }
        queryProductDetails()
        queryPurchases()
        retryPendingAcknowledgeIfDue(force = force)
        retryPendingAiAcknowledgeIfDue(force = force)
    }

    fun onAppResumed() {
        if (accountDeleted) return
        expireCachedAccess()
        refreshNow(force = false)
    }

    /**
     * P0: restaurar la compra guardada sin abrir un checkout. La usan las pantallas que
     * detectan un grant guardado sin confirmar (Datos, Premium).
     */
    override fun restorePremiumPurchase() {
        if (accountDeleted) return
        if (_hasLifetimePro.value || _hasStoredLifetimePro.value) {
            restoreLifetimePurchase()
        } else {
            refreshNow(force = true)
        }
    }

    fun queryProductDetails() {
        if (accountDeleted) return
        val client = billingClient ?: run {
            _isPriceLoading.value = false
            return
        }
        // Play Billing rechaza mezclar INAPP y SUBS en una sola petición.
        val groups = BillingCatalog.productQueryGroups().filterValues { it.isNotEmpty() }
        if (groups.isEmpty()) {
            _isPriceLoading.value = false
            return
        }
        _isPriceLoading.value = true
        val remaining = java.util.concurrent.atomic.AtomicInteger(groups.size)
        groups.forEach { (kind, productIds) ->
            val productType = when (kind) {
                BillingProductKind.INAPP -> BillingClient.ProductType.INAPP
                BillingProductKind.SUBS -> BillingClient.ProductType.SUBS
            }
            val params = QueryProductDetailsParams.newBuilder()
                .setProductList(
                    productIds.map { productId ->
                        QueryProductDetailsParams.Product.newBuilder()
                            .setProductId(productId)
                            .setProductType(productType)
                            .build()
                    }
                )
                .build()
            client.queryProductDetailsAsync(params) { result, queryResult ->
                try {
                    if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                        SafeLog.e(TAG, "Error consultando $productType: ${result.responseCode}")
                        return@queryProductDetailsAsync
                    }
                    val details = queryResult.productDetailsList
                    when (kind) {
                        BillingProductKind.INAPP -> {
                            _productDetails.value = details.firstOrNull { it.productId == PREMIUM_SKU }
                            if (_productDetails.value == null) {
                                SafeLog.w(TAG, "Producto $PREMIUM_SKU no encontrado en Play Console")
                            }
                        }
                        BillingProductKind.SUBS -> {
                            _aiProductDetails.value = details.firstOrNull { it.productId == AI_SUBSCRIPTION_SKU }
                            _aiPlanOffers.value = _aiProductDetails.value?.let(::planOffersFrom).orEmpty()
                            if (_aiPlanOffers.value.isEmpty()) {
                                SafeLog.w(TAG, "Suscripción $AI_SUBSCRIPTION_SKU sin planes base en Play Console")
                            }
                        }
                    }
                } finally {
                    if (remaining.decrementAndGet() == 0) _isPriceLoading.value = false
                }
            }
        }
    }

    /** Convierte las ofertas de Play en planes base con su `offerToken` para el checkout. */
    private fun planOffersFrom(details: ProductDetails): List<AiPlanOffer> =
        details.subscriptionOfferDetails.orEmpty()
            .filter { BillingCatalog.isValidBasePlan(it.basePlanId) }
            .groupBy { it.basePlanId }
            .mapNotNull { (basePlanId, offers) ->
                // Preferimos la oferta de lanzamiento si Play la devuelve; nunca inventamos precio.
                val offer = offers.firstOrNull { offer ->
                    offer.offerTags.any { it.equals("lanzamiento", ignoreCase = true) } ||
                        offer.offerId?.equals("lanzamiento", ignoreCase = true) == true
                } ?: offers.firstOrNull() ?: return@mapNotNull null
                val phases = offer.pricingPhases.pricingPhaseList.map { phase ->
                    AiPricePhase(
                        formattedPrice = phase.formattedPrice,
                        billingPeriod = phase.billingPeriod,
                        billingCycleCount = phase.billingCycleCount
                    )
                }
                AiPlanOffer(
                    basePlanId = basePlanId,
                    offerToken = offer.offerToken,
                    priceSummary = buildPriceSummary(phases),
                    formattedPrice = phases.firstOrNull()?.formattedPrice,
                    offerId = offer.offerId,
                    isLaunchOffer = offer.offerTags.any { it.equals("lanzamiento", ignoreCase = true) } ||
                        offer.offerId?.equals("lanzamiento", ignoreCase = true) == true,
                    pricingPhases = phases
                )
            }

    fun launchSubscriptionFlow(activity: Activity, basePlanId: String) {
        // Una suscripción IA pendiente no debe abrir un segundo checkout: Play podría
        // tratarlo como cambio de plan o duplicar la compra diferida.
        if (_hasAiPendingPurchase.value || _hasPendingPurchase.value) {
            _billingNotice.value =
                "Hay una compra pendiente en Google Play. Espera a que se confirme antes de intentar otra vez."
            return
        }
        // Si Play ya tiene la suscripción, se restaura en vez de abrir otro checkout.
        if (_isAiSubscriptionActive.value || _aiSubscriptionPurchase.value != null) {
            restoreAiSubscription()
            return
        }
        val client = billingClient
        if (client == null || !client.isReady) {
            _purchaseError.value = "Play Billing no está listo. Inténtalo de nuevo."
            startConnection()
            return
        }
        val offer = _aiPlanOffers.value.firstOrNull { it.basePlanId == basePlanId }
        if (offer == null) {
            _purchaseError.value = "No se pudo cargar el plan de IA. Verifica tu conexión."
            queryProductDetails()
            return
        }
        val details = queryAiProductDetails() ?: run {
            _purchaseError.value = "No se pudo cargar la suscripción de IA."
            queryProductDetails()
            return
        }
        prefs.putAll(mapOf(KEY_AI_BASE_PLAN to basePlanId))
        val params = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
            .setOfferToken(offer.offerToken)
            .build()
        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(params))
            .build()
        val result = client.launchBillingFlow(activity, flowParams)
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                _purchaseError.value = null
                markPurchaseFlowStarted()
            }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> restoreAiSubscription()
            else -> _purchaseError.value =
                "No se pudo iniciar la suscripción (código ${result.responseCode})."
        }
    }

    /** Play ya tiene la suscripción: se consulta y se vincula, nunca se muestra un error crudo. */
    private fun restoreAiSubscription() {
        _purchaseError.value = null
        _billingNotice.value = "Google Play ya tiene tu suscripción. Restaurando…"
        if (billingClient?.isReady == true) {
            querySubscriptionPurchases()
        } else {
            startConnection()
        }
    }

    private fun queryAiProductDetails(): ProductDetails? = _aiProductDetails.value

    fun launchBillingFlow(activity: Activity) {
        val client = billingClient
        val details = _productDetails.value
        if (_hasPendingPurchase.value) {
            _billingNotice.value = "Hay una compra pendiente en Google Play. Espera a que se confirme antes de intentar otra vez."
            return
        }
        // Una compra guardada (aunque la verificación haya caducado) nunca se vuelve a comprar.
        if (_hasLifetimePro.value || _hasStoredLifetimePro.value) {
            restoreLifetimePurchase()
            return
        }
        if (client == null || !client.isReady) {
            _purchaseError.value = "Play Billing no está listo. Inténtalo de nuevo."
            startConnection()
            return
        }
        if (details == null) {
            _purchaseError.value = "No se pudo cargar el producto. Verifica tu conexión."
            queryProductDetails()
            return
        }
        val productDetailsParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
            .build()
        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productDetailsParams))
            .build()
        val result = client.launchBillingFlow(activity, flowParams)
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                _purchaseError.value = null
                markPurchaseFlowStarted()
            }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> restoreLifetimePurchase()
            else -> _purchaseError.value = "No se pudo iniciar la compra (código ${result.responseCode})."
        }
    }

    private fun markPurchaseFlowStarted() {
        purchaseFlowActive = true
        purchaseFlowStartedAt = System.currentTimeMillis()
    }

    private fun clearPurchaseFlow() {
        purchaseFlowActive = false
        purchaseFlowStartedAt = 0L
    }

    /** Un checkout de Play sigue abierto y no conviene cortar su conexión. */
    private fun purchaseFlowInProgress(): Boolean =
        purchaseFlowActive &&
            System.currentTimeMillis() - purchaseFlowStartedAt in 0..PURCHASE_FLOW_TIMEOUT_MS

    /**
     * Play ya tiene el pago único. Se consulta la compra y se restaura sin enseñar
     * un código de error al usuario, que solo vería «ya es Pro» después de intentar pagar.
     */
    private fun restoreLifetimePurchase() {
        _purchaseError.value = null
        _billingNotice.value = "Google Play ya tiene tu compra Pro. Restaurando…"
        premiumEmptyQueryStreak = 0
        premiumConfirmationPending = false
        premiumConfirmationToken += 1
        _isPurchaseStateKnown.value = false
        if (billingClient?.isReady == true) {
            queryPurchases()
        } else {
            startConnection()
        }
    }

    override fun onPurchasesUpdated(billingResult: BillingResult, purchases: MutableList<Purchase>?) {
        // Play ya respondió al checkout (compra, cancelación o error): la ventana termina.
        clearPurchaseFlow()
        if (accountDeleted) {
            // Solo una compra confirmada por Play puede levantar el sello; abrir el
            // flujo de compra no es prueba de nada.
            val confirmed = billingResult.responseCode == BillingClient.BillingResponseCode.OK &&
                purchases?.any { it.purchaseState == Purchase.PurchaseState.PURCHASED } == true
            if (!confirmed || !rearmAfterAccountDeletion()) return
            startConnection()
        }
        when (billingResult.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                if (purchases.isNullOrEmpty()) {
                    queryPurchases()
                } else {
                    purchases.forEach { purchase ->
                        if (purchase.productsList.any { product -> product.productId == AI_SUBSCRIPTION_SKU }) {
                            handleAiSubscription(purchase)
                        } else {
                            handlePurchase(purchase)
                        }
                    }
                }
            }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                _purchaseError.value = null
                _billingNotice.value = "Google Play ya tiene tu compra. Restaurando…"
                queryPurchases()
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> {
                _purchaseError.value = "Compra cancelada."
                recoverPurchaseStateIfUnknown()
            }
            else -> {
                _purchaseError.value = "Error en la compra (código ${billingResult.responseCode})."
                recoverPurchaseStateIfUnknown()
            }
        }
    }

    /**
     * Si el reintento de la consulta vacía se saltó por un checkout, la cancelación o el
     * error de Play dejan el estado desconocido. Se relanza la consulta para no dejar
     * «Comprar Pro» oculto hasta que el usuario pulse Restaurar.
     */
    private fun recoverPurchaseStateIfUnknown() {
        if (!_isPurchaseStateKnown.value) {
            // La consulta de recuperación puede leer la misma caché fría que dejó el
            // primer vacío: empieza una racha nueva y anula el reintento anterior.
            premiumEmptyQueryStreak = 0
            premiumConfirmationPending = false
            premiumConfirmationToken += 1
            queryPurchases()
        }
    }

    fun queryPurchases() {
        if (accountDeleted) return
        val client = billingClient ?: return
        if (!client.isReady) return
        val generation = verificationGeneration
        // La respuesta solo vale para la conexión y la confirmación en las que nació.
        val queryToken = premiumConfirmationToken
        val queryConnection = billingConnectionGeneration
        val params = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()
        client.queryPurchasesAsync(params) { result, purchasesList ->
            if (!isCallbackAllowed(generation)) return@queryPurchasesAsync
            // Token y conexión solo invalidan un vacío o un error: una compra PURCHASED
            // o PENDING sigue siendo evidencia real aunque la consulta haya quedado vieja.
            val stale = queryConnection != billingConnectionGeneration ||
                queryToken != premiumConfirmationToken
            if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                // Un error viejo no puede pisar el estado de la conexión nueva.
                if (stale) return@queryPurchasesAsync
                SafeLog.w(TAG, "No se pudieron consultar compras: ${result.responseCode}")
                updateLastSyncAt()
                // Sin respuesta no se puede afirmar que no hay compra, pero la UI no debe
                // quedarse girando en «Comprobando»: estado guardado o error con reintento.
                if (!_isPurchaseStateKnown.value) {
                    if (_hasStoredLifetimePro.value) {
                        // Hay una compra guardada que impide ofrecer «Comprar»: la UI puede
                        // mostrar el estado guardado y dejar de girar sin afirmar ausencia.
                        // Si el grant firmado sigue vigente, se conserva el Pro offline.
                        if (!playEntitled && verifiedAccessValid()) {
                            setPlayEntitled(true, verified = false)
                        }
                        _isPurchaseStateKnown.value = true
                    } else {
                        _purchaseError.value =
                            "No se pudo comprobar tu compra en Google Play. Revisa tu conexión e inténtalo de nuevo."
                    }
                }
                refreshBillingNotice(hasFailure = true)
                querySubscriptionPurchases()
                return@queryPurchasesAsync
            }
            _purchaseError.value = null
            if (!stale) updateLastSyncAt()
            val matching = purchasesList.filter { it.productsList.any { product -> product.productId == PREMIUM_SKU } }
            val purchased = matching.firstOrNull { it.purchaseState == Purchase.PurchaseState.PURCHASED }
            val pending = matching.firstOrNull { it.purchaseState == Purchase.PurchaseState.PENDING }
            when {
                purchased != null -> {
                    premiumEmptyQueryStreak = 0
                    _isPurchaseStateKnown.value = true
                    handlePurchase(purchased)
                }
                pending != null -> {
                    premiumEmptyQueryStreak = 0
                    // El pendiente ya está confirmado: no hace falta reconectar por la ventana vacía.
                    premiumConfirmationPending = false
                    _isPurchaseStateKnown.value = true
                    setPendingPurchase(true)
                }
                else -> handleEmptyPremiumQuery(generation, queryToken, queryConnection)
            }
            // La conexión nueva lanza su propia consulta de suscripciones.
            if (!stale) querySubscriptionPurchases()
        }
    }

    /**
     * Play puede devolver una lista vacía con la caché fría aunque la compra exista.
     * La primera ausencia solo programa una segunda consulta; se revoca cuando la
     * ausencia se confirma. Mientras tanto se conserva el acceso y la compra guardada.
     */
    private fun handleEmptyPremiumQuery(generation: Long, queryToken: Long, queryConnection: Long) {
        if (!isCallbackAllowed(generation)) return
        // Una respuesta lanzada antes de reconectar o de rearmar la racha no cuenta.
        if (queryToken != premiumConfirmationToken) return
        if (queryConnection != billingConnectionGeneration) return
        if (premiumConfirmationPending) return
        premiumEmptyQueryStreak += 1
        if (premiumEmptyQueryStreak >= 2) {
            _isPurchaseStateKnown.value = true
            revokePremium()
            return
        }
        premiumConfirmationPending = true
        _isPurchaseStateKnown.value = false
        _billingNotice.value = "Comprobando tu compra en Google Play…"
        val confirmationToken = ++premiumConfirmationToken
        entitlementScope.launch {
            delay(EMPTY_PURCHASE_RETRY_MS)
            // Otra consulta (por ejemplo, la recuperación tras cancelar) ya rearmó la racha.
            if (confirmationToken != premiumConfirmationToken) return@launch
            // Invalida cualquier consulta anterior que responda después de esta reconexión.
            premiumConfirmationToken += 1
            premiumConfirmationPending = false
            if (!isCallbackAllowed(generation)) return@launch
            // Un checkout abierto no debe perder su conexión: Play responderá por su callback.
            if (purchaseFlowInProgress()) return@launch
            // Otra reconexión ya está en marcha: su refresco consultará INAPP y SUBS.
            if (isStartingConnection) return@launch
            // Reconectar fuerza una consulta nueva; dos vacíos de la misma caché no confirman nada.
            val client = billingClient
            if (client == null) {
                startConnection()
            } else {
                client.endConnection()
                billingClient = null
                isStartingConnection = false
                startConnection()
            }
        }
    }

    /**
     * Consulta Play y espera la respuesta para que «Vincular» no compita con el refresco
     * automático: con Play cargando, `retryLink` leía una compra todavía nula.
     */
    suspend fun refreshAndAwaitPurchase(timeoutMillis: Long = 10_000L): SubscriptionPurchase? =
        refreshAndAwaitSubscriptionQuery(timeoutMillis).purchase

    /**
     * Igual que [refreshAndAwaitPurchase], pero distingue «Play no tiene suscripción» de
     * «no se pudo consultar Play». El arranque no debe borrar una sesión válida por un
     * corte transitorio de red o de servicio.
     */
    suspend fun refreshAndAwaitSubscriptionQuery(timeoutMillis: Long = 10_000L): AiSubscriptionQuery {
        if (accountDeleted) {
            return AiSubscriptionQuery(_aiSubscriptionPurchase.value, completed = false)
        }
        val generation = verificationGeneration
        val client = awaitBillingClient()
            ?: return AiSubscriptionQuery(_aiSubscriptionPurchase.value, completed = false)
        // La respuesta solo vale para la conexión y el estado en los que nació la consulta.
        val queryConnection = billingConnectionGeneration
        val queryStateGeneration = aiStateGeneration
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.SUBS)
            .build()
        val response = withTimeoutOrNull(timeoutMillis) {
            suspendCancellableCoroutine<Pair<BillingResult, List<Purchase>>> { continuation ->
                client.queryPurchasesAsync(params) { result, purchases ->
                    if (continuation.isActive) continuation.resume(result to purchases)
                }
                continuation.invokeOnCancellation { }
            }
        }
        if (!isCallbackAllowed(generation)) {
            return AiSubscriptionQuery(_aiSubscriptionPurchase.value, completed = false)
        }
        val current = queryConnection == billingConnectionGeneration &&
            queryStateGeneration == aiStateGeneration
        if (response == null || response.first.responseCode != BillingClient.BillingResponseCode.OK) {
            // Una consulta fallida rompe la racha, pero solo si sigue siendo la vigente:
            // un error viejo no puede retrasar la confirmación de la conexión nueva.
            if (current) aiEmptyQueryStreak = 0
            return AiSubscriptionQuery(_aiSubscriptionPurchase.value, completed = false)
        }
        // La respuesta puede ser vieja: un positivo sigue siendo evidencia y se procesa,
        // pero solo una respuesta vigente renueva la ventana de sincronización de IA.
        if (current) markAiSync()
        val pending = queryStateGeneration == aiStateGeneration && response.second.any {
            it.productsList.any { product -> product.productId == AI_SUBSCRIPTION_SKU } &&
                it.purchaseState == Purchase.PurchaseState.PENDING
        }
        handleSubscriptionPurchases(response.second, queryConnection, queryStateGeneration)
        return AiSubscriptionQuery(_aiSubscriptionPurchase.value, completed = current, pending = pending)
    }

    /** Consulta las suscripciones activas; el vínculo con la cuenta lo hace `/v2`. */
    private fun querySubscriptionPurchases() {
        if (accountDeleted) return
        val client = billingClient ?: return
        if (!client.isReady) return
        val generation = verificationGeneration
        val queryConnection = billingConnectionGeneration
        val queryStateGeneration = aiStateGeneration
        val params = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build()
        client.queryPurchasesAsync(params) { result, purchasesList ->
            if (!isCallbackAllowed(generation)) return@queryPurchasesAsync
            val current = queryConnection == billingConnectionGeneration &&
                queryStateGeneration == aiStateGeneration
            if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                SafeLog.w(TAG, "No se pudieron consultar suscripciones: ${result.responseCode}")
                // Solo un error vigente rompe la racha; uno viejo no retrasa la confirmación.
                if (current) aiEmptyQueryStreak = 0
                return@queryPurchasesAsync
            }
            if (current) markAiSync()
            handleSubscriptionPurchases(purchasesList, queryConnection, queryStateGeneration)
        }
    }

    internal fun handleSubscriptionPurchases(
        purchasesList: List<Purchase>,
        queryConnection: Long = billingConnectionGeneration,
        queryStateGeneration: Long = aiStateGeneration
    ) {
        if (accountDeleted) return
        // Una respuesta lanzada antes del último positivo o de la última ausencia ya no
        // puede reabrir ni desactivar la suscripción, aunque su compra sea válida.
        if (queryStateGeneration != aiStateGeneration) return
        val matching = purchasesList.filter { it.productsList.any { product -> product.productId == AI_SUBSCRIPTION_SKU } }
        val purchased = matching.firstOrNull { it.purchaseState == Purchase.PurchaseState.PURCHASED }
        val pending = matching.firstOrNull { it.purchaseState == Purchase.PurchaseState.PENDING }
        when {
            purchased != null -> {
                // Un PURCHASED de una consulta vigente es evidencia real y eleva la
                // generación para que una respuesta anterior no lo pise.
                aiEmptyQueryStreak = 0
                handleAiSubscription(purchased)
            }
            pending != null -> {
                // Un PENDING anterior a la compra del mismo token no puede volver a
                // marcar pendiente ni retirar el acceso que Play ya confirmó.
                if (isActiveAiSubscriptionToken(pending.purchaseToken)) return
                // Compra PENDING: se muestra como pendiente y no como activa/vinculada.
                aiEmptyQueryStreak = 0
                setAiPendingPurchase(true)
                setAiSubscriptionPurchase(null)
                setAiSubscriptionActive(false)
            }
            else -> {
                // Un callback de la conexión anterior no puede mover la racha ni soltar
                // el pendiente; solo un vacío viejo necesita la guarda.
                if (queryConnection != billingConnectionGeneration) return
                // Una caché fría puede devolver vacío aunque la suscripción exista. Solo
                // confirma la ausencia un vacío posterior a una conexión nueva; dos vacíos
                // de la misma conexión no sueltan el pendiente ni reabren el checkout.
                if (_hasAiPendingPurchase.value) {
                    confirmEmptyAiSubscriptionQuery(queryConnection)
                } else {
                    aiEmptyQueryStreak = 0
                    cancelAiEmptyQueryReconnect()
                }
                setAiSubscriptionPurchase(null)
                setAiSubscriptionActive(false)
                clearAiAckRetryState()
            }
        }
    }

    private fun isActiveAiSubscriptionToken(token: String): Boolean =
        _isAiSubscriptionActive.value && _aiSubscriptionPurchase.value?.purchaseToken == token

    /**
     * Solo un vacío observado en una conexión distinta a la del primero confirma que
     * Play ya no tiene la suscripción. La primera ausencia programa una reconexión;
     * mientras llega, el pendiente sigue bloqueando un segundo checkout.
     */
    private fun confirmEmptyAiSubscriptionQuery(connection: Long) {
        when {
            aiEmptyQueryStreak == 0 -> {
                aiEmptyQueryStreak = 1
                aiEmptyQueryConnectionGeneration = connection
                scheduleAiEmptyQueryReconnect()
            }
            connection != aiEmptyQueryConnectionGeneration -> {
                aiEmptyQueryStreak = 0
                cancelAiEmptyQueryReconnect()
                // La ausencia confirmada eleva el estado: un PURCHASED anterior no reabre.
                aiStateGeneration += 1
                setAiPendingPurchase(false)
            }
            else -> scheduleAiEmptyQueryReconnect()
        }
    }

    /** Fuerza una consulta nueva; dos vacíos de la misma caché no confirman nada. */
    private fun scheduleAiEmptyQueryReconnect() {
        if (accountDeleted || aiEmptyQueryReconnectScheduled) return
        aiEmptyQueryReconnectScheduled = true
        val reconnectToken = ++aiEmptyQueryReconnectToken
        val generation = verificationGeneration
        entitlementScope.launch {
            delay(EMPTY_PURCHASE_RETRY_MS)
            if (reconnectToken != aiEmptyQueryReconnectToken) return@launch
            aiEmptyQueryReconnectScheduled = false
            if (!isCallbackAllowed(generation)) return@launch
            if (!_hasAiPendingPurchase.value) return@launch
            // Un checkout abierto no debe perder su conexión: Play responderá por su callback.
            if (purchaseFlowInProgress()) return@launch
            // Otra reconexión ya está en marcha: su refresco consultará INAPP y SUBS.
            if (isStartingConnection) return@launch
            val client = billingClient
            if (client == null) {
                startConnection()
            } else {
                client.endConnection()
                billingClient = null
                isStartingConnection = false
                startConnection()
            }
        }
    }

    /** Anula el reintento de suscripciones; una conexión nueva o un PENDING lo reemplazan. */
    private fun cancelAiEmptyQueryReconnect() {
        aiEmptyQueryReconnectToken += 1
        aiEmptyQueryReconnectScheduled = false
    }

    private fun handleAiSubscription(purchase: Purchase) {
        if (accountDeleted) return
        when (purchase.purchaseState) {
            Purchase.PurchaseState.PENDING -> {
                // Un PENDING del token ya comprado no puede volver a marcar pendiente.
                if (!isActiveAiSubscriptionToken(purchase.purchaseToken)) setAiPendingPurchase(true)
            }
            Purchase.PurchaseState.PURCHASED -> {
                setAiPendingPurchase(false)
                val basePlanId = prefs.getString(KEY_AI_BASE_PLAN, null)
                    ?.takeIf(BillingCatalog::isValidBasePlan)
                setAiSubscriptionActive(true)
                setAiSubscriptionPurchase(
                    SubscriptionPurchase(
                        purchaseToken = purchase.purchaseToken,
                        productId = AI_SUBSCRIPTION_SKU,
                        basePlanId = basePlanId
                    )
                )
                if (!purchase.isAcknowledged) {
                    // El Worker también hace ack; esto evita el reembolso a los 3 días si falla.
                    scheduleAiAckRetry(
                        purchase.purchaseToken,
                        attempt = 0,
                        nextAt = System.currentTimeMillis()
                    )
                    retryPendingAiAcknowledgeIfDue(force = true)
                }
                // Una compra aplicada eleva el estado: las consultas anteriores ya no valen.
                aiStateGeneration += 1
            }
        }
    }

    private fun setAiSubscriptionActive(active: Boolean) {
        if (accountDeleted) return
        if (active) markAiSync()
        prefs.putAll(mapOf(KEY_AI_ACTIVE to active))
        _isAiSubscriptionActive.value = active
        refreshPremiumState()
    }

    /** Solo una consulta de suscripciones con respuesta OK puede renovar la ventana de 7 días. */
    private fun markAiSync(nowMs: Long = System.currentTimeMillis()) {
        if (accountDeleted) return
        prefs.putAll(mapOf(KEY_AI_LAST_SYNC_AT to nowMs))
    }

    /**
     * Los callbacks de Play pueden llegar mientras el borrado corre en otro hilo.
     * Un valor no nulo nunca repuebla estado tras el sello; los resets a null sí pasan.
     */
    private fun setAiSubscriptionPurchase(value: SubscriptionPurchase?) {
        if (accountDeleted && value != null) return
        _aiSubscriptionPurchase.value = value
    }

    private fun setPremiumPurchaseToken(value: String?) {
        if (accountDeleted && value != null) return
        _premiumPurchaseToken.value = value
    }

    private fun handlePurchase(purchase: Purchase) {
        if (accountDeleted) return
        when (purchase.purchaseState) {
            Purchase.PurchaseState.PENDING -> {
                invalidateVerification()
                setPendingPurchase(true)
                expireCachedAccess()
            }
            Purchase.PurchaseState.PURCHASED -> {
                setPendingPurchase(false)
                premiumEmptyQueryStreak = 0
                premiumConfirmationPending = false
                premiumConfirmationToken += 1
                _isPurchaseStateKnown.value = true
                // Play ya confirmó la compra: aunque el servidor tarde, no se vuelve a ofrecer comprar.
                _hasStoredLifetimePro.value = true
                setPremiumPurchaseToken(purchase.purchaseToken)
                // Un token que el servidor ya revocó no recupera acceso aunque Play
                // siga devolviéndolo por no haber propagado el reembolso.
                if (isRevokedToken(purchase.purchaseToken)) {
                    revokePremium()
                    return
                }
                clearForeignPurchaseMarkers(purchase.purchaseToken)
                // Play confirmó el cobro: Pro optimista acotado mientras el servidor verifica.
                // La gracia es única por token y no se rearma al caducar.
                val grantedOptimisticGrace =
                    restoreOrGrantOptimisticAccess(purchase.purchaseToken)
                if (grantedOptimisticGrace) {
                    _purchaseError.value = null
                    _billingNotice.value = "Pago recibido. Verificando la compra con FinAI…"
                }
                val generation = ++verificationGeneration
                verificationToken = purchase.purchaseToken
                if (entitlementClient.isEnabled) {
                    verifyLifetimePurchase(purchase.purchaseToken, generation, attempt = 0)
                } else if (entitlementClient.isRequired) {
                    setPlayEntitled(false, verified = false)
                    _purchaseError.value = "Premium no está disponible hasta configurar el servidor de verificación."
                } else {
                    setPlayEntitled(true, verified = true)
                    _billingNotice.value = null
                }
                if (purchase.isAcknowledged) {
                    clearAckRetryState()
                    refreshBillingNotice(hasFailure = false)
                } else {
                    scheduleAckRetry(purchase.purchaseToken, attempt = 0, nextAt = System.currentTimeMillis())
                    retryPendingAcknowledgeIfDue(force = true)
                }
            }
        }
    }

    /**
     * Verificación de servidor de la compra de por vida. Solo un `Revoked` retira el Pro
     * optimista; un fallo transitorio conserva el acceso acotado y reintenta sin renovar
     * la fecha verificada.
     */
    private fun verifyLifetimePurchase(token: String, generation: Long, attempt: Int) {
        entitlementScope.launch {
            val result = entitlementClient.verifyPurchase(PREMIUM_SKU, token)
            if (!isCurrentVerification(generation, token)) return@launch
            when (result) {
                is EntitlementVerification.Valid -> {
                    // El servidor validó este token: las marcas de revocado/rechazado sobran.
                    if (isRevokedToken(token)) prefs.removeAll(setOf(KEY_REVOKED_TOKEN))
                    if (isDeniedToken(token)) prefs.removeAll(setOf(KEY_DENIED_TOKEN))
                    prefs.putAll(
                        mapOf(
                            KEY_SIGNED_GRANT to result.token,
                            KEY_GRANT_SUBJECT to result.purchaseHash
                        )
                    )
                    setPlayEntitled(true, verified = true)
                    _billingNotice.value = null
                    refreshBillingNotice(hasFailure = false)
                }
                EntitlementVerification.Revoked -> {
                    _billingNotice.value = null
                    revokePremium(revokedToken = token)
                }
                EntitlementVerification.Invalid -> {
                    // Un 401/rechazo no es un corte de red: no reintenta ni mantiene la gracia.
                    _billingNotice.value = null
                    denyOptimisticAccess(token)
                }
                EntitlementVerification.Unavailable -> {
                    if (attempt < MAX_VERIFICATION_RETRIES) {
                        // Solo se anuncia el cobro pendiente de verificar si se concedió
                        // una gracia para este token y sigue vigente; un refresco fallido
                        // de un usuario ya verificado no debe parecer una compra nueva.
                        if (prefs.getLong(KEY_LAST_VERIFIED_AT, 0L) <= 0L &&
                            prefs.getString(KEY_OPTIMISTIC_GRACE_TOKEN, null) == token &&
                            optimisticGraceValid()
                        ) {
                            _billingNotice.value =
                                "Pago recibido. No se pudo verificar aún con FinAI; se reintentará automáticamente."
                        }
                        delay(VERIFICATION_RETRY_MS * (attempt + 1))
                        if (!isCurrentVerification(generation, token)) return@launch
                        verifyLifetimePurchase(token, generation, attempt + 1)
                    } else {
                        // La gracia optimista sigue vigente hasta su caducidad; la UI lo explica.
                        refreshBillingNotice(hasFailure = true)
                    }
                }
            }
        }
    }

    private fun retryPendingAcknowledgeIfDue(force: Boolean) {
        if (accountDeleted) return
        val client = billingClient ?: return
        if (!client.isReady) return
        val token = prefs.getString(KEY_ACK_TOKEN, null) ?: return
        val attempt = prefs.getInt(KEY_ACK_ATTEMPT, 0)
        val nextAt = prefs.getLong(KEY_ACK_NEXT_AT, 0L)
        if (!force && System.currentTimeMillis() < nextAt) return
        val generation = verificationGeneration
        val params = AcknowledgePurchaseParams.newBuilder().setPurchaseToken(token).build()
        client.acknowledgePurchase(params) { result ->
            if (!isCallbackAllowed(generation)) return@acknowledgePurchase
            when (result.responseCode) {
                BillingClient.BillingResponseCode.OK -> {
                    clearAckRetryState()
                    refreshBillingNotice(hasFailure = false)
                }
                BillingClient.BillingResponseCode.ITEM_NOT_OWNED -> {
                    clearAckRetryState()
                    queryPurchases()
                }
                BillingClient.BillingResponseCode.ERROR,
                BillingClient.BillingResponseCode.SERVICE_DISCONNECTED,
                BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE,
                BillingClient.BillingResponseCode.NETWORK_ERROR -> {
                    val nextAttempt = attempt + 1
                    scheduleAckRetry(token, nextAttempt, System.currentTimeMillis() + nextAckDelayMillis(attempt))
                    _billingNotice.value = "La compra está activa, pero Google Play aún no la ha confirmado. FinAI lo reintentará automáticamente."
                }
                else -> {
                    val nextAttempt = attempt + 1
                    scheduleAckRetry(token, nextAttempt, System.currentTimeMillis() + nextAckDelayMillis(attempt))
                    _billingNotice.value = "La compra está activa, pero Google Play aún no la ha confirmado. FinAI lo reintentará automáticamente."
                }
            }
        }
    }

    private fun retryPendingAiAcknowledgeIfDue(force: Boolean) {
        if (accountDeleted) return
        val client = billingClient ?: return
        if (!client.isReady) return
        val token = prefs.getString(KEY_AI_ACK_TOKEN, null) ?: return
        val attempt = prefs.getInt(KEY_AI_ACK_ATTEMPT, 0)
        val nextAt = prefs.getLong(KEY_AI_ACK_NEXT_AT, 0L)
        if (!force && System.currentTimeMillis() < nextAt) return
        val generation = verificationGeneration
        val params = AcknowledgePurchaseParams.newBuilder().setPurchaseToken(token).build()
        client.acknowledgePurchase(params) { result ->
            if (!isCallbackAllowed(generation)) return@acknowledgePurchase
            when (result.responseCode) {
                BillingClient.BillingResponseCode.OK -> {
                    clearAiAckRetryState()
                }
                BillingClient.BillingResponseCode.ITEM_NOT_OWNED -> {
                    clearAiAckRetryState()
                    querySubscriptionPurchases()
                }
                else -> {
                    val nextAttempt = attempt + 1
                    scheduleAiAckRetry(
                        token,
                        nextAttempt,
                        System.currentTimeMillis() + nextAckDelayMillis(attempt)
                    )
                }
            }
        }
    }

    private fun scheduleAiAckRetry(token: String, attempt: Int, nextAt: Long) {
        if (accountDeleted) return
        prefs.putAll(
            mapOf(
                KEY_AI_ACK_TOKEN to token,
                KEY_AI_ACK_ATTEMPT to attempt,
                KEY_AI_ACK_NEXT_AT to nextAt
            )
        )
        acknowledgeScheduler.schedule(nextAt - System.currentTimeMillis())
    }

    private fun clearAiAckRetryState() {
        if (accountDeleted) return
        prefs.removeAll(setOf(KEY_AI_ACK_TOKEN, KEY_AI_ACK_ATTEMPT, KEY_AI_ACK_NEXT_AT))
    }

    private suspend fun processPendingAiAcknowledge() {
        if (accountDeleted) return
        val token = prefs.getString(KEY_AI_ACK_TOKEN, null) ?: return
        val generation = verificationGeneration
        val client = awaitBillingClient()
        if (!isCallbackAllowed(generation)) return
        if (client == null) {
            val attempt = prefs.getInt(KEY_AI_ACK_ATTEMPT, 0)
            scheduleAiAckRetry(token, attempt + 1, System.currentTimeMillis() + nextAckDelayMillis(attempt))
            return
        }
        val result = withTimeoutOrNull(20_000L) {
            suspendCancellableCoroutine<BillingResult> { continuation ->
                client.acknowledgePurchase(
                    AcknowledgePurchaseParams.newBuilder().setPurchaseToken(token).build()
                ) { billingResult ->
                    if (continuation.isActive) continuation.resume(billingResult)
                }
                continuation.invokeOnCancellation { }
            }
        }
        if (!isCallbackAllowed(generation)) return
        if (result == null || result.responseCode != BillingClient.BillingResponseCode.OK) {
            if (result?.responseCode == BillingClient.BillingResponseCode.ITEM_NOT_OWNED) {
                clearAiAckRetryState()
                return
            }
            val attempt = prefs.getInt(KEY_AI_ACK_ATTEMPT, 0)
            scheduleAiAckRetry(token, attempt + 1, System.currentTimeMillis() + nextAckDelayMillis(attempt))
        } else {
            clearAiAckRetryState()
        }
    }

    private fun revokePremium(revokedToken: String? = null) {
        if (accountDeleted) return
        setPremiumPurchaseToken(null)
        prefs.removeAll(
            setOf(
                KEY_SIGNED_GRANT,
                KEY_GRANT_SUBJECT,
                KEY_LAST_VERIFIED_AT,
                KEY_UNVERIFIED_PLAY_PREMIUM_UNTIL,
                KEY_OPTIMISTIC_GRACE_TOKEN
            )
        )
        if (revokedToken != null) prefs.putAll(mapOf(KEY_REVOKED_TOKEN to revokedToken))
        invalidateVerification()
        clearAckRetryState()
        // Solo el pendiente del pago único: el de la suscripción IA se gestiona aparte.
        setPendingPurchase(false)
        premiumEmptyQueryStreak = 0
        premiumConfirmationPending = false
        premiumConfirmationToken += 1
        _hasStoredLifetimePro.value = false
        _isPurchaseStateKnown.value = true
        setPlayEntitled(false, verified = false)
        refreshBillingNotice(hasFailure = false)
    }

    /**
     * El servidor rechazó el token (`Invalid`). No concede ni rearma la gracia; si había
     * un grant verificado lo conserva sin renovarlo, y si no lo había retira el Pro.
     * La marca de token rechazado impide que la siguiente consulta de Play lo readmita.
     */
    private fun denyOptimisticAccess(token: String) {
        if (accountDeleted) return
        val hadVerifiedGrant = verifiedAccessValid()
        prefs.removeAll(setOf(KEY_UNVERIFIED_PLAY_PREMIUM_UNTIL))
        prefs.putAll(mapOf(KEY_DENIED_TOKEN to token))
        if (hadVerifiedGrant) {
            if (!playEntitled) setPlayEntitled(true, verified = false)
            refreshBillingNotice(hasFailure = true)
        } else {
            revokePremium()
        }
    }

    private fun invalidateVerification() {
        verificationGeneration += 1
        verificationToken = null
    }

    private fun isCurrentVerification(generation: Long, purchaseToken: String): Boolean =
        verificationGeneration == generation && verificationToken == purchaseToken

    private fun isCallbackAllowed(generation: Long): Boolean =
        !accountDeleted && verificationGeneration == generation

    private fun optimisticGraceValid(nowMs: Long = System.currentTimeMillis()): Boolean {
        val until = prefs.getLong(KEY_UNVERIFIED_PLAY_PREMIUM_UNTIL, 0L)
        return until > nowMs && until - nowMs <= OPTIMISTIC_PLAY_GRACE_MS
    }

    /** Grant firmado del servidor, sin contar la gracia optimista de Play. */
    private fun verifiedAccessValid(): Boolean {
        val verifiedAt = prefs.getLong(KEY_LAST_VERIFIED_AT, 0L)
        val token = prefs.getString(KEY_SIGNED_GRANT, null)
        val expiresAt = if (token != null) {
            entitlementClient.validateStoredGrant(token, PREMIUM_SKU, prefs.getString(KEY_GRANT_SUBJECT, "").orEmpty())
                ?: return false
        } else null // Upgrade: a dated legacy verification keeps only its original remaining window.
        return PremiumAccessPolicy.isValid(verifiedAt, expiresAt, System.currentTimeMillis())
    }

    private fun cachedAccessValid(): Boolean =
        optimisticGraceValid() || verifiedAccessValid()

    private fun isRevokedToken(token: String): Boolean =
        prefs.getString(KEY_REVOKED_TOKEN, null) == token

    private fun isDeniedToken(token: String): Boolean =
        prefs.getString(KEY_DENIED_TOKEN, null) == token

    /** Un token nuevo tira las marcas del anterior; el mismo token las conserva. */
    private fun clearForeignPurchaseMarkers(token: String) {
        if (!isRevokedToken(token)) prefs.removeAll(setOf(KEY_REVOKED_TOKEN))
        if (!isDeniedToken(token)) prefs.removeAll(setOf(KEY_DENIED_TOKEN))
    }

    /**
     * Concede como mucho una gracia optimista por token. Si ya hay un grant verificado o
     * una gracia vigente, conserva el acceso sin rearmar nada. Devuelve true solo cuando
     * concede una gracia nueva, para avisar «Pago recibido» una sola vez.
     */
    private fun restoreOrGrantOptimisticAccess(token: String): Boolean {
        if (accountDeleted) return false
        if (isRevokedToken(token) || isDeniedToken(token)) {
            // Un token revocado o rechazado no recupera Pro; un grant verificado previo
            // no se borra por un 401 transitorio, pero tampoco se renueva.
            if (verifiedAccessValid()) {
                if (!playEntitled) setPlayEntitled(true, verified = false)
            } else {
                revokePremium(revokedToken = token.takeIf { isRevokedToken(token) })
            }
            return false
        }
        if (verifiedAccessValid() || optimisticGraceValid()) {
            if (!playEntitled) setPlayEntitled(true, verified = false)
            return false
        }
        if (prefs.getString(KEY_OPTIMISTIC_GRACE_TOKEN, null) == token) {
            // Este token ya gastó su única gracia: no se rearma al caducar.
            setPlayEntitled(false, verified = false)
            return false
        }
        setPlayEntitled(
            true,
            verified = false,
            optimisticGrace = true,
            optimisticToken = token
        )
        return true
    }

    private fun expireCachedAccess() {
        if (playEntitled && !cachedAccessValid()) setPlayEntitled(false, verified = false)
        val nowMs = System.currentTimeMillis()
        if (prefs.getBoolean(KEY_AI_ACTIVE, false) &&
            !aiCacheFresh(prefs.getLong(KEY_AI_LAST_SYNC_AT, 0L), nowMs)
        ) {
            // Sin confirmación reciente de Play, el flag local deja de conceder Pro.
            setAiSubscriptionActive(false)
        }
    }

    private fun setPlayEntitled(
        value: Boolean,
        verified: Boolean,
        optimisticGrace: Boolean = false,
        optimisticToken: String? = null
    ) {
        if (accountDeleted) return
        playEntitled = value
        if (value) {
            _hasStoredLifetimePro.value = true
            _isPurchaseStateKnown.value = true
        }
        val values = mutableMapOf<String, Any>(
            KEY_PLAY_PREMIUM to value,
            KEY_IS_PREMIUM to value
        )
        if (verified && value) {
            values[KEY_LAST_VERIFIED_AT] = System.currentTimeMillis()
        } else if (value && optimisticGrace) {
            values[KEY_UNVERIFIED_PLAY_PREMIUM_UNTIL] =
                System.currentTimeMillis() + OPTIMISTIC_PLAY_GRACE_MS
            if (optimisticToken != null) values[KEY_OPTIMISTIC_GRACE_TOKEN] = optimisticToken
        }
        prefs.putAll(values)
        // La gracia activa termina al verificar o al caducar. La marca de «gracia ya
        // usada» por token se conserva hasta que el servidor valide o llegue otro token.
        when {
            !value -> prefs.removeAll(setOf(KEY_UNVERIFIED_PLAY_PREMIUM_UNTIL))
            verified -> prefs.removeAll(
                setOf(KEY_UNVERIFIED_PLAY_PREMIUM_UNTIL, KEY_OPTIMISTIC_GRACE_TOKEN)
            )
        }
        refreshPremiumState()
    }

    private fun setPendingPurchase(value: Boolean) {
        if (accountDeleted) return
        prefs.putAll(mapOf(KEY_HAS_PENDING_PURCHASE to value))
        _hasPendingPurchase.value = value
        refreshBillingNotice(hasFailure = false)
    }

    private fun setAiPendingPurchase(value: Boolean) {
        if (accountDeleted) return
        if (_hasAiPendingPurchase.value == value) return
        prefs.putAll(mapOf(KEY_AI_HAS_PENDING_PURCHASE to value))
        _hasAiPendingPurchase.value = value
        refreshBillingNotice(hasFailure = false)
    }

    private fun scheduleAckRetry(token: String, attempt: Int, nextAt: Long) {
        if (accountDeleted) return
        prefs.putAll(
            mapOf(
                KEY_ACK_TOKEN to token,
                KEY_ACK_ATTEMPT to attempt,
                KEY_ACK_NEXT_AT to nextAt
            )
        )
        _billingNotice.value = "La compra está activa, pero Google Play aún no la ha confirmado. FinAI lo reintentará automáticamente."
        acknowledgeScheduler.schedule(nextAt - System.currentTimeMillis())
    }

    internal suspend fun processPendingAcknowledge() {
        if (accountDeleted) return
        processPendingAiAcknowledge()
        val token = prefs.getString(KEY_ACK_TOKEN, null) ?: return
        val generation = verificationGeneration
        val client = awaitBillingClient() ?: run {
            if (!isCallbackAllowed(generation)) return
            val attempt = prefs.getInt(KEY_ACK_ATTEMPT, 0)
            scheduleAckRetry(token, attempt + 1, System.currentTimeMillis() + nextAckDelayMillis(attempt))
            return
        }
        if (!isCallbackAllowed(generation)) return
        val result = withTimeoutOrNull(20_000L) {
            suspendCancellableCoroutine<BillingResult> { continuation ->
                client.acknowledgePurchase(
                    AcknowledgePurchaseParams.newBuilder().setPurchaseToken(token).build()
                ) { billingResult ->
                    if (continuation.isActive) continuation.resume(billingResult)
                }
                continuation.invokeOnCancellation { }
            }
        } ?: run {
            if (!isCallbackAllowed(generation)) return
            val attempt = prefs.getInt(KEY_ACK_ATTEMPT, 0)
            scheduleAckRetry(token, attempt + 1, System.currentTimeMillis() + nextAckDelayMillis(attempt))
            return
        }
        if (!isCallbackAllowed(generation)) return
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                clearAckRetryState()
                refreshBillingNotice(hasFailure = false)
            }
            BillingClient.BillingResponseCode.ITEM_NOT_OWNED -> {
                clearAckRetryState()
                queryPurchases()
            }
            else -> {
                val attempt = prefs.getInt(KEY_ACK_ATTEMPT, 0)
                scheduleAckRetry(token, attempt + 1, System.currentTimeMillis() + nextAckDelayMillis(attempt))
            }
        }
    }

    private suspend fun awaitBillingClient(): BillingClient? {
        if (accountDeleted) return null
        if (billingClient?.isReady == true) return billingClient
        startConnection()
        repeat(30) {
            if (accountDeleted) return null
            if (billingClient?.isReady == true) return billingClient
            delay(500L)
        }
        return null
    }

    private fun clearAckRetryState() {
        if (accountDeleted) return
        prefs.removeAll(setOf(KEY_ACK_TOKEN, KEY_ACK_ATTEMPT, KEY_ACK_NEXT_AT))
    }

    private fun refreshBillingNotice(hasFailure: Boolean) {
        if (accountDeleted) return
        _billingNotice.value = when {
            _hasPendingPurchase.value && _hasAiPendingPurchase.value ->
                "Tienes una compra Pro y una suscripción de IA pendientes en Google Play. FinAI las activará cuando Google las confirme."
            _hasPendingPurchase.value ->
                "Compra pendiente en Google Play. FinAI activará tu compra Pro cuando Google la confirme."
            _hasAiPendingPurchase.value ->
                "Suscripción de IA pendiente en Google Play. FinAI la activará cuando Google la confirme."
            prefs.contains(KEY_ACK_TOKEN) -> "La compra está activa, pero Google Play aún no la ha confirmado. FinAI lo reintentará automáticamente."
            else -> buildVerificationNotice(playEntitled = playEntitled, lastVerifiedAt = lastVerifiedAt(), hasFailure = hasFailure)
        }
    }

    private fun updateLastSyncAt() {
        if (accountDeleted) return
        prefs.putAll(mapOf(KEY_LAST_SYNC_AT to System.currentTimeMillis()))
    }

    private fun lastVerifiedAt(): Long? = prefs.getLong(KEY_LAST_VERIFIED_AT, 0L).takeIf { it > 0L }

    private fun setDebugOverride(value: Boolean) {
        if (accountDeleted) return
        debugOverride = value
        prefs.putAll(mapOf(KEY_DEBUG_PREMIUM to value))
        refreshPremiumState()
    }

    private fun refreshPremiumState() {
        if (accountDeleted) {
            _hasLifetimePro.value = false
            _isPremium.value = false
            return
        }
        _hasLifetimePro.value = resolveLifetimePro(isDebugBuild, playEntitled, debugOverride)
        _isPremium.value = resolvePremium(
            isDebugBuild = isDebugBuild,
            playEntitled = playEntitled,
            debugOverride = debugOverride,
            aiSubscriptionActive = _isAiSubscriptionActive.value,
            sessionEntitled = sessionGrantsProNow()
        )
    }

    private fun sessionGrantsProNow(): Boolean = accountSessionStore?.let { store ->
        sessionGrantsPro(store.state.value, accountDeleted)
    } ?: false

    fun debugSetPremium(value: Boolean) {
        if (!isDebugBuild || accountDeleted) return
        setDebugOverride(value)
    }

    private fun legacyPreferences(): BillingPreferences = SharedPreferencesBillingPreferences(
        context.getSharedPreferences(LEGACY_BILLING_PREFS, Context.MODE_PRIVATE)
    )

    /**
     * Sellado local tras borrar la cuenta. [KEY_ACCOUNT_DELETED] es un booleano sin
     * datos personales que sobrevive al proceso: un reinicio no vuelve a consultar
     * Play ni repuebla tokens. Se limpia en [onAccountSignedIn] o con una compra
     * confirmada, nunca al abrir el flujo de pago.
     */
    fun clearForAccountDeletion(): Boolean {
        accountDeleted = true
        invalidateVerification()
        entitlementScope.cancel()
        val legacy = legacyPreferences()
        val marker = mapOf(KEY_ACCOUNT_DELETED to true)
        var cleared = false
        var legacyMarked = false
        var prefsMarked = false
        try {
            cleared = clearBillingState(prefs, legacy)
        } catch (_: Exception) {
            cleared = false
        } finally {
            // El sello se escribe aunque el borrado falle: sin él, un reinicio podría
            // volver a consultar Play y repoblar ack_token/signed_grant.
            legacyMarked = runCatching { legacy.putAll(marker) }.getOrDefault(false)
            prefsMarked = runCatching { prefs.putAll(marker) }.getOrDefault(false)
        }
        val inMemory = prefs is InMemoryBillingPreferences
        val secureFileDeleted = if (inMemory) deleteEncryptedBillingPreferences(context) else true
        // Detiene consultas posteriores que podrían repoblar ack_token/signed_grant.
        val connectionEnded = runCatching {
            billingClient?.endConnection()
            true
        }.getOrDefault(false)
        billingClient = null
        isStartingConnection = false
        _isConnecting.value = false
        _purchaseError.value = null
        playEntitled = false
        debugOverride = false
        _hasLifetimePro.value = false
        _hasStoredLifetimePro.value = false
        _isPurchaseStateKnown.value = true
        premiumEmptyQueryStreak = 0
        premiumConfirmationPending = false
        _isPremium.value = false
        _isAiSubscriptionActive.value = false
        setAiSubscriptionPurchase(null)
        setPremiumPurchaseToken(null)
        _hasPendingPurchase.value = false
        _hasAiPendingPurchase.value = false
        aiEmptyQueryStreak = 0
        aiStateGeneration += 1
        cancelAiEmptyQueryReconnect()
        _billingNotice.value = null
        return cleared && secureFileDeleted && connectionEnded && legacyMarked && prefsMarked
    }

    /** Rearma Billing solo tras un inicio de sesión explícito o una compra confirmada. */
    fun onAccountSignedIn() {
        if (!rearmAfterAccountDeletion()) return
        startConnection()
        refreshNow(force = true)
    }

    private fun rearmAfterAccountDeletion(): Boolean {
        if (!accountDeleted) return false
        val encryptedMarkerCleared = runCatching {
            prefs.removeAll(setOf(KEY_ACCOUNT_DELETED))
        }.getOrDefault(false)
        val legacyMarkerCleared = runCatching {
            legacyPreferences().removeAll(setOf(KEY_ACCOUNT_DELETED))
        }.getOrDefault(false)
        // Si el Keystore cayó y el estado vive en memoria, el archivo cifrado puede
        // conservar el sello anterior; se borra antes de reabrir.
        val secureFileDeleted = if (prefs is InMemoryBillingPreferences) {
            deleteEncryptedBillingPreferences(context)
        } else {
            true
        }
        if (!encryptedMarkerCleared || !legacyMarkerCleared || !secureFileDeleted) {
            accountDeleted = true
            // Si falló el borrado de algún marcador, se reescribe para que el próximo
            // arranque siga sellado aunque uno de los dos almacenes se haya limpiado.
            runBestEffort("Persist account deletion flag") { check(prefs.putAll(mapOf(KEY_ACCOUNT_DELETED to true))) }
            runBestEffort("Persist legacy account deletion flag") { check(legacyPreferences().putAll(mapOf(KEY_ACCOUNT_DELETED to true))) }
            SafeLog.w(TAG, "No se pudo quitar la marca de cuenta eliminada; Billing sigue sellado")
            return false
        }
        accountDeleted = false
        invalidateVerification()
        entitlementScope.cancel()
        entitlementScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        startEntitlementWatch()
        // El colector anterior murió con el scope: sin reengancharlo, una sesión vinculada
        // tras volver a iniciar sesión no recalcularía Premium hasta reiniciar la app.
        observeAccountSession()
        return true
    }

    /**
     * Mantiene Premium sincronizado con la sesión IA mientras el scope de entitlement esté vivo.
     * Se invoca al construir el manager y al rearmarlo tras un borrado de cuenta.
     */
    private fun observeAccountSession() {
        accountSessionStore?.let { store ->
            entitlementScope.launch {
                store.state.collect { refreshPremiumState() }
            }
        }
    }

    /**
     * Espera una consulta fresca de suscripciones cuando el estado local no concede Pro.
     * El backup diario la usa para no saltarse una copia por un flag de 7 días caducado.
     *
     * Si hay una sesión vinculada con forma activa y Play no tiene compra local, no se puede
     * afirmar «inactivo»: la suscripción puede seguir vigente en el servidor. El worker refresca
     * `/v2` antes de llamar aquí; si aun así no hay confirmación, se devuelve UNVERIFIED para
     * reintentar y dejar un error visible, nunca un falso negativo silencioso.
     */
    override suspend fun verifyFreshPremium(timeoutMs: Long): PremiumVerification {
        if (isPremium.value || sessionGrantsProNow()) return PremiumVerification.ACTIVE
        val linkedSessionActive = accountSessionStore?.state?.value?.let { session ->
            session.sessionToken != null && !session.needsRelink &&
                (session.hasActiveSubscription || (session.subscription == null && session.managedAiEnabled))
        } == true
        val query = refreshAndAwaitSubscriptionQuery(timeoutMs)
        // El worker pudo refrescar /v2 justo antes: el store ya concede Pro aunque el colector
        // reactivo aún no haya publicado el nuevo valor.
        if (isPremium.value || sessionGrantsProNow()) return PremiumVerification.ACTIVE
        if (linkedSessionActive) return PremiumVerification.UNVERIFIED
        return resolvePremiumVerification(isPremium.value, query.completed)
    }

    fun clearError() {
        _purchaseError.value = null
    }

    fun endConnection() {
        billingClient?.endConnection()
        billingClient = null
        isStartingConnection = false
    }
}
