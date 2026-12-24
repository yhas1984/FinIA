package com.gastos

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.annotation.StringRes
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gastos.domain.account.AiSessionAccess
import com.gastos.domain.attribution.InstallAttributionStore
import com.gastos.domain.attribution.InstallReferrerGateway
import com.gastos.domain.review.InAppReviewTracker
import com.gastos.domain.widget.WidgetPromoState
import com.gastos.domain.widget.WidgetPromoStore
import com.gastos.extension.SafeLog
import com.gastos.review.DialogVisibilityTracker
import com.gastos.review.ReviewEligibilityGate
import com.gastos.review.ReviewLaunchCoordinator
import com.gastos.review.ReviewLaunchHandler
import com.gastos.review.ReviewMomentLauncher
import com.gastos.review.ReviewShowGate
import com.gastos.review.ReviewShowGateState
import com.gastos.review.isReviewOverlayVisible
import com.gastos.feature.dashboard.WidgetPromoUiState
import com.gastos.widget.QuickScanWidgets
import com.gastos.widget.WidgetPin
import com.gastos.widget.WidgetPinOutcome
import com.gastos.widget.WidgetScanContract
import com.gastos.widget.WidgetScanDecision
import com.gastos.widget.WidgetScanFlow
import com.gastos.widget.WidgetScanFlowState
import com.gastos.widget.WidgetPromoCardKind
import com.gastos.widget.WidgetPromoDecision
import com.gastos.widget.WidgetPromoSessionViewModel
import com.gastos.widget.WidgetPromoWriter
import com.gastos.widget.WidgetScanPhase
import com.gastos.widget.decideWidgetPromoOnHome
import com.gastos.widget.widgetPromoBaseReady
import com.gastos.widget.widgetPromoCardKind
import com.gastos.widget.widgetPromoOfferEligible
import com.google.android.play.core.review.ReviewManagerFactory
import javax.inject.Inject
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.navigation
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import kotlinx.coroutines.launch
import com.gastos.domain.model.*
import com.gastos.ui.gate.CountrySplash
import com.gastos.ui.movement.*
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.gastos.feature.dashboard.DashboardScreen
import com.gastos.feature.dashboard.StatisticsScreen
import com.gastos.feature.invoices.InvoicesScreen
import com.gastos.feature.invoices.EditInvoiceScreen
import com.gastos.feature.incomes.IncomesScreen
import com.gastos.feature.incomes.EditIncomeScreen
import com.gastos.feature.settings.SettingsScreen
import com.gastos.feature.settings.SettingsViewModel
import com.gastos.feature.settings.PremiumScreen
import com.gastos.feature.backup.BackupScreen
import com.gastos.feature.chatbot.ChatbotScreen
import com.gastos.common.design.LocalReformEnabled
import com.gastos.repository.FloatingButtonIds
import com.gastos.repository.FloatingButtonPosition
import com.gastos.repository.AiSessionProvider
import com.gastos.ui.theme.GastosEIngresosTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    companion object {
        /** QA: `adb shell am start ... --ez force_reform true|false` (solo debug). */
        const val EXTRA_FORCE_REFORM = "force_reform"
        private const val KEY_WIDGET_SCAN_ACTION = "widget_scan_action"
        private const val KEY_WIDGET_SCAN_PHASE = "widget_scan_phase"
        private const val KEY_WIDGET_SCAN_SETUP_VISITED = "widget_scan_setup_visited"
    }

    @Inject lateinit var installAttributionStore: InstallAttributionStore
    @Inject lateinit var installReferrerGateway: InstallReferrerGateway
    @Inject lateinit var inAppReviewTracker: InAppReviewTracker
    @Inject lateinit var widgetPromoStore: WidgetPromoStore
    @Inject lateinit var widgetPromoWriter: WidgetPromoWriter
    @Inject lateinit var aiSessionProvider: AiSessionProvider
    @Inject lateinit var accountCoordinator: com.gastos.feature.settings.AccountCoordinator

    private var importedDocument by mutableStateOf<android.net.Uri?>(null)
    private var widgetScanState by mutableStateOf(WidgetScanFlowState())

    /**
     * Guard de proceso (compartido entre recreaciones de la activity) para no lanzar la review dos
     * veces al rotar antes de que se escriba `markReviewAsked()`. Se libera siempre al terminar,
     * para permitir una nueva petición tras el ciclo de 60 días.
     */
    private val reviewLaunchCoordinator = ReviewLaunchCoordinator.process

    /** Último estado de la puerta de pantalla segura, reconsultado al volver el callback de Play. */
    private val reviewShowGateState = ReviewShowGateState()

    /**
     * Cablea el `Task` de `launchReviewFlow` al guard: solo marca la reseña como pedida si el
     * `Task` termina con éxito (el fallo puede ser asíncrono), libera el guard después de
     * persistir el ciclo nuevo y suprime relanzamientos si la persistencia falla.
     */
    private val reviewLaunchHandler = ReviewLaunchHandler(reviewLaunchCoordinator)
    private val reviewMomentLauncher = ReviewMomentLauncher(
        coordinator = reviewLaunchCoordinator,
        gateState = reviewShowGateState,
        handler = reviewLaunchHandler,
        // Se consulta en el callback, no solo en la última recomposición: si la activity se pausa
        // mientras requestReviewFlow() está en vuelo, el flujo no debe lanzarse en segundo plano.
        isResumedNow = {
            !isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
    )

    /**
     * La elegibilidad persistida arranca en `null` (aún sin lectura). Ese `null` no debe limpiar la
     * supresión de un fallo de `markReviewAsked()` al recrear la activity: solo un `false` real.
     */
    private val reviewEligibilityGate = ReviewEligibilityGate(reviewLaunchCoordinator)
    private fun receiveDocument(intent: android.content.Intent?) {
        if (intent?.action == android.content.Intent.ACTION_SEND && (intent.type == "application/pdf" || intent.type?.startsWith("image/") == true)) {
            @Suppress("DEPRECATION")
            val source: android.net.Uri? = intent.getParcelableExtra(android.content.Intent.EXTRA_STREAM)
            if (source?.scheme == "content") importedDocument = source
        }
    }
    private fun receiveWidgetScan(intent: android.content.Intent?) {
        if (intent == null) return
        val consumed = WidgetScanContract.consume(
            intent.action,
            intent.getStringExtra(WidgetScanContract.EXTRA_SCAN_TARGET)
        ) ?: return
        // Limpiar la acción del widget en el Intent de la Activity: si Android la recrea con
        // el Intent original (muerte de proceso, Recientes), no debe relanzar el escáner/picker.
        // ACTION_SEND y el resto de intenciones no se tocan.
        intent.action = consumed.nextAction
        intent.removeExtra(WidgetScanContract.EXTRA_SCAN_TARGET)
        // Una pulsación nueva del widget reemplaza cualquier petición pendiente anterior.
        widgetScanState = WidgetScanFlow.receive(widgetScanState, consumed.action)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receiveDocument(intent)
        receiveWidgetScan(intent)
        if (applyReformOverride(intent)) recreate()
    }

    private fun applyReformOverride(intent: android.content.Intent?): Boolean {
        val debuggable = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val override = reformOverrideForIntent(
            hasExtra = intent?.hasExtra(EXTRA_FORCE_REFORM) == true,
            extraValue = intent?.getBooleanExtra(EXTRA_FORCE_REFORM, false) == true,
            isDebug = debuggable
        )
        return com.gastos.domain.reform.ReformGate.setDebugOverride(override, isDebug = debuggable)
    }
    override fun onSaveInstanceState(outState: Bundle) {
        importedDocument?.let { outState.putString("pending_document", it.toString()) }
        widgetScanState.action?.let { outState.putString(KEY_WIDGET_SCAN_ACTION, it.name) }
        if (widgetScanState.isActive) {
            outState.putString(KEY_WIDGET_SCAN_PHASE, widgetScanState.phase.name)
            outState.putBoolean(KEY_WIDGET_SCAN_SETUP_VISITED, widgetScanState.setupVisited)
        }
        super.onSaveInstanceState(outState)
    }

    private fun reviveWalletCapture() {
        try {
            if (WalletNotificationService.connectedAt > 0L) return
            val component = android.content.ComponentName(this, WalletNotificationService::class.java)
            android.service.notification.NotificationListenerService.requestRebind(component)
            SafeLog.i("FinAI", "WalletNotificationService rebind solicitado (captura de pagos viva)")
        } catch (_: Exception) {
        }
    }

    private fun launchInAppReviewIfEligible() {
        if (!reviewLaunchCoordinator.tryAcquire()) return
        val manager = runCatching { ReviewManagerFactory.create(this) }.getOrNull()
        if (manager == null) {
            reviewLaunchCoordinator.release()
            return
        }
        runCatching {
            manager.requestReviewFlow().addOnCompleteListener { request ->
                // requestReviewFlow() es asíncrono: si durante la espera el usuario cambió a una
                // pantalla no segura o abrió un diálogo, se libera el guard sin marcar la reseña.
                reviewMomentLauncher.onRequestCompleted(
                    successful = request.isSuccessful,
                    launchReview = { manager.launchReviewFlow(this@MainActivity, request.result) },
                    markAsked = { inAppReviewTracker.markReviewAsked() }
                )
            }
        }.onFailure {
            reviewLaunchCoordinator.release()
        }
    }

    // 1.9.14: textos aún no migrados a resources en selector/Pro; forzamos español para no
    // mezclar idiomas. Documentado como temporal hasta completar values-en en Fase B.
    override fun attachBaseContext(newBase: android.content.Context) {
        val config = android.content.res.Configuration(newBase.resources.configuration)
        val locale = java.util.Locale("es")
        config.setLocale(locale)
        config.setLocales(android.os.LocaleList(locale))
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyReformOverride(intent)
        accountCoordinator.ensureStarted()
        lifecycleScope.launch {
            runCatching { installAttributionStore.captureOnceIfNeeded(installReferrerGateway) }
        }
        // S12.1: No pedir POST_NOTIFICATIONS en el arranque; se difiere hasta activar Recordatorios.
        if (savedInstanceState == null) {
            receiveDocument(intent)
            receiveWidgetScan(intent)
        } else {
            importedDocument = savedInstanceState.getString("pending_document")?.let(android.net.Uri::parse)
            widgetScanState = WidgetScanFlow.restore(
                actionName = savedInstanceState.getString(KEY_WIDGET_SCAN_ACTION),
                phaseName = savedInstanceState.getString(KEY_WIDGET_SCAN_PHASE),
                setupVisited = savedInstanceState.getBoolean(KEY_WIDGET_SCAN_SETUP_VISITED, false)
            )
        }
        enableEdgeToEdge()
        setContent {
            val settingsViewModel: SettingsViewModel = viewModel()
            val uiState by settingsViewModel.uiState.collectAsStateWithLifecycle()
            val isReviewEligible by inAppReviewTracker.isEligibleForReview
                .collectAsStateWithLifecycle<Boolean?>(initialValue = null)
            val widgetPromoState by widgetPromoStore.state
                .collectAsStateWithLifecycle<WidgetPromoState?>(initialValue = null)
            val lifecycleOwner = LocalLifecycleOwner.current
            var reviewEligibleNow by remember { mutableStateOf(false) }

            LaunchedEffect(isReviewEligible) {
                // `null` = DataStore aún no ha emitido; una composición recreada no debe limpiar la
                // supresión de un fallo de persistencia con el valor de relleno.
                val eligible = reviewEligibilityGate.accept(isReviewEligible) ?: return@LaunchedEffect
                reviewEligibleNow = eligible
            }

            DisposableEffect(lifecycleOwner, settingsViewModel) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        settingsViewModel.onAppResumed()
                        // Refresca /v2 si la sesión lleva más de 24 h sin comprobarse.
                        this@MainActivity.accountCoordinator.onAppResumed()
                        this@MainActivity.reviveWalletCapture()
                        // La espera de 60 días puede vencer con la app en primer plano: el Flow
                        // no emite sin cambios de DataStore, así que se reevalúa al reanudar.
                        lifecycleScope.launch {
                            reviewEligibleNow = runCatching { inAppReviewTracker.isEligibleNow() }
                                .getOrDefault(false)
                        }
                    } else if (event == Lifecycle.Event.ON_PAUSE) {
                        settingsViewModel.onAppPaused()
                        // Cierra la puerta en el mismo evento, sin esperar a la siguiente recomposición.
                        reviewShowGateState.update(false)
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            // Reforma 2.0 silenciosa: país fiscal elegido > Play > perfil. Sin pregunta de país.
            // Se conserva la última resolución decidida en rememberSaveable/caché de proceso para
            // no volver a CountrySplash ni desmontar FinAIApp/NavHost en recreate() o rotación.
            var savedStateName by rememberSaveable { mutableStateOf<String?>(null) }
            var savedPlayCountry by rememberSaveable { mutableStateOf<String?>(null) }
            var savedPlayResolved by rememberSaveable { mutableStateOf(false) }
            val savedResolution: CountryResolution.Decided? = savedStateName?.let { name ->
                runCatching {
                    CountryResolution.Decided(
                        state = com.gastos.domain.reform.ReformCountryState.valueOf(name),
                        playCountry = savedPlayCountry,
                        playResolved = savedPlayResolved
                    )
                }.getOrNull()
            }
            val syncResolution: CountryResolution.Decided? = if (!uiState.isLoading) {
                com.gastos.ReformGateAndroid.fromKnownSettings(uiState.settings)
            } else {
                null
            }
            var resolvedInSession by remember { mutableStateOf<CountryResolution.Decided?>(null) }

            LaunchedEffect(
                uiState.isLoading,
                uiState.settings.defaultCountryChosen,
                uiState.settings.defaultCountry,
                uiState.settings.userProfileMode
            ) {
                if (uiState.isLoading) return@LaunchedEffect
                val resolved = com.gastos.ReformGateAndroid.resolve(this@MainActivity, uiState.settings)
                resolvedInSession = resolved
                savedStateName = resolved.state.name
                savedPlayCountry = resolved.playCountry
                savedPlayResolved = resolved.playResolved
                // The workbook must see the same Play country as the app gate.
                if (resolved.playResolved) {
                    settingsViewModel.updatePlayCountry(resolved.playCountry)
                }
            }
            val countryResolution: CountryResolution = syncResolution ?: resolvedInSession ?: savedResolution ?: CountryResolution.Resolving
            val reformEnabled = when (countryResolution) {
                is CountryResolution.Decided -> countryResolution.state == com.gastos.domain.reform.ReformCountryState.ES
                // Mientras se consulta Play, el perfil ya decide para no parpadear.
                CountryResolution.Resolving -> uiState.settings.userProfileMode != com.gastos.domain.model.UserProfileMode.PARTICULAR
            }
            val accountSession by aiSessionProvider.state.collectAsStateWithLifecycle()
            // Mismo gate que Ajustes/Premium: una sesión STALE no abre el chat gestionado;
            // Inicio muestra el JIT para reconectar en vez de un error 401.
            val hasManagedAiSubscription = AiSessionAccess.grantsPro(accountSession)
            GastosEIngresosTheme(
                darkMode = uiState.settings.darkMode,
                reformEnabled = reformEnabled
            ) {
                when (countryResolution) {
                    CountryResolution.Resolving -> CountrySplash()
                    is CountryResolution.Decided -> FinAIApp(
                        importedDocument = importedDocument,
                        onImportConsumed = { importedDocument = null; intent?.removeExtra(android.content.Intent.EXTRA_STREAM) },
                        defaultCurrency = uiState.settings.defaultCurrency,
                        floatingButtonPositions = uiState.floatingButtonPositions,
                        onFloatingButtonPositionChanged = settingsViewModel::updateFloatingButtonPosition,
                        settingsModel = settingsViewModel,
                        installAttributionStore = installAttributionStore,
                        hasManagedAiSubscription = hasManagedAiSubscription,
                        reviewEligibleNow = reviewEligibleNow,
                        onReviewMoment = { launchInAppReviewIfEligible() },
                        onReviewGateChanged = reviewShowGateState::update,
                        widgetScanState = widgetScanState,
                        onWidgetScanStateChange = { widgetScanState = it },
                        widgetPromoState = widgetPromoState,
                        onCaptureSaved = widgetPromoWriter::recordCaptureSaved,
                        onWidgetPromoShown = widgetPromoWriter::markShown
                    )
                }
            }
        }
    }
}

sealed class Screen(@StringRes val titleRes: Int, val route: String, val selectedIcon: @Composable () -> Unit, val unselectedIcon: @Composable () -> Unit) {
    object Dashboard : Screen(
        titleRes = R.string.dashboard_title,
        route = "dashboard",
        selectedIcon = { Icon(Icons.Filled.Dashboard, contentDescription = null) },
        unselectedIcon = { Icon(Icons.Outlined.Dashboard, contentDescription = null) }
    )
    object Invoices : Screen(
        titleRes = R.string.expenses_title,
        route = "invoices",
        selectedIcon = { Icon(Icons.Filled.Description, contentDescription = null) },
        unselectedIcon = { Icon(Icons.Outlined.Description, contentDescription = null) }
    )
    object Incomes : Screen(
        titleRes = R.string.income_title,
        route = "incomes",
        selectedIcon = { Icon(Icons.Filled.Payments, contentDescription = null) },
        unselectedIcon = { Icon(Icons.Outlined.Payments, contentDescription = null) }
    )
    object Movements : Screen(
        titleRes = R.string.movements_title,
        route = "movements",
        selectedIcon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) },
        unselectedIcon = { Icon(Icons.AutoMirrored.Outlined.List, contentDescription = null) }
    )
    object Statistics : Screen(
        titleRes = R.string.statistics_title,
        route = "statistics",
        selectedIcon = { Icon(Icons.Filled.BarChart, contentDescription = null) },
        unselectedIcon = { Icon(Icons.Outlined.BarChart, contentDescription = null) }
    )
}

internal data class DashboardFabStyle(
    val containerColor: Color,
    val contentColor: Color,
    val borderColor: Color,
    val borderWidth: Dp,
    val elevation: Dp
)

/** Contrato de color B+ para el FAB de Inicio; evita volver a los defaults primary/onPrimary. */
internal fun dashboardFabStyle(colors: ColorScheme): DashboardFabStyle = DashboardFabStyle(
    containerColor = colors.primaryContainer,
    contentColor = colors.onPrimaryContainer,
    borderColor = colors.primary,
    borderWidth = 2.dp,
    elevation = 4.dp
)

private data class FloatingButtonSpec(
    val id: String,
    val icon: @Composable () -> Unit,
    val contentDescription: String,
    val onClick: () -> Unit,
    val shape: Shape,
    val border: BorderStroke?,
    val elevation: Dp,
    val containerColor: Color,
    val contentColor: Color,
    val pressedOverlayColor: Color
)

// Rutas sin bottom bar
object Routes {
    const val WELCOME = "welcome"
    const val QUARTER_DETAIL = "quarter_detail"
    const val CALENDAR = "calendar"
    const val SETTINGS = "settings"
    const val AUTOMATION = "automation"
    const val WALLET = "automation/wallet"
    const val PREMIUM = "premium"
    const val BACKUP = "backup"
    const val MOVEMENT = "movement/{source}/{uuid}"
    const val SETTINGS_PAGE = "settings/{section}"
    const val DATA_PAGE = "backup/{section}"
    const val PERSONALIZE = "personalize"
    const val EDIT_INVOICE = "edit_invoice/{invoiceId}?date={date}"
    const val EDIT_INCOME = "edit_income/{incomeId}?date={date}"
    const val CHATBOT = "chatbot"
}

@Composable
fun FinAIApp(
    importedDocument: android.net.Uri? = null,
    onImportConsumed: () -> Unit = {},
    defaultCurrency: String = "EUR",
    floatingButtonPositions: Map<String, FloatingButtonPosition> = emptyMap(),
    onFloatingButtonPositionChanged: (String, FloatingButtonPosition) -> Unit = { _, _ -> },
    settingsModel: SettingsViewModel = hiltViewModel(),
    installAttributionStore: InstallAttributionStore? = null,
    hasManagedAiSubscription: Boolean = false,
    reviewEligibleNow: Boolean = false,
    onReviewMoment: () -> Unit = {},
    onReviewGateChanged: (Boolean) -> Unit = {},
    widgetScanState: WidgetScanFlowState = WidgetScanFlowState(),
    onWidgetScanStateChange: (WidgetScanFlowState) -> Unit = {},
    widgetPromoState: WidgetPromoState? = null,
    onCaptureSaved: () -> Unit = {},
    onWidgetPromoShown: () -> Unit = {}
) {
    val navController = rememberNavController()
    val navigationModel: MovementNavigationViewModel = hiltViewModel()
    val backupModel: com.gastos.feature.backup.BackupViewModel = hiltViewModel()
    val dashboardModel: com.gastos.feature.dashboard.DashboardViewModel = hiltViewModel()
    // Estado de sesión del aviso del widget: el ViewModel de la Activity sobrevive a rotación y
    // cambios de configuración, pero no a la muerte del proceso (un arranque en frío parte limpio).
    val widgetPromoSession: WidgetPromoSessionViewModel = hiltViewModel()
    val settingsState by settingsModel.uiState.collectAsStateWithLifecycle()
    val backupState by backupModel.uiState.collectAsStateWithLifecycle()
    val dashboardState by dashboardModel.uiState.collectAsStateWithLifecycle()
    val attribution by (installAttributionStore?.attribution ?: kotlinx.coroutines.flow.flowOf(null))
        .collectAsStateWithLifecycle(initialValue = null)

    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val selectedProfileMode = settingsState.settings.userProfileMode
    val isAutonomo = selectedProfileMode != UserProfileMode.PARTICULAR
    var showExportSheet by remember { mutableStateOf(false) }
    var showAddMovement by rememberSaveable { mutableStateOf(false) }
    var activeFirstSave by remember { mutableStateOf<com.gastos.common.design.FirstSaveEvent?>(null) }
    // La tarjeta queda fija durante la visita a Inicio con estado local del ViewModel; al salir de
    // Inicio la impresión ya está consumida y no reaparece aunque se vuelva en la misma sesión.
    var jitTrigger by remember { mutableStateOf<com.gastos.feature.chatbot.AiJitTrigger?>(null) }
    var pendingProfileMode by rememberSaveable { mutableStateOf<UserProfileMode?>(null) }
    var pendingPostOnboardingRoute by rememberSaveable { mutableStateOf<String?>(null) }
    var skipWelcomeAfterAiChoice by rememberSaveable { mutableStateOf(false) }
    var welcomeShownHandled by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var restorePassword by remember { mutableStateOf("") }
    val dialogVisibility = remember { DialogVisibilityTracker() }
    var screenHasOpenDialog by remember { mutableStateOf(false) }
    val onScreenDialogVisibilityChanged: (Any, Boolean) -> Unit = { instanceKey, open ->
        dialogVisibility.update(instanceKey, open)
        screenHasOpenDialog = dialogVisibility.hasOpenDialog()
    }
    DisposableEffect(Unit) {
        onDispose { onReviewGateChanged(false) }
    }

    val restoreBackupLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            backupModel.inspectManualBackup(context, uri)
        }
    }

    LaunchedEffect(backupState.exportResult) {
        val result = backupState.exportResult
        if (result != null && !result.success) {
            snackbarHostState.showSnackbar(result.message)
        }
    }

    val reformEnabled = LocalReformEnabled.current
    val screens = listOf(Screen.Dashboard, Screen.Invoices, Screen.Incomes)
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val hasWidgetAiAccess = HomeAiAccess.shouldOpenChat(
        byokKey = settingsState.settings.geminiApiKey,
        hasManagedSubscription = hasManagedAiSubscription
    )
    val onWidgetSetupScreen = WidgetScanFlow.isAccessSetupScreen(
        route = currentDestination?.route,
        section = navBackStackEntry?.arguments?.getString("section")
    )
    val widgetReconcile = WidgetScanFlow.reconcile(
        state = widgetScanState,
        settingsLoading = settingsState.isLoading,
        profileSelected = selectedProfileMode != null,
        hasAiAccess = hasWidgetAiAccess,
        isSetupScreen = onWidgetSetupScreen
    )
    val showWidgetJit = widgetScanState.action != null &&
        widgetScanState.phase == WidgetScanPhase.NEEDS_JIT &&
        !settingsState.isLoading &&
        selectedProfileMode != null &&
        !hasWidgetAiAccess
    LaunchedEffect(widgetReconcile) {
        val result = widgetReconcile
        when (result.decision) {
            WidgetScanDecision.OPEN_CHAT -> {
                if (currentDestination?.route != Routes.CHATBOT) {
                    navController.navigate(Routes.CHATBOT) { launchSingleTop = true }
                }
            }
            WidgetScanDecision.SHOW_JIT -> {
                if (result.state != widgetScanState) onWidgetScanStateChange(result.state)
                if (jitTrigger != null) jitTrigger = null
            }
            WidgetScanDecision.WAIT -> {
                if (result.state != widgetScanState) onWidgetScanStateChange(result.state)
            }
            WidgetScanDecision.DISMISS -> onWidgetScanStateChange(result.state)
            WidgetScanDecision.NONE -> Unit
        }
    }
    val reviewLifecycleOwner = LocalLifecycleOwner.current
    val reviewLifecycleState by reviewLifecycleOwner.lifecycle.currentStateAsState()
    val currentRoute = currentDestination?.route
    val onDashboard = currentRoute == Screen.Dashboard.route
    val reviewResumed = reviewLifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val widgetFlowActive = widgetScanState.isActive || showWidgetJit
    val promoBaseReady = widgetPromoBaseReady(
        onboardingSeen = settingsState.settings.onboardingSeen,
        profileSelected = selectedProfileMode != null,
        isLoading = settingsState.isLoading,
        onDashboard = onDashboard,
        isResumed = reviewResumed,
        widgetFlowActive = widgetFlowActive,
        snackbarVisible = snackbarHostState.currentSnackbarData != null
    )
    val promoOfferEligible = widgetPromoOfferEligible(
        baseReady = promoBaseReady,
        captureSavedInSession = widgetPromoSession.captureSavedInSession,
        promoState = widgetPromoState
    )
    // Decisión única al llegar a Inicio tras el escaneo: si ya hay widget 2×1 o 4×1 no se muestra
    // ni se gasta la impresión; si el lanzador no admite anclaje se muestran las instrucciones
    // directamente (sin CTA que fallaría). La impresión se persiste como mostrada cuando la tarjeta
    // entra realmente en composición en Inicio reanudado (onWidgetPromoDisplayed), no al escanear.
    // Si Inicio restaura scroll abajo, el ítem 1 del LazyColumn no se compone, no llama a
    // onDisplayed y la impresión queda sin consumir hasta que el usuario lo ve.
    LaunchedEffect(promoOfferEligible) {
        val decision = decideWidgetPromoOnHome(
            eligible = promoOfferEligible,
            alreadyVisibleInVisit = widgetPromoSession.visibleInVisit,
            widgetAlreadyPinned = QuickScanWidgets.isAnyPlaced(context),
            pinSupported = WidgetPin.isSupported(context)
        )
        when (decision) {
            WidgetPromoDecision.SHOW_OFFER -> widgetPromoSession.showOffer()
            WidgetPromoDecision.SHOW_FALLBACK -> widgetPromoSession.showFallback()
            WidgetPromoDecision.SKIP_PINNED,
            WidgetPromoDecision.NONE -> Unit
        }
    }
    // Salir de Inicio consume la visita: si se ignoró o se canceló el diálogo, no reaparece.
    // No se limpia con ruta null (primer frame tras recrear la Activity por tema/rotación/fuente).
    LaunchedEffect(currentRoute) {
        if (currentRoute != null && currentRoute != Screen.Dashboard.route) {
            widgetPromoSession.clearVisit()
        }
    }
    // Al volver del diálogo del lanzador, si el widget quedó anclado se oculta al instante; si se
    // canceló, la tarjeta sigue disponible durante esta visita.
    LaunchedEffect(onDashboard, reviewResumed, widgetPromoSession.visibleInVisit) {
        if (onDashboard && reviewResumed && widgetPromoSession.visibleInVisit &&
            QuickScanWidgets.isAnyPlaced(context)
        ) {
            widgetPromoSession.clearVisit()
        }
    }
    val widgetPromoUiState = when (
        widgetPromoCardKind(
            baseReady = promoBaseReady,
            visibleInVisit = widgetPromoSession.visibleInVisit,
            fallbackInVisit = widgetPromoSession.fallbackInVisit
        )
    ) {
        WidgetPromoCardKind.HIDDEN -> WidgetPromoUiState.HIDDEN
        WidgetPromoCardKind.OFFER -> WidgetPromoUiState.OFFER
        WidgetPromoCardKind.PIN_FALLBACK -> WidgetPromoUiState.PIN_FALLBACK
    }
    val widgetPromoActive = widgetPromoUiState != WidgetPromoUiState.HIDDEN
    val widgetPromoOnScreen = widgetPromoActive && widgetPromoSession.displayedInVisit
    val reviewOverlayVisible = isReviewOverlayVisible(
        showExportSheet = showExportSheet,
        showAddMovement = showAddMovement,
        activeFirstSave = activeFirstSave != null,
        jitTrigger = jitTrigger != null,
        pendingProfileMode = pendingProfileMode != null,
        pendingRestore = backupState.pendingRestore != null,
        showPostExportPaywall = settingsState.isDebug && settingsState.showPostExportPaywall,
        screenDialogOpen = screenHasOpenDialog,
        widgetJitOpen = showWidgetJit,
        widgetPromoVisible = widgetPromoOnScreen
    )
    val reviewCanShow = ReviewShowGate.canShow(
        route = currentDestination?.route,
        isResumed = reviewLifecycleState.isAtLeast(Lifecycle.State.RESUMED),
        isLoading = settingsState.isLoading,
        onboardingSeen = settingsState.settings.onboardingSeen,
        profileSelected = selectedProfileMode != null,
        overlayVisible = reviewOverlayVisible
    )
    SideEffect { onReviewGateChanged(reviewCanShow) }
    LaunchedEffect(reviewEligibleNow, reviewCanShow) {
        onReviewGateChanged(reviewCanShow)
        if (reviewEligibleNow && reviewCanShow) {
            onReviewMoment()
        }
    }
    val reformBottomRoutes = setOf(
        Screen.Dashboard.route,
        Screen.Movements.route,
        Screen.Statistics.route,
        Routes.QUARTER_DETAIL,
        Routes.SETTINGS,
        Routes.SETTINGS_PAGE
    )
    val showBottomBar = if (reformEnabled) {
        currentDestination?.route in reformBottomRoutes
    } else {
        currentDestination?.route in screens.map { it.route }
    }

    // S01: Bienvenida contextual en primer arranque sin movimientos ni onboarding_seen (solo cuando NavHost está montado)
    LaunchedEffect(
        settingsState.isLoading,
        selectedProfileMode,
        currentDestination?.route,
        settingsState.settings.onboardingSeen,
        skipWelcomeAfterAiChoice,
        dashboardState.isLoading,
        dashboardState.totalFacturas,
        dashboardState.totalIngresosCount
    ) {
        if (!welcomeShownHandled &&
            !settingsState.isLoading &&
            !skipWelcomeAfterAiChoice &&
            selectedProfileMode != null &&
            currentDestination != null &&
            !dashboardState.isLoading &&
            !settingsState.settings.onboardingSeen &&
            dashboardState.totalFacturas == 0 &&
            dashboardState.totalIngresosCount == 0
        ) {
            welcomeShownHandled = true
            navController.navigate(Routes.WELCOME) { launchSingleTop = true }
        }
    }

    fun openMovement(reference: MovementReference) {
        navController.navigate("movement/${reference.source.name}/${android.net.Uri.encode(reference.uuid)}") { launchSingleTop = true }
    }
    fun openByUuid(uuid: String, kind: String?) {
        scope.launch {
            val reference = navigationModel.resolve(uuid, kind) ?: MovementReference(
                if (kind == "INCOME") MovementSource.INCOME else MovementSource.INVOICE, uuid)
            openMovement(reference)
        }
    }
    fun openExportForDate(dateMillis: Long?) {
        if (dateMillis != null) {
            val cal = java.util.Calendar.getInstance().apply { timeInMillis = dateMillis }
            val q = (cal.get(java.util.Calendar.MONTH) / 3) + 1
            backupModel.setFiscalQuarter(cal.get(java.util.Calendar.YEAR), q)
        } else {
            backupModel.refreshFiscalSummary()
        }
        showExportSheet = true
    }

    LaunchedEffect(importedDocument) { if (importedDocument != null && selectedProfileMode != null) navController.navigate(Routes.CHATBOT) { launchSingleTop = true } }

    val floatingButton = when (currentDestination?.route) {
        // FAB del asistente en Inicio · Cristal tonal B+ (primaryContainer + aro primary).
        Screen.Dashboard.route -> {
            val style = dashboardFabStyle(MaterialTheme.colorScheme)
            val markColors = resolveFinAiAssistantMarkColors(
                containerColor = style.containerColor,
                contentColor = style.contentColor
            )
            FloatingButtonSpec(
                id = FloatingButtonIds.DASHBOARD_AI,
                icon = {
                    FinAiAssistantMark(
                        inkColor = markColors.ink,
                        accentColor = markColors.accent,
                        modifier = Modifier.size(24.dp)
                    )
                },
                contentDescription = stringResource(R.string.open_ai_assistant),
                onClick = {
                    settingsModel.markAssistantFabOnboardingSeen()
                    when (HomeAiAccess.entryAction(
                        byokKey = settingsState.settings.geminiApiKey,
                        hasManagedSubscription = hasManagedAiSubscription
                    )) {
                        HomeAiEntryAction.OPEN_CHAT ->
                            navController.navigate(Routes.CHATBOT) { launchSingleTop = true }
                        HomeAiEntryAction.SHOW_JIT ->
                            jitTrigger = com.gastos.feature.chatbot.AiJitTrigger.CHAT
                    }
                },
                shape = CircleShape,
                border = BorderStroke(style.borderWidth, style.borderColor),
                elevation = style.elevation,
                containerColor = style.containerColor,
                contentColor = style.contentColor,
                pressedOverlayColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.06f)
            )
        }
        Screen.Invoices.route -> if (reformEnabled) null else FloatingButtonSpec(
            id = FloatingButtonIds.EXPENSES_ADD,
            icon = { Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(24.dp)) },
            contentDescription = stringResource(R.string.new_expense),
            onClick = { navController.navigate("edit_invoice/0") { launchSingleTop = true } },
            shape = MaterialTheme.shapes.large,
            border = null,
            elevation = 3.dp,
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            pressedOverlayColor = Color.Black.copy(alpha = 0.10f)
        )
        Screen.Incomes.route -> if (reformEnabled) null else FloatingButtonSpec(
            id = FloatingButtonIds.INCOMES_ADD,
            icon = { Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(24.dp)) },
            contentDescription = stringResource(R.string.new_income),
            onClick = { navController.navigate("edit_income/0") { launchSingleTop = true } },
            shape = MaterialTheme.shapes.large,
            border = null,
            elevation = 3.dp,
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            pressedOverlayColor = Color.Black.copy(alpha = 0.10f)
        )
        else -> null
    }

    // Mientras la tarjeta del widget está activa se oculta el FAB del asistente (y su coachmark):
    // así ningún botón queda debajo a 130–200 % en ES/EN, ni en horizontal con el FAB a izquierda
    // o derecha, sin depender de la posición guardada del FAB.
    val visibleFloatingButton = floatingButton?.takeIf { !widgetPromoActive }

    val showAssistantFabOnboarding = !widgetPromoActive && shouldShowAssistantFabOnboarding(
        reformEnabled = reformEnabled,
        onDashboard = currentDestination?.route == Screen.Dashboard.route,
        fontScale = LocalDensity.current.fontScale,
        seen = settingsState.isLoading || settingsState.settings.assistantFabOnboardingSeen
    )

    LaunchedEffect(
        currentDestination?.route,
        dashboardState.totalFacturas,
        dashboardState.totalIngresosCount,
        dashboardState.totalGastosMes,
        dashboardState.totalIngresosMes,
        dashboardState.availableYears
    ) {
        if (currentDestination?.route?.startsWith("edit_") == true) {
            snackbarHostState.currentSnackbarData?.dismiss()
        }
        if (currentDestination?.route == Screen.Dashboard.route) {
            backupModel.refreshFiscalSummary()
        }
    }

    val quarterVatUiState = remember(
        backupState.fiscalSummary,
        backupState.isFiscalLoading,
        backupState.fiscalError,
        dashboardState.availableYears,
        backupState.fiscalYear,
        backupState.fiscalMonthOrQuarter
    ) {
        val summary = backupState.fiscalSummary
        val currentCal = java.util.Calendar.getInstance()
        val year = backupState.fiscalYear.takeIf { it > 0 } ?: currentCal.get(java.util.Calendar.YEAR)
        val quarter = ((backupState.fiscalMonthOrQuarter.coerceIn(1, 12) - 1) / 3) + 1
        if (summary == null) {
            com.gastos.feature.dashboard.QuarterVatUiState(
                periodLabel = "T$quarter $year",
                year = year,
                quarter = quarter,
                currency = defaultCurrency,
                availableYears = dashboardState.availableYears,
                isLoading = backupState.isFiscalLoading,
                hasError = backupState.fiscalError
            )
        } else {
            com.gastos.feature.dashboard.QuarterVatUiState(
                periodLabel = summary.period.label(),
                year = summary.period.year,
                quarter = quarter,
                outputQuota = summary.output.quota.toDouble(),
                inputQuota = summary.input.quota.toDouble(),
                result = summary.result.toDouble(),
                resultKind = when (summary.resultKind) {
                    com.gastos.feature.backup.VatResultKind.PAYABLE -> com.gastos.feature.dashboard.QuarterVatResultKind.PAY
                    com.gastos.feature.backup.VatResultKind.REFUNDABLE -> com.gastos.feature.dashboard.QuarterVatResultKind.REFUND
                    com.gastos.feature.backup.VatResultKind.ZERO -> com.gastos.feature.dashboard.QuarterVatResultKind.ZERO
                },
                outputDocuments = summary.output.documents,
                inputDocuments = summary.input.documents,
                totalExcluded = summary.totalExcluded,
                currency = summary.currency,
                isQuarterly = summary.period.type.name == "QUARTERLY",
                availableYears = dashboardState.availableYears,
                isLoading = backupState.isFiscalLoading,
                hasError = backupState.fiscalError,
                expensesWithoutVatInQuarter = summary.excludedExpenseMissingVat
            )
        }
    }

    if (!settingsState.isLoading && selectedProfileMode == null) {
        // Atribución real de Play Install Referrer (la misma que usa la bienvenida).
        // El extra del Intent se conserva como fallback documentado para deep links.
        val intentCampaign = remember(context) {
            (context as? android.app.Activity)?.intent?.getStringExtra("utm_campaign")
        }
        val campaign = attribution?.campaign?.slug ?: intentCampaign
        val onboardingMode = pendingProfileMode
        if (onboardingMode == null) {
            com.gastos.ui.welcome.ProfileModeSelectionScreen(
                onSelectMode = { mode ->
                    if (settingsState.isAiIncludedEnabled) {
                        // Paso 2 opcional: no se guarda el perfil hasta elegir cómo usar la IA.
                        pendingProfileMode = mode
                    } else {
                        settingsModel.updateUserProfileMode(mode)
                        settingsModel.markOnboardingSeen()
                    }
                },
                onRestoreBackup = { restoreBackupLauncher.launch(arrayOf("*/*")) },
                campaign = campaign
            )
        } else {
            com.gastos.ui.welcome.AiModeChoiceScreen(
                monthlyPrice = settingsState.aiPlanOffers
                    .firstOrNull { it.basePlanId == com.gastos.feature.settings.BillingCatalog.AI_BASE_PLAN_MONTHLY }
                    ?.priceSummary,
                onChoose = { choice ->
                    settingsModel.updateUserProfileMode(onboardingMode)
                    settingsModel.markOnboardingSeen()
                    // Con una petición del widget pendiente, el escáner o su JIT deciden el destino.
                    val route = if (widgetScanState.isActive) null else com.gastos.ui.welcome.postOnboardingRouteFor(choice)
                    if (route != null) skipWelcomeAfterAiChoice = true
                    pendingPostOnboardingRoute = route
                },
                onBack = { pendingProfileMode = null }
            )
        }
    } else {
    LaunchedEffect(pendingPostOnboardingRoute) {
        val route = pendingPostOnboardingRoute
        if (route != null) {
            pendingPostOnboardingRoute = null
            navController.navigate(route) { launchSingleTop = true }
        }
    }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            // Con bottomBar el Scaffold ya reserva su altura; el inset solo hace falta sin barra.
            SnackbarHost(
                snackbarHostState,
                modifier = Modifier
                    .then(
                        if (snackbarUsesNavigationInset(showBottomBar)) {
                            Modifier.navigationBarsPadding()
                        } else {
                            Modifier
                        }
                    )
                    .padding(bottom = snackbarBottomPadding(visibleFloatingButton != null))
            )
        },
        bottomBar = {
            if (showBottomBar) {
                if (reformEnabled) {
                    ReformBottomBar(
                        currentRoute = currentDestination?.route,
                        isAutonomo = isAutonomo,
                        onNavigate = { route ->
                            if (route == Screen.Dashboard.route) {
                                // Inicio siempre abre el dashboard. Se guarda el estado del
                                // carril actual (scroll/filtros) pero no se restaura encima:
                                // restoreState volvía a abrir Ajustes y demás pantallas.
                                navController.navigate(route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                }
                            } else {
                                navController.navigate(route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        },
                        onAdd = { showAddMovement = true }
                    )
                } else {
                NavigationBar {
                    screens.forEach { screen ->
                        val selected = currentDestination?.hierarchy?.any { it.route == screen.route } == true
                        NavigationBarItem(
                            icon = { if (selected) screen.selectedIcon() else screen.unselectedIcon() },
                            label = { Text(stringResource(screen.titleRes)) },
                            selected = selected,
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer
                            ),
                            onClick = {
                                navController.navigate(screen.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        )
                    }
                }
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            NavHost(
                navController = navController,
                startDestination = Screen.Dashboard.route,
                modifier = Modifier.padding(innerPadding)
            ) {
            composable(Routes.WELCOME) {
                val welcomeRestoreState = when {
                    backupState.restoreState is com.gastos.feature.backup.BackupRestoreState.Running ->
                        com.gastos.ui.welcome.WelcomeRestoreState.Restoring
                    backupState.backupResult?.success == true ->
                        com.gastos.ui.welcome.WelcomeRestoreState.Success
                    backupState.backupResult?.success == false ->
                        com.gastos.ui.welcome.WelcomeRestoreState.Error(backupState.backupResult?.message.orEmpty())
                    backupState.error != null ->
                        com.gastos.ui.welcome.WelcomeRestoreState.Error(backupState.error.orEmpty())
                    else -> com.gastos.ui.welcome.WelcomeRestoreState.Idle
                }
                com.gastos.ui.welcome.WelcomeScreen(
                    campaign = attribution?.campaign,
                    isAutonomo = isAutonomo,
                    restoreState = welcomeRestoreState,
                    onRegisterFirstExpense = {
                        settingsModel.markOnboardingSeen()
                        navController.popBackStack()
                        navController.navigate("edit_invoice/0") { launchSingleTop = true }
                    },
                    onRestoreBackup = {
                        restoreBackupLauncher.launch(arrayOf("*/*"))
                    },
                    onViewSummaryAfterRestore = {
                        settingsModel.markOnboardingSeen()
                        navController.popBackStack()
                    },
                    onDismiss = {
                        settingsModel.markOnboardingSeen()
                        navController.popBackStack()
                    },
                    onOpenPrivacy = {
                        navController.navigate("settings/${com.gastos.feature.settings.SettingsPage.HELP.name}")
                    }
                )
            }

            // Pantallas principales (con bottom bar)
            composable(Screen.Dashboard.route) {
                DashboardScreen(
                    viewModel = dashboardModel,
                    defaultCurrency = defaultCurrency,
                    isAutonomo = isAutonomo,
                    quarterVatState = quarterVatUiState,
                    onSelectQuarter = { yr, q -> backupModel.setFiscalQuarter(yr, q) },
                    onOpenVatDetail = { navController.navigate(Routes.QUARTER_DETAIL) { launchSingleTop = true } },
                    onExportForAdvisor = { openExportForDate(null) },
                    onRetryVat = { backupModel.refreshFiscalSummary() },
                    onRegisterExpense = { navController.navigate("edit_invoice/0") { launchSingleTop = true } },
                    onReviewExpenses = {
                        navController.navigate(
                            if (reformEnabled) Screen.Movements.route else Screen.Invoices.route
                        ) { launchSingleTop = true }
                    },
                    onNavigateToChat = {
                        when (HomeAiAccess.entryAction(
                            byokKey = settingsState.settings.geminiApiKey,
                            hasManagedSubscription = hasManagedAiSubscription
                        )) {
                            HomeAiEntryAction.OPEN_CHAT ->
                                navController.navigate(Routes.CHATBOT) { launchSingleTop = true }
                            HomeAiEntryAction.SHOW_JIT ->
                                jitTrigger = com.gastos.feature.chatbot.AiJitTrigger.CHAT
                        }
                    },
                    onScanTicket = {
                        when (HomeAiAccess.entryAction(
                            byokKey = settingsState.settings.geminiApiKey,
                            hasManagedSubscription = hasManagedAiSubscription
                        )) {
                            HomeAiEntryAction.OPEN_CHAT ->
                                navController.navigate(Routes.CHATBOT) { launchSingleTop = true }
                            HomeAiEntryAction.SHOW_JIT ->
                                jitTrigger = com.gastos.feature.chatbot.AiJitTrigger.SCAN
                        }
                    },
                    onNavigateToSettings = { navController.navigate(Routes.SETTINGS) },
                    onNavigateToAccount = {
                        navController.navigate("settings/${com.gastos.feature.settings.SettingsPage.ACCOUNT.name}") {
                            launchSingleTop = true
                        }
                    },
                    onNavigateToBackup = {
                        navController.navigate(Routes.BACKUP) { launchSingleTop = true }
                    },
                    onOpenReference = ::openMovement,
                    isPro = settingsState.isPremium,
                    onOpenPro = { navController.navigate(Routes.PREMIUM) { launchSingleTop = true } },
                    widgetPromo = widgetPromoUiState,
                    onWidgetPromoDisplayed = {
                        widgetPromoSession.onDisplayed()
                        onWidgetPromoShown()
                    },
                    onWidgetPromoAdd = {
                        // Al abrirse el diálogo del lanzador la Activity pasa a pausa y la tarjeta
                        // se oculta (promoBaseReady exige isResumed). Si se cancela, vuelve durante
                        // esta visita; si se ancla, la comprobación al reanudar la mantiene oculta.
                        when (WidgetPin.request2x1(context)) {
                            WidgetPinOutcome.REQUESTED -> Unit
                            WidgetPinOutcome.UNSUPPORTED,
                            WidgetPinOutcome.FAILED -> widgetPromoSession.switchToFallback()
                        }
                    },
                    onWidgetPromoDismiss = { widgetPromoSession.clearVisit() },
                    onWidgetPinFallbackDismiss = { widgetPromoSession.clearVisit() }
                )
            }
            composable(Screen.Movements.route) {
                MovementsScreen(
                    isAutonomo = isAutonomo,
                    onNavigateToExpense = { id -> navController.navigate("edit_invoice/$id") { launchSingleTop = true } },
                    onNavigateToIncome = { id -> navController.navigate("edit_income/$id") { launchSingleTop = true } },
                    onOpenMovement = ::openMovement,
                    onExportForAdvisor = { startMillis -> openExportForDate(startMillis) }
                )
            }
            composable(Screen.Statistics.route) {
                StatisticsScreen(defaultCurrency = defaultCurrency)
            }

            composable(Screen.Invoices.route) {
                InvoicesScreen(
                    isAutonomo = isAutonomo,
                    onNavigateToEdit = { id -> navController.navigate("edit_invoice/$id") { launchSingleTop = true } },
                    onOpenMovement = ::openMovement,
                    onExportForAdvisor = { startMillis -> openExportForDate(startMillis) }
                )
            }
            composable(Screen.Incomes.route) {
                IncomesScreen(
                    isAutonomo = isAutonomo,
                    onNavigateToEdit = { id -> navController.navigate("edit_income/$id") { launchSingleTop = true } },
                    onOpenMovement = ::openMovement,
                    onExportForAdvisor = { startMillis -> openExportForDate(startMillis) }
                )
            }

            composable(Routes.QUARTER_DETAIL) {
                com.gastos.feature.backup.QuarterVatDetailScreen(
                    summary = backupState.fiscalSummary,
                    countryCode = settingsState.settings.defaultCountry,
                    manualInputs = backupState.fiscalSummary?.quarter?.manual,
                    onSaveManualInputs = { inputs ->
                        backupModel.saveFiscalManualInputs(inputs.year, inputs.quarter,
                            inputs.amortizations.toDouble(), inputs.hardToJustifyAdjustment.toDouble(),
                            inputs.previous130Payments?.toDouble(), inputs.vatCompensation.toDouble(),
                            inputs.prior130NegativeBalance.toDouble())
                    },
                    showFiscalSetupNotice = backupState.showFiscalSetupNotice,
                    onDismissFiscalSetupNotice = backupModel::dismissFiscalSetupNotice,
                    onNavigateBack = { navController.popBackStack() },
                    onExportForAdvisor = { openExportForDate(null) },
                    onReviewExpenses = {
                        navController.navigate(
                            if (reformEnabled) Screen.Movements.route else Screen.Invoices.route
                        ) { launchSingleTop = true }
                    },
                    onRegisterExpense = { navController.navigate("edit_invoice/0") { launchSingleTop = true } },
                    onOpenRegionalSettings = {
                        navController.navigate("settings/${com.gastos.feature.settings.SettingsPage.PREFERENCES.name}")
                    },
                    onRetry = { backupModel.refreshFiscalSummary() },
                    contentWindowInsets = if (reformEnabled) WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets
                )
            }

            composable(Routes.CALENDAR) {
                com.gastos.feature.dashboard.CalendarFullScreen(
                    viewModel = dashboardModel,
                    onNavigateBack = { navController.popBackStack() },
                    onAddExpenseForDate = { dateMillis ->
                        navController.navigate("edit_invoice/0?date=$dateMillis") { launchSingleTop = true }
                    },
                    onAddIncomeForDate = { dateMillis ->
                        navController.navigate("edit_income/0?date=$dateMillis") { launchSingleTop = true }
                    },
                    onOpenMovement = ::openMovement
                )
            }

            // Pantallas secundarias (sin bottom bar)
            composable(Routes.CHATBOT) {
                ChatbotScreen(
                    importedUri = importedDocument, onImportConsumed = onImportConsumed,
                    onOpenDocument = { record -> openByUuid(record.uuid, if (record.isIncome) "INCOME" else "EXPENSE") },
                    onOpenReceipt = ::openByUuid,
                    onManualEntry = { income -> navController.navigate(if (income) "edit_income/0" else "edit_invoice/0") },
                    onNavigateToSettings = { navController.navigate(Routes.SETTINGS) },
                    isAiIncludedEnabled = settingsState.isAiIncludedEnabled,
                    aiMonthlyPrice = settingsState.aiPlanOffers
                        .firstOrNull { it.basePlanId == com.gastos.feature.settings.BillingCatalog.AI_BASE_PLAN_MONTHLY }
                        ?.priceSummary,
                    onNavigateToAiIncluded = {
                        navController.navigate("premium?focus=ai") { launchSingleTop = true }
                    },
                    onNavigateToGeminiSettings = {
                        navController.navigate("settings/${com.gastos.feature.settings.SettingsPage.GEMINI.name}") {
                            launchSingleTop = true
                        }
                    },
                    onNavigateBack = { navController.popBackStack() },
                    widgetScanAction = widgetScanState.action.takeIf {
                        hasWidgetAiAccess && !settingsState.isLoading && selectedProfileMode != null
                    },
                    onWidgetScanConsumed = { consumed ->
                        onWidgetScanStateChange(WidgetScanFlow.consume(widgetScanState, consumed))
                    },
                    onCaptureSaved = {
                        widgetPromoSession.onCaptureSaved()
                        onCaptureSaved()
                    }
                )
            }
            composable(Routes.AUTOMATION) { com.gastos.automation.AutomationScreen(onBack = { navController.popBackStack() }, onOpenMovement = { openByUuid(it, "EXPENSE") }) }
            composable(Routes.WALLET) {
                com.gastos.automation.AutomationScreen(
                    onBack = { navController.popBackStack() },
                    onOpenMovement = { openByUuid(it, "EXPENSE") },
                    initialSection = com.gastos.automation.AutomationSection.WALLET
                )
            }
            composable(Routes.MOVEMENT) {
                MovementDetailScreen(
                    onBack = { navController.popBackStack() },
                    onEdit = { income, id ->
                        navController.navigate(if (income) "edit_income/$id" else "edit_invoice/$id")
                    },
                    isAutonomo = isAutonomo
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    onNavigateBack = { navController.popBackStack() }, viewModel = settingsModel,
                    showBack = !reformEnabled,
                    embeddedInShell = reformEnabled,
                    onNavigateToAutomation = { navController.navigate(Routes.AUTOMATION) },
                    onNavigateToWallet = { navController.navigate(Routes.WALLET) { launchSingleTop = true } },
                    onNavigateToPremium = { navController.navigate(Routes.PREMIUM) },
                    onNavigateToBackup = { navController.navigate(Routes.BACKUP) { launchSingleTop = true } },
                    onNavigateToSection = { section -> navController.navigate("settings/${section.name}") },
                    onNavigateToPersonalize = { navController.navigate(Routes.PERSONALIZE) },
                    onNavigateToWelcome = { navController.navigate(Routes.WELCOME) { launchSingleTop = true } },
                    onReformActivated = { navController.popBackStack(Screen.Dashboard.route, inclusive = false) },
                    onDialogVisibilityChanged = onScreenDialogVisibilityChanged
                )
            }
            composable(Routes.SETTINGS_PAGE) { entry ->
                val section = entry.arguments?.getString("section")?.let { runCatching { com.gastos.feature.settings.SettingsPage.valueOf(it) }.getOrNull() }
                    ?: com.gastos.feature.settings.SettingsPage.OVERVIEW
                SettingsScreen(
                    onNavigateBack = { navController.popBackStack() },
                    viewModel = settingsModel,
                    page = section,
                    embeddedInShell = reformEnabled,
                    onNavigateToPremium = {
                        navController.navigate("premium?focus=ai") { launchSingleTop = true }
                    },
                    onNavigateToWelcome = { navController.navigate(Routes.WELCOME) { launchSingleTop = true } },
                    onReformActivated = { navController.popBackStack(Screen.Dashboard.route, inclusive = false) },
                    onDialogVisibilityChanged = onScreenDialogVisibilityChanged
                )
            }
            composable(Routes.PERSONALIZE) {
                DashboardScreen(
                    viewModel = dashboardModel,
                    defaultCurrency = defaultCurrency,
                    customizationOnly = true,
                    onNavigateBack = { navController.popBackStack() }
                )
            }
            composable(
                route = "${Routes.PREMIUM}?focus={focus}",
                arguments = listOf(
                    androidx.navigation.navArgument("focus") {
                        type = androidx.navigation.NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                )
            ) { entry ->
                PremiumScreen(
                    onNavigateBack = { navController.popBackStack() },
                    viewModel = settingsModel,
                    focusAiIncluded = premiumFocusAiIncluded(entry.arguments?.getString("focus"))
                )
            }
            navigation(startDestination = Routes.BACKUP, route = "data_graph") {
                composable(Routes.BACKUP) { entry ->
                    val parent = remember(entry) { navController.getBackStackEntry("data_graph") }
                    val scopedBackupModel: com.gastos.feature.backup.BackupViewModel = hiltViewModel(parent)
                    BackupScreen(onNavigateBack = { navController.popBackStack() }, viewModel = scopedBackupModel,
                        page = com.gastos.feature.backup.DataPage.OVERVIEW,
                        onNavigateToSection = { navController.navigate("backup/${it.name}") },
                        onNavigateToPremium = { navController.navigate(Routes.PREMIUM) },
                        onNavigateToRegionalSettings = {
                            navController.navigate("settings/${com.gastos.feature.settings.SettingsPage.PREFERENCES.name}")
                        },
                        onDialogVisibilityChanged = onScreenDialogVisibilityChanged)
                }
                composable(Routes.DATA_PAGE) { entry ->
                    val parent = remember(entry) { navController.getBackStackEntry("data_graph") }
                    val scopedBackupModel: com.gastos.feature.backup.BackupViewModel = hiltViewModel(parent)
                    val page = entry.arguments?.getString("section")?.let { runCatching { com.gastos.feature.backup.DataPage.valueOf(it) }.getOrNull() }
                        ?: com.gastos.feature.backup.DataPage.OVERVIEW
                    BackupScreen(onNavigateBack = { navController.popBackStack() }, viewModel = scopedBackupModel, page = page,
                        onNavigateToPremium = { navController.navigate(Routes.PREMIUM) },
                        onNavigateToRegionalSettings = {
                            navController.navigate("settings/${com.gastos.feature.settings.SettingsPage.PREFERENCES.name}")
                        },
                        onDialogVisibilityChanged = onScreenDialogVisibilityChanged)
                }
            }
            composable(
                route = Routes.EDIT_INVOICE,
                arguments = listOf(
                    androidx.navigation.navArgument("invoiceId") { type = androidx.navigation.NavType.StringType },
                    androidx.navigation.navArgument("date") { type = androidx.navigation.NavType.StringType; nullable = true; defaultValue = null }
                )
            ) { backStackEntry ->
                val invoiceId = backStackEntry.arguments?.getString("invoiceId")?.toLongOrNull() ?: 0L
                val dateMillis = backStackEntry.arguments?.getString("date")?.toLongOrNull()
                EditInvoiceScreen(
                    invoiceId = invoiceId,
                    initialDateMillis = dateMillis,
                    onNavigateBack = { navController.popBackStack() },
                    onSaved = { savedId, provider, total, currency, vatPercent, date ->
                        if (!settingsState.settings.firstExpenseSavedShown) {
                            settingsModel.markFirstExpenseSavedShown()
                            activeFirstSave = com.gastos.common.design.FirstSaveEvent.FirstExpense(
                                invoiceId = savedId,
                                provider = provider,
                                total = total,
                                currency = currency,
                                vatPercent = vatPercent,
                                dateMillis = date
                            )
                        } else {
                            scope.launch {
                                if (isAutonomo) {
                                    val res = snackbarHostState.showSnackbar(
                                        message = "Gasto guardado",
                                        actionLabel = "Exportar para gestoría",
                                        duration = SnackbarDuration.Short
                                    )
                                    if (res == SnackbarResult.ActionPerformed) {
                                        openExportForDate(date)
                                    }
                                } else {
                                    snackbarHostState.showSnackbar(message = "Gasto guardado", duration = SnackbarDuration.Short)
                                }
                            }
                        }
                    },
                    onScanWithAi = {
                        when (HomeAiAccess.entryAction(
                            byokKey = settingsState.settings.geminiApiKey,
                            hasManagedSubscription = hasManagedAiSubscription
                        )) {
                            HomeAiEntryAction.OPEN_CHAT -> navController.navigate(Routes.CHATBOT)
                            HomeAiEntryAction.SHOW_JIT ->
                                jitTrigger = com.gastos.feature.chatbot.AiJitTrigger.SCAN
                        }
                    }
                )
            }
            composable(
                route = Routes.EDIT_INCOME,
                arguments = listOf(
                    androidx.navigation.navArgument("incomeId") { type = androidx.navigation.NavType.StringType },
                    androidx.navigation.navArgument("date") { type = androidx.navigation.NavType.StringType; nullable = true; defaultValue = null }
                )
            ) { backStackEntry ->
                val incomeId = backStackEntry.arguments?.getString("incomeId")?.toLongOrNull() ?: 0L
                val dateMillis = backStackEntry.arguments?.getString("date")?.toLongOrNull()
                EditIncomeScreen(
                    incomeId = incomeId,
                    initialDateMillis = dateMillis,
                    onNavigateBack = { navController.popBackStack() },
                    onSaved = { concept, amount, currency, irpfPercent ->
                        if (!settingsState.settings.firstIncomeSavedShown) {
                            settingsModel.markFirstIncomeSavedShown()
                            activeFirstSave = com.gastos.common.design.FirstSaveEvent.FirstIncome(
                                concept = concept,
                                amount = amount,
                                currency = currency,
                                irpfPercent = irpfPercent
                            )
                        } else {
                            scope.launch {
                                snackbarHostState.showSnackbar(message = "Ingreso guardado", duration = SnackbarDuration.Short)
                            }
                        }
                    }
                )
            }
            }

            visibleFloatingButton?.let { spec ->
                MovableFloatingActionButton(
                    id = spec.id,
                    position = floatingButtonPositions[spec.id] ?: FloatingButtonPosition(),
                    bottomContentPadding = innerPadding.calculateBottomPadding(),
                    icon = spec.icon,
                    contentDescription = spec.contentDescription,
                    onClick = spec.onClick,
                    onPositionChanged = { position ->
                        onFloatingButtonPositionChanged(spec.id, position)
                    },
                    onDragStarted = {
                        if (spec.id == FloatingButtonIds.DASHBOARD_AI) {
                            settingsModel.markAssistantFabOnboardingSeen()
                        }
                    },
                    shape = spec.shape,
                    border = spec.border,
                    elevation = spec.elevation,
                    containerColor = spec.containerColor,
                    contentColor = spec.contentColor,
                    pressedOverlayColor = spec.pressedOverlayColor
                )
            }
            if (showAssistantFabOnboarding) {
                AssistantFabCoachMark(
                    onDismiss = { settingsModel.markAssistantFabOnboardingSeen() },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(
                            end = 16.dp,
                            bottom = innerPadding.calculateBottomPadding() + 16.dp + 56.dp + 12.dp
                        )
                )
            }
        }
    }
    }

    // S05: Primer gasto/ingreso guardado
    activeFirstSave?.let { event ->
        com.gastos.common.design.SaveResultSheet(
            event = event,
            isAutonomo = isAutonomo,
            onExportForAdvisor = { dateMillis -> openExportForDate(dateMillis) },
            onAddVat = { id -> navController.navigate("edit_invoice/$id") { launchSingleTop = true } },
            onViewSummary = { navController.navigate(Screen.Dashboard.route) { launchSingleTop = true } },
            onContinueRegistering = {},
            onDismiss = { activeFirstSave = null }
        )
    }

    // Diálogo de contraseña y aprobación de Sheets para restaurar copia .finai desde Welcome o Inicio
    backupState.pendingRestore?.let { pending ->
        val running = backupState.restoreState as? com.gastos.feature.backup.BackupRestoreState.Running
        AlertDialog(
            onDismissRequest = {
                if (running == null) {
                    restorePassword = ""
                    backupModel.dismissRestore()
                }
            },
            title = { Text("Restaurar copia .finai") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val expLabel = if (pending.preview.invoiceCount == 1) "1 gasto" else "${pending.preview.invoiceCount} gastos"
                    val incLabel = if (pending.preview.incomeCount == 1) "1 ingreso" else "${pending.preview.incomeCount} ingresos"
                    Text(
                        text = "$expLabel · $incLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = restorePassword,
                        onValueChange = { restorePassword = it },
                        label = { Text("Contraseña de la copia") },
                        singleLine = true,
                        enabled = running == null,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    backupState.restoreSheetsImpact?.let { impact ->
                        Text(stringResource(com.gastos.feature.backup.R.string.restore_sheets_scope, impact.expenses, impact.incomes))
                        Text(
                            "https://docs.google.com/spreadsheets/d/${impact.workbookId}/edit",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (running != null && backupState.restoreSheetsImpact == null) {
                        Row(
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                            Text(running.stage, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                if (backupState.restoreSheetsImpact != null) {
                    TextButton(onClick = backupModel::confirmRestoreSheets) {
                        Text(stringResource(com.gastos.feature.backup.R.string.restore_sheets_confirm))
                    }
                } else if (running == null) {
                    Button(
                        onClick = {
                            val pwd = restorePassword
                            restorePassword = ""
                            backupModel.restorePendingBackup(context, pwd)
                        },
                        enabled = restorePassword.isNotBlank()
                    ) { Text("Restaurar") }
                }
            },
            dismissButton = {
                if (running == null || running.canCancel) {
                    TextButton(onClick = {
                        restorePassword = ""
                        if (running == null) backupModel.dismissRestore() else backupModel.cancelRestore()
                    }) { Text("Cancelar") }
                }
            }
        )
    }

    // S07: Exportar para gestoría (único ModalBottomSheet; se cierra antes del chooser)
    if (showExportSheet) {
        com.gastos.feature.backup.ExportAdvisorSheet(
            summary = backupState.fiscalSummary,
            isPro = settingsState.isPremium,
            isFiscalLoading = backupState.isFiscalLoading,
            isExporting = backupState.isExporting,
            errorMessage = backupState.exportResult?.takeIf { !it.success }?.message,
            onExportSummaryPdf = {
                backupModel.shareFiscalSummary(com.gastos.feature.backup.ReportFormat.PDF) {
                    if (!settingsState.isPremium && !settingsState.settings.paywallShown) {
                        settingsModel.setPendingPaywall(true)
                    }
                }
            },
            onExportSummaryCsv = {
                backupModel.shareFiscalSummary(com.gastos.feature.backup.ReportFormat.CSV)
            },
            onExportLedgerCsv = {
                backupModel.shareExpenseLedgerCsv()
            },
            onOpenPro = { navController.navigate(Routes.PREMIUM) { launchSingleTop = true } },
            onReviewExcluded = { navController.navigate(Routes.QUARTER_DETAIL) { launchSingleTop = true } },
            onRegisterExpense = { navController.navigate("edit_invoice/0") { launchSingleTop = true } },
            onShareOtherReport = {
                navController.navigate("backup/${com.gastos.feature.backup.DataPage.REPORTS.name}") { launchSingleTop = true }
            },
            onRetryFiscal = { backupModel.refreshFiscalSummary() },
            onCancelExport = backupModel::cancelReport,
            onDismiss = { showExportSheet = false }
        )
    }

    // S08: Paywall contextual tras exportación real (en ON_RESUME, sin timer)
    if (!com.gastos.domain.onboarding.OnboardingConfig.STATIC_PRO_FLOW &&
        settingsState.isDebug && settingsState.showPostExportPaywall && !showExportSheet) {
        com.gastos.feature.settings.PostExportPaywallSheet(
            onDismiss = settingsModel::dismissPostExportPaywall
        )
    }

    // S10.2: JIT de IA cuando no hay clave ni plan
    if (showWidgetJit) {
        com.gastos.feature.chatbot.AiJitSheet(
            trigger = com.gastos.feature.chatbot.AiJitTrigger.SCAN,
            isAiIncludedEnabled = settingsState.isAiIncludedEnabled,
            aiMonthlyPrice = settingsState.aiPlanOffers
                .firstOrNull { it.basePlanId == com.gastos.feature.settings.BillingCatalog.AI_BASE_PLAN_MONTHLY }
                ?.priceSummary,
            onUseOwnGeminiKey = {
                onWidgetScanStateChange(WidgetScanFlow.waitingForAccess(widgetScanState))
                navController.navigate("settings/${com.gastos.feature.settings.SettingsPage.GEMINI.name}") { launchSingleTop = true }
            },
            onActivateAiIncluded = {
                onWidgetScanStateChange(WidgetScanFlow.waitingForAccess(widgetScanState))
                navController.navigate("premium?focus=ai") { launchSingleTop = true }
            },
            onContinueManual = {
                onWidgetScanStateChange(WidgetScanFlow.clear(widgetScanState))
                navController.navigate("edit_invoice/0") { launchSingleTop = true }
            },
            onOpenPrivacyInfo = {
                onWidgetScanStateChange(WidgetScanFlow.clear(widgetScanState))
                navController.navigate("settings/${com.gastos.feature.settings.SettingsPage.HELP.name}") { launchSingleTop = true }
            },
            onDismiss = { onWidgetScanStateChange(WidgetScanFlow.clear(widgetScanState)) }
        )
    } else jitTrigger?.let { trigger ->
        com.gastos.feature.chatbot.AiJitSheet(
            trigger = trigger,
            isAiIncludedEnabled = settingsState.isAiIncludedEnabled,
            aiMonthlyPrice = settingsState.aiPlanOffers
                .firstOrNull { it.basePlanId == com.gastos.feature.settings.BillingCatalog.AI_BASE_PLAN_MONTHLY }
                ?.priceSummary,
            onUseOwnGeminiKey = {
                jitTrigger = null
                navController.navigate("settings/${com.gastos.feature.settings.SettingsPage.GEMINI.name}") { launchSingleTop = true }
            },
            onActivateAiIncluded = {
                jitTrigger = null
                navController.navigate("premium?focus=ai") { launchSingleTop = true }
            },
            onContinueManual = { jitTrigger = null },
            onOpenPrivacyInfo = {
                jitTrigger = null
                navController.navigate("settings/${com.gastos.feature.settings.SettingsPage.HELP.name}") { launchSingleTop = true }
            },
            onDismiss = { jitTrigger = null }
        )
    }

    if (showAddMovement) {
        AlertDialog(
            onDismissRequest = { showAddMovement = false },
            title = { Text(stringResource(R.string.add_movement_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            showAddMovement = false
                            navController.navigate("edit_invoice/0") { launchSingleTop = true }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    ) { Text(stringResource(R.string.new_expense)) }
                    OutlinedButton(
                        onClick = {
                            showAddMovement = false
                            navController.navigate("edit_income/0") { launchSingleTop = true }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    ) { Text(stringResource(R.string.new_income)) }
                }
            },
            confirmButton = {}
        )
    }
}

/** El aviso de primera vez solo aplica al tema 2.0 y cuando la fila no está visible. */
internal fun shouldShowAssistantFabOnboarding(
    reformEnabled: Boolean,
    onDashboard: Boolean,
    fontScale: Float,
    seen: Boolean
): Boolean = reformEnabled && onDashboard && !seen && fontScale < 1.3f

/** `premium?focus=ai` abre la suscripción de IA Incluida arriba del todo. */
internal fun premiumFocusAiIncluded(focus: String?): Boolean =
    focus?.equals("ai", ignoreCase = true) == true

/** Con bottomBar, el Scaffold ya deja el snackbar sobre la NavigationBar. */
internal fun snackbarUsesNavigationInset(showBottomBar: Boolean): Boolean = !showBottomBar

/** 80 dp sobre los flotantes; 16 dp cuando la pantalla no tiene FAB. */
internal fun snackbarBottomPadding(hasFloatingButton: Boolean): Dp =
    if (hasFloatingButton) 80.dp else 16.dp


/**
 * A 200 % la etiqueta «Ajustes» no cabe en un carril de 82 dp. Por encima de 1,5× se ocultan
 * las cinco etiquetas; el icono conserva su `contentDescription` para TalkBack.
 */
internal fun bottomBarLabelsVisible(fontScale: Float): Boolean = fontScale <= 1.5f

/** Barra 2.0: Inicio, Movimientos, `+`, Estadísticas/Trimestre y Ajustes en 5 carriles. */
@Composable
private fun ReformBottomBar(
    currentRoute: String?,
    isAutonomo: Boolean,
    onNavigate: (String) -> Unit,
    onAdd: () -> Unit
) {
    val fontScale = LocalDensity.current.fontScale
    val screenWidthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    val alwaysShowLabel = fontScale <= 1.3f
    val showLabels = bottomBarLabelsVisible(fontScale)
    val compactLabels = fontScale > 1.0f || screenWidthDp < 430
    NavigationBar {
        NavigationBarItem(
            selected = currentRoute == Screen.Dashboard.route,
            onClick = { onNavigate(Screen.Dashboard.route) },
            icon = { Icon(Icons.Filled.Home, contentDescription = stringResource(R.string.dashboard_title)) },
            label = if (showLabels) {
                { Text(stringResource(R.string.dashboard_title), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) }
            } else {
                null
            },
            alwaysShowLabel = alwaysShowLabel,
            modifier = Modifier.weight(1f)
        )
        NavigationBarItem(
            selected = currentRoute == Screen.Movements.route,
            onClick = { onNavigate(Screen.Movements.route) },
            icon = {
                Icon(
                    Icons.AutoMirrored.Filled.List,
                    contentDescription = stringResource(R.string.movements_title)
                )
            },
            label = if (showLabels) {
                {
                    Text(
                        stringResource(if (compactLabels) R.string.movements_title_short else R.string.movements_title),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            } else {
                null
            },
            alwaysShowLabel = alwaysShowLabel,
            modifier = Modifier.weight(1f)
        )
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            FilledIconButton(
                onClick = onAdd,
                modifier = Modifier.size(56.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(
                    Icons.Filled.Add,
                    contentDescription = stringResource(R.string.add_movement_title)
                )
            }
        }
        NavigationBarItem(
            selected = if (isAutonomo) {
                currentRoute == Routes.QUARTER_DETAIL
            } else {
                currentRoute == Screen.Statistics.route
            },
            onClick = {
                onNavigate(if (isAutonomo) Routes.QUARTER_DETAIL else Screen.Statistics.route)
            },
            icon = {
                Icon(
                    if (isAutonomo) Icons.Filled.CalendarMonth else Icons.Filled.BarChart,
                    contentDescription = stringResource(
                        if (isAutonomo) R.string.quarter_title else R.string.statistics_title
                    )
                )
            },
            label = if (showLabels) {
                {
                    val labelRes = when {
                        isAutonomo && compactLabels -> R.string.quarter_title_short
                        isAutonomo -> R.string.quarter_title
                        compactLabels -> R.string.statistics_title_short
                        else -> R.string.statistics_title
                    }
                    Text(stringResource(labelRes), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                }
            } else {
                null
            },
            alwaysShowLabel = alwaysShowLabel,
            modifier = Modifier.weight(1f)
        )
        NavigationBarItem(
            selected = currentRoute == Routes.SETTINGS || currentRoute == Routes.SETTINGS_PAGE,
            onClick = { onNavigate(Routes.SETTINGS) },
            icon = { Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.settings_title)) },
            label = if (showLabels) {
                { Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) }
            } else {
                null
            },
            alwaysShowLabel = alwaysShowLabel,
            modifier = Modifier.weight(1f)
        )
    }
}
