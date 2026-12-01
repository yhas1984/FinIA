package com.gastos

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gastos.domain.attribution.InstallAttributionStore
import com.gastos.domain.attribution.InstallReferrerGateway
import com.gastos.domain.review.InAppReviewTracker
import com.gastos.extension.SafeLog
import com.gastos.review.ReviewLaunchCoordinator
import com.gastos.review.ReviewLaunchHandler
import com.google.android.play.core.review.ReviewManagerFactory
import javax.inject.Inject
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.navigation
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import kotlinx.coroutines.launch
import com.gastos.domain.model.*
import com.gastos.ui.movement.*
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.gastos.feature.dashboard.DashboardScreen
import com.gastos.feature.invoices.InvoicesScreen
import com.gastos.feature.invoices.EditInvoiceScreen
import com.gastos.feature.incomes.IncomesScreen
import com.gastos.feature.incomes.EditIncomeScreen
import com.gastos.feature.settings.SettingsScreen
import com.gastos.feature.settings.SettingsViewModel
import com.gastos.feature.settings.PremiumScreen
import com.gastos.feature.backup.BackupScreen
import com.gastos.feature.chatbot.ChatbotScreen
import com.gastos.repository.FloatingButtonIds
import com.gastos.repository.FloatingButtonPosition
import com.gastos.ui.theme.GastosEIngresosTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var installAttributionStore: InstallAttributionStore
    @Inject lateinit var installReferrerGateway: InstallReferrerGateway
    @Inject lateinit var inAppReviewTracker: InAppReviewTracker

    private var importedDocument by mutableStateOf<android.net.Uri?>(null)

    /**
     * Guard de proceso (compartido entre recreaciones de la activity) para no lanzar la review dos
     * veces al rotar antes de que se escriba `markReviewAsked()`. Se libera solo si la petición falla.
     */
    private val reviewLaunchCoordinator = ReviewLaunchCoordinator.process

    /**
     * Cablea el `Task` de `launchReviewFlow` al guard: solo marca la reseña como pedida si el
     * `Task` termina con éxito (el fallo puede ser asíncrono); si falla, libera el guard.
     */
    private val reviewLaunchHandler = ReviewLaunchHandler(reviewLaunchCoordinator)
    private fun receiveDocument(intent: android.content.Intent?) {
        if (intent?.action == android.content.Intent.ACTION_SEND && (intent.type == "application/pdf" || intent.type?.startsWith("image/") == true)) {
            @Suppress("DEPRECATION")
            val source: android.net.Uri? = intent.getParcelableExtra(android.content.Intent.EXTRA_STREAM)
            if (source?.scheme == "content") importedDocument = source
        }
    }
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receiveDocument(intent)
    }
    override fun onSaveInstanceState(outState: Bundle) {
        importedDocument?.let { outState.putString("pending_document", it.toString()) }
        super.onSaveInstanceState(outState)
    }

    private val notificationPermissionLauncher =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }

    /**
     * Pide una sola vez el permiso de notificaciones (Android 13+), necesario para
     * los recordatorios diarios y la confirmación de gastos de Google Wallet.
     */
    private fun requestNotificationPermissionOnce() {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val preferences = getSharedPreferences("finai_notifications", MODE_PRIVATE)
        if (preferences.getBoolean("permission_requested", false)) return
        preferences.edit().putBoolean("permission_requested", true).apply()
        notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    /**
     * Re-engancha el listener de avisos si MIUI/Doze lo dejó muerto. Coste cero cuando ya está vivo: solo se
     * pide rebind si el servicio no ha conectado en esta sesión de la app. Evita que un pago se pierda en
     * silencio mientras el usuario no toca el teléfono (16-oct-2026: el aviso de las 12:12 quedó huérfano
     * porque el servicio murió al actualizar la app a las 11:51 y no revivió hasta las 13:04).
     */
    private fun reviveWalletCapture() {
        try {
            // Solo si el listener no está conectado en este proceso: no molesta cuando ya está vivo y garantiza la
            // reconexión (con su recuperación de avisos) cuando MIUI lo dejó muerto. Dentro del mismo proceso,
            // valor 0 significa "proceso recién arrancado o listener desconectado".
            if (WalletNotificationService.connectedAt > 0L) return
            val component = android.content.ComponentName(this, WalletNotificationService::class.java)
            android.service.notification.NotificationListenerService.requestRebind(component)
            SafeLog.i("FinAI", "WalletNotificationService rebind solicitado (captura de pagos viva)")
        } catch (_: Exception) {
            // Best-effort: nunca debe afectar a la app.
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
                if (!request.isSuccessful) {
                    reviewLaunchCoordinator.release()
                    return@addOnCompleteListener
                }
                reviewLaunchHandler.launch(
                    launchAction = { manager.launchReviewFlow(this@MainActivity, request.result) },
                    onMarkAsked = {
                        lifecycleScope.launch { runCatching { inAppReviewTracker.markReviewAsked() } }
                    }
                )
            }
        }.onFailure {
            reviewLaunchCoordinator.release()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            runCatching { installAttributionStore.captureOnceIfNeeded(installReferrerGateway) }
        }
        requestNotificationPermissionOnce()
        if (savedInstanceState == null) receiveDocument(intent)
        else importedDocument = savedInstanceState.getString("pending_document")?.let(android.net.Uri::parse)
        enableEdgeToEdge()
        setContent {
            val settingsViewModel: SettingsViewModel = viewModel()
            val uiState by settingsViewModel.uiState.collectAsStateWithLifecycle()
            val isReviewEligible by inAppReviewTracker.isEligibleForReview.collectAsStateWithLifecycle(initialValue = false)
            val lifecycleOwner = LocalLifecycleOwner.current

            LaunchedEffect(isReviewEligible) {
                if (isReviewEligible) {
                    launchInAppReviewIfEligible()
                }
            }

            DisposableEffect(lifecycleOwner, settingsViewModel) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        settingsViewModel.onAppResumed()
                        this@MainActivity.reviveWalletCapture()
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            GastosEIngresosTheme(darkMode = uiState.settings.darkMode) {
                FinAIApp(
                    importedDocument = importedDocument,
                    onImportConsumed = { importedDocument = null; intent?.removeExtra(android.content.Intent.EXTRA_STREAM) },
                    defaultCurrency = uiState.settings.defaultCurrency,
                    floatingButtonPositions = uiState.floatingButtonPositions,
                    onFloatingButtonPositionChanged = settingsViewModel::updateFloatingButtonPosition,
                    settingsModel = settingsViewModel
                )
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
}

// Rutas sin bottom bar
object Routes {
    const val SETTINGS = "settings"
    const val AUTOMATION = "automation"
    const val WALLET = "automation/wallet"
    const val PREMIUM = "premium"
    const val BACKUP = "backup"
    const val MOVEMENT = "movement/{source}/{uuid}"
    const val SETTINGS_PAGE = "settings/{section}"
    const val DATA_PAGE = "backup/{section}"
    const val PERSONALIZE = "personalize"
    const val EDIT_INVOICE = "edit_invoice/{invoiceId}"
    const val EDIT_INCOME = "edit_income/{incomeId}"
    const val CHATBOT = "chatbot"
}

@Composable
fun FinAIApp(
    importedDocument: android.net.Uri? = null,
    onImportConsumed: () -> Unit = {},
    defaultCurrency: String = "EUR",
    floatingButtonPositions: Map<String, FloatingButtonPosition> = emptyMap(),
    onFloatingButtonPositionChanged: (String, FloatingButtonPosition) -> Unit = { _, _ -> },
    settingsModel: SettingsViewModel = hiltViewModel()
) {
    val navController = rememberNavController()
    val navigationModel: MovementNavigationViewModel = hiltViewModel()
    val scope = rememberCoroutineScope()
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
    LaunchedEffect(importedDocument) { if (importedDocument != null) navController.navigate(Routes.CHATBOT) { launchSingleTop = true } }
    val screens = listOf(Screen.Dashboard, Screen.Invoices, Screen.Incomes)
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    // Determinar si mostrar bottom bar
    val showBottomBar = currentDestination?.route in screens.map { it.route }

    val floatingButton = when (currentDestination?.route) {
        Screen.Dashboard.route -> FloatingButtonSpec(
            id = FloatingButtonIds.DASHBOARD_AI,
            icon = Icons.Filled.SmartToy,
            contentDescription = stringResource(R.string.open_ai_assistant),
            onClick = { navController.navigate(Routes.CHATBOT) }
        )
        Screen.Invoices.route -> FloatingButtonSpec(
            id = FloatingButtonIds.EXPENSES_ADD,
            icon = Icons.Filled.Add,
            contentDescription = stringResource(R.string.new_expense),
            onClick = { navController.navigate("edit_invoice/0") { launchSingleTop = true } }
        )
        Screen.Incomes.route -> FloatingButtonSpec(
            id = FloatingButtonIds.INCOMES_ADD,
            icon = Icons.Filled.Add,
            contentDescription = stringResource(R.string.new_income),
            onClick = { navController.navigate("edit_income/0") { launchSingleTop = true } }
        )
        else -> null
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        // Each destination owns a Scaffold and applies system-bar insets.
        // Avoid adding the same insets once more at the navigation shell.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (showBottomBar) {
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
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            NavHost(
                navController = navController,
                startDestination = Screen.Dashboard.route,
                modifier = Modifier.padding(innerPadding)
            ) {
            // Pantallas principales (con bottom bar)
            composable(Screen.Dashboard.route) {
                DashboardScreen(
                    defaultCurrency = defaultCurrency,
                    onNavigateToChat = { navController.navigate(Routes.CHATBOT) },
                    onNavigateToSettings = { navController.navigate(Routes.SETTINGS) },
                    onNavigateToBackup = {
                        navController.navigate(Routes.BACKUP) { launchSingleTop = true }
                    },
                    onOpenReference = ::openMovement
                )
            }
            composable(Screen.Invoices.route) {
                InvoicesScreen(
                    onNavigateToEdit = { id -> navController.navigate("edit_invoice/$id") { launchSingleTop = true } },
                    onOpenMovement = ::openMovement
                )
            }
            composable(Screen.Incomes.route) {
                IncomesScreen(
                    onNavigateToEdit = { id -> navController.navigate("edit_income/$id") { launchSingleTop = true } },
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
                    onNavigateBack = { navController.popBackStack() }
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
                MovementDetailScreen(onBack = { navController.popBackStack() }, onEdit = { income, id ->
                    navController.navigate(if (income) "edit_income/$id" else "edit_invoice/$id")
                })
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    onNavigateBack = { navController.popBackStack() }, viewModel = settingsModel,
                    onNavigateToAutomation = { navController.navigate(Routes.AUTOMATION) },
                    onNavigateToWallet = { navController.navigate(Routes.WALLET) { launchSingleTop = true } },
                    onNavigateToPremium = { navController.navigate(Routes.PREMIUM) },
                    onNavigateToBackup = { navController.navigate(Routes.BACKUP) { launchSingleTop = true } },
                    onNavigateToSection = { section -> navController.navigate("settings/${section.name}") },
                    onNavigateToPersonalize = { navController.navigate(Routes.PERSONALIZE) }
                )
            }
            composable(Routes.SETTINGS_PAGE) { entry ->
                val section = entry.arguments?.getString("section")?.let { runCatching { com.gastos.feature.settings.SettingsPage.valueOf(it) }.getOrNull() }
                    ?: com.gastos.feature.settings.SettingsPage.OVERVIEW
                SettingsScreen(onNavigateBack = { navController.popBackStack() }, viewModel = settingsModel, page = section)
            }
            composable(Routes.PERSONALIZE) {
                DashboardScreen(defaultCurrency = defaultCurrency, customizationOnly = true, onNavigateBack = { navController.popBackStack() })
            }
            composable(Routes.PREMIUM) {
                PremiumScreen(onNavigateBack = { navController.popBackStack() }, viewModel = settingsModel)
            }
            navigation(startDestination = Routes.BACKUP, route = "data_graph") {
                composable(Routes.BACKUP) { entry ->
                    val parent = remember(entry) { navController.getBackStackEntry("data_graph") }
                    val backupModel: com.gastos.feature.backup.BackupViewModel = hiltViewModel(parent)
                    BackupScreen(onNavigateBack = { navController.popBackStack() }, viewModel = backupModel,
                        page = com.gastos.feature.backup.DataPage.OVERVIEW,
                        onNavigateToSection = { navController.navigate("backup/${it.name}") },
                        onNavigateToPremium = { navController.navigate(Routes.PREMIUM) },
                        onNavigateToRegionalSettings = {
                            navController.navigate("settings/${com.gastos.feature.settings.SettingsPage.PREFERENCES.name}")
                        })
                }
                composable(Routes.DATA_PAGE) { entry ->
                    val parent = remember(entry) { navController.getBackStackEntry("data_graph") }
                    val backupModel: com.gastos.feature.backup.BackupViewModel = hiltViewModel(parent)
                    val page = entry.arguments?.getString("section")?.let { runCatching { com.gastos.feature.backup.DataPage.valueOf(it) }.getOrNull() }
                        ?: com.gastos.feature.backup.DataPage.OVERVIEW
                    BackupScreen(onNavigateBack = { navController.popBackStack() }, viewModel = backupModel, page = page,
                        onNavigateToPremium = { navController.navigate(Routes.PREMIUM) },
                        onNavigateToRegionalSettings = {
                            navController.navigate("settings/${com.gastos.feature.settings.SettingsPage.PREFERENCES.name}")
                        })
                }
            }
            composable("edit_invoice/{invoiceId}") { backStackEntry ->
                val invoiceId = backStackEntry.arguments?.getString("invoiceId")?.toLongOrNull() ?: 0L
                EditInvoiceScreen(
                    invoiceId = invoiceId,
                    onNavigateBack = { navController.popBackStack() }
                )
            }
            composable("edit_income/{incomeId}") { backStackEntry ->
                val incomeId = backStackEntry.arguments?.getString("incomeId")?.toLongOrNull() ?: 0L
                EditIncomeScreen(
                    incomeId = incomeId,
                    onNavigateBack = { navController.popBackStack() }
                )
            }
            }

            floatingButton?.let { spec ->
                MovableFloatingActionButton(
                    id = spec.id,
                    position = floatingButtonPositions[spec.id] ?: FloatingButtonPosition(),
                    bottomContentPadding = innerPadding.calculateBottomPadding(),
                    icon = spec.icon,
                    contentDescription = spec.contentDescription,
                    onClick = spec.onClick,
                    onPositionChanged = { position ->
                        onFloatingButtonPositionChanged(spec.id, position)
                    }
                )
            }
        }
    }
}

private data class FloatingButtonSpec(
    val id: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val contentDescription: String,
    val onClick: () -> Unit
)
