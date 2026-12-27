package com.gastos.feature.settings

import androidx.compose.ui.res.pluralStringResource
import androidx.core.net.toUri
import com.gastos.domain.model.ReferenceTurnover
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.gastos.common.design.*
import com.gastos.domain.model.fiscalCountryLabel
import com.gastos.domain.model.label
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gastos.extension.runBestEffort
import kotlinx.coroutines.flow.drop

enum class SettingsPage { OVERVIEW, GEMINI, PREFERENCES, ACCOUNT, HELP }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit,
    onNavigateToPremium: () -> Unit = {},
    onNavigateToBackup: () -> Unit = {},
    onNavigateToAutomation: () -> Unit = {},
    onNavigateToWallet: () -> Unit = {},
    page: SettingsPage = SettingsPage.OVERVIEW,
    onNavigateToSection: (SettingsPage) -> Unit = {},
    onNavigateToPersonalize: () -> Unit = {},
    onNavigateToWelcome: () -> Unit = {},
    onReformActivated: () -> Unit = {},
    showBack: Boolean = true,
    embeddedInShell: Boolean = false,
    viewModel: SettingsViewModel = hiltViewModel(),
    accountViewModel: AccountViewModel = hiltViewModel(),
    onDialogVisibilityChanged: (Any, Boolean) -> Unit = { _, _ -> }
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val accountState by accountViewModel.uiState.collectAsStateWithLifecycle()
    val scrollState = rememberScrollState()
    val context = LocalContext.current
    val locale = LocalLocale.current.platformLocale

    // Permiso de notificaciones (Android 13+): necesario para recordatorios diarios (S12.1).
    var notificationsGranted by remember { mutableStateOf(hasNotificationPermission(context)) }
    var notificationDeniedOnce by rememberSaveable { mutableStateOf(false) }
    var showNotificationPrePrompt by rememberSaveable { mutableStateOf(false) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                notificationsGranted = hasNotificationPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationsGranted = granted
        if (granted) {
            viewModel.updateRemindersEnabled(true)
        } else {
            notificationDeniedOnce = true
        }
    }

    var showApiKeyDialog by rememberSaveable { mutableStateOf(false) }
    var geminiBillingConsent by rememberSaveable { mutableStateOf(false) }
    var apiGuideStep by remember { mutableIntStateOf(0) }
    val apiKeyInput = remember { TextFieldState(uiState.settings.geminiApiKey) }
    var showDeleteApiKeyConfirmation by remember { mutableStateOf(false) }
    var apiKeyDialogError by remember { mutableStateOf<String?>(null) }
    var accountHasOpenDialog by remember { mutableStateOf(false) }

    val dialogInstanceKey = remember { Any() }
    val hasOpenDialog = settingsHasOpenDialog(
        apiKeyDialog = showApiKeyDialog,
        notificationPrePrompt = showNotificationPrePrompt,
        deleteApiKeyConfirmation = showDeleteApiKeyConfirmation,
        accountDialog = accountHasOpenDialog
    )
    val currentOnDialogVisibilityChanged by rememberUpdatedState(onDialogVisibilityChanged)
    SideEffect { currentOnDialogVisibilityChanged(dialogInstanceKey, hasOpenDialog) }
    DisposableEffect(dialogInstanceKey) {
        onDispose { currentOnDialogVisibilityChanged(dialogInstanceKey, false) }
    }

    // El campo de instrucciones se sincroniza con el estado persistido en cada
    // carga (evita que quede vacío si las settings llegan asíncronamente).
    var instructionsInput by rememberSaveable(uiState.settings.systemInstructions) {
        mutableStateOf(uiState.settings.systemInstructions)
    }

    Scaffold(
        contentWindowInsets = if (embeddedInShell) {
            WindowInsets(0, 0, 0, 0)
        } else {
            ScaffoldDefaults.contentWindowInsets
        },
        topBar = { EssentialHeader(stringResource(when (page) {
            SettingsPage.OVERVIEW -> com.gastos.common.R.string.essential_settings
            SettingsPage.GEMINI -> com.gastos.common.R.string.essential_gemini
            SettingsPage.PREFERENCES -> com.gastos.common.R.string.essential_preferences
            SettingsPage.ACCOUNT -> R.string.account_title
            SettingsPage.HELP -> com.gastos.common.R.string.essential_help
        }), if (showBack) onNavigateBack else null) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                // El IME no debe tapar el campo de instrucciones ni su botón de guardar.
                .imePadding()
                .verticalScroll(scrollState),
        ) {
            if (page == SettingsPage.OVERVIEW) {
                Surface(Modifier.fillMaxWidth()) { Column {
                    EssentialRow(stringResource(com.gastos.common.R.string.essential_organization), stringResource(com.gastos.common.R.string.essential_organization_hint), Icons.Outlined.Category, onNavigateToAutomation)
                    EssentialRow(stringResource(R.string.wallet_settings), null, Icons.Outlined.Payments, onNavigateToWallet)
                    HorizontalDivider()
                    EssentialRow("IA opcional", stringResource(com.gastos.common.R.string.essential_gemini_hint), Icons.Outlined.SmartToy, { onNavigateToSection(SettingsPage.GEMINI) })
                    EssentialRow(stringResource(com.gastos.common.R.string.essential_data), stringResource(com.gastos.common.R.string.essential_data_hint), Icons.Outlined.Storage, onNavigateToBackup)
                    HorizontalDivider()
                    EssentialRow(stringResource(com.gastos.common.R.string.essential_personalize), stringResource(com.gastos.common.R.string.essential_personalize_hint), Icons.Outlined.DashboardCustomize, onNavigateToPersonalize)
                    // Se muestran los valores actuales en la propia fila: así no hay que entrar
                    // para saber con qué país y moneda está calculando la app.
                    val isAutonomo = uiState.settings.userProfileMode != com.gastos.domain.model.UserProfileMode.PARTICULAR
                    EssentialRow(
                        stringResource(com.gastos.common.R.string.essential_preferences),
                        if (isAutonomo) {
                            uiState.settings.defaultCurrency + " · " + com.gastos.domain.model.fiscalCountryLabel(uiState.settings.defaultCountry)
                        } else {
                            uiState.settings.defaultCurrency + " · Particular"
                        },
                        Icons.Outlined.Tune,
                        { onNavigateToSection(SettingsPage.PREFERENCES) }
                    )
                    HorizontalDivider()
                    EssentialRow(stringResource(R.string.settings_premium_title), if (uiState.isPremium) stringResource(R.string.settings_premium_enabled) else stringResource(R.string.settings_premium_pitch), Icons.Outlined.StarBorder, onNavigateToPremium)
                    EssentialRow(
                        "Cuenta y sincronización",
                        "Cuenta, Pro y borrado",
                        Icons.Outlined.Cloud,
                        { onNavigateToSection(SettingsPage.ACCOUNT) }
                    )
                    EssentialRow(stringResource(com.gastos.common.R.string.essential_help), stringResource(com.gastos.common.R.string.essential_help_hint), Icons.AutoMirrored.Outlined.HelpOutline, { onNavigateToSection(SettingsPage.HELP) })
                    EssentialRow(stringResource(R.string.settings_rate_on_play), null, Icons.Outlined.StarBorder, { PlayStoreListing.open(context) })
                } }
            }
            if (page == SettingsPage.GEMINI) {
            // Sección IA
            SettingsSection(
                title = stringResource(R.string.settings_ai_section),
                icon = Icons.Outlined.SmartToy
            ) {
                Text(
                    text = stringResource(R.string.settings_ai_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(12.dp))

                if (uiState.isAiIncludedEnabled) {
                    val managedStatus = aiIncludedLinkStatus(
                        session = accountState.session,
                        playSubscriptionActive = accountState.playSubscriptionActive,
                        accountDeleted = accountState.accountDeleted
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.settings_ai_managed_title),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ) {
                            Text(
                                text = stringResource(R.string.settings_ai_recommended),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        colors = CardDefaults.cardColors(
                            containerColor = if (managedStatus == AiIncludedLinkStatus.ACTIVE)
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                            else
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        )
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(
                                    when (managedStatus) {
                                        AiIncludedLinkStatus.ACTIVE -> R.string.settings_ai_managed_active
                                        AiIncludedLinkStatus.STALE -> R.string.settings_ai_managed_stale
                                        AiIncludedLinkStatus.PENDING_LINK -> R.string.settings_ai_managed_pending
                                        AiIncludedLinkStatus.INACTIVE -> R.string.settings_ai_managed_inactive
                                    }
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = if (managedStatus == AiIncludedLinkStatus.ACTIVE)
                                    MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val quota = accountState.session.quota
                            if (managedStatus == AiIncludedLinkStatus.ACTIVE &&
                                quota.escaneosRestantes != null && quota.consultasRestantes != null
                            ) {
                                Text(
                                    text = stringResource(
                                        R.string.settings_ai_managed_quota,
                                        quota.escaneosRestantes ?: 0,
                                        quota.consultasRestantes ?: 0
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = stringResource(R.string.settings_ai_managed_pro_included),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            SubscriptionTag()
                            Button(
                                onClick = onNavigateToPremium,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            ) {
                                Text(
                                    stringResource(
                                        if (managedStatus == AiIncludedLinkStatus.STALE) {
                                            R.string.settings_ai_managed_reconnect
                                        } else {
                                            R.string.settings_ai_managed_cta
                                        }
                                    )
                                )
                            }
                        }
                    }

                    if (managedStatus == AiIncludedLinkStatus.ACTIVE && uiState.settings.geminiApiKey.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.settings_ai_both_active),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }

                Text(
                    text = stringResource(R.string.settings_ai_owned_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                )
                Spacer(modifier = Modifier.height(8.dp))

                // Estado de la API key
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    colors = CardDefaults.cardColors(
                        containerColor = if (uiState.settings.geminiApiKey.isNotEmpty())
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                        else
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            when {
                                uiState.isApiKeyValidating -> Icons.Default.CloudSync
                                uiState.settings.geminiApiKey.isNotEmpty() -> Icons.Default.CheckCircle
                                else -> Icons.Outlined.Key
                            },
                            contentDescription = null,
                            tint = if (uiState.settings.geminiApiKey.isNotEmpty())
                                MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = when {
                                uiState.isApiKeyValidating -> stringResource(R.string.settings_api_key_validating)
                                uiState.settings.geminiApiKey.isEmpty() -> stringResource(R.string.settings_api_key_not_configured)
                                else -> stringResource(R.string.settings_api_key_configured)
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (!showApiKeyDialog && uiState.apiKeyValidation == ApiKeyValidation.StorageError) {
                    Text(stringResource(R.string.gemini_key_storage_failed), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)
                }
                OutlinedButton(
                    onClick = {
                        apiKeyInput.setTextAndPlaceCursorAtEnd(uiState.settings.geminiApiKey)
                        viewModel.resetApiKeyValidation()
                        apiGuideStep = if (uiState.settings.geminiApiKey.isBlank()) 0 else 2
                        geminiBillingConsent = false
                        showApiKeyDialog = true
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Key, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        if (uiState.settings.geminiApiKey.isEmpty()) stringResource(R.string.settings_configure_api_key)
                        else stringResource(R.string.settings_change_api_key)
                    )
                }

                if (uiState.settings.geminiApiKey.isNotEmpty() && !uiState.settings.geminiConsentV1) {
                    Button(
                        onClick = {
                            apiKeyInput.setTextAndPlaceCursorAtEnd(uiState.settings.geminiApiKey)
                            apiGuideStep = 2
                            geminiBillingConsent = false
                            showApiKeyDialog = true
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    ) {
                        Text(stringResource(R.string.gemini_consent_activate))
                    }
                }
                if (uiState.settings.geminiConsentV1) {
                    TextButton(
                        onClick = { viewModel.withdrawGeminiConsent() },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text(stringResource(R.string.gemini_consent_withdraw), color = MaterialTheme.colorScheme.error)
                    }
                }
                if (uiState.settings.geminiApiKey.isNotEmpty()) {
                    TextButton(
                        onClick = { showDeleteApiKeyConfirmation = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.settings_delete_api_key))
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Instrucciones del asistente
                Text(
                    text = stringResource(R.string.settings_assistant_instructions),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.settings_assistant_instructions_help),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = instructionsInput,
                    onValueChange = { instructionsInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 6,
                        placeholder = { Text(stringResource(R.string.settings_assistant_instructions_placeholder)) }
                )
                Spacer(modifier = Modifier.height(8.dp))
                val instructionsChanged = instructionsInput != uiState.settings.systemInstructions
                if (!instructionsChanged) {
                    Text(
                        text = stringResource(R.string.settings_instructions_save_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = {
                            instructionsInput = uiState.settings.systemInstructions
                        },
                        enabled = instructionsChanged
                    ) {
                        Text(stringResource(R.string.discard))
                    }
                    Button(
                        onClick = { viewModel.updateSystemInstructions(instructionsInput) },
                        enabled = instructionsChanged
                    ) {
                        Text(stringResource(R.string.save_instructions))
                    }
                }
            }

            }

            if (page == SettingsPage.PREFERENCES) {
            // Sección Apariencia
            SettingsSection(
                title = stringResource(R.string.settings_appearance_section),
                icon = Icons.Outlined.Palette
            ) {
                Text(
                    text = stringResource(R.string.settings_theme_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ThemeOption(
                        icon = Icons.Default.PhoneAndroid,
                        label = stringResource(R.string.system),
                        selected = uiState.settings.darkMode == "system",
                        onClick = { viewModel.updateDarkMode("system") },
                        modifier = Modifier.weight(1f)
                    )
                    ThemeOption(
                        icon = Icons.Default.LightMode,
                        label = stringResource(R.string.light),
                        selected = uiState.settings.darkMode == "light",
                        onClick = { viewModel.updateDarkMode("light") },
                        modifier = Modifier.weight(1f)
                    )
                    ThemeOption(
                        icon = Icons.Default.DarkMode,
                        label = stringResource(R.string.dark),
                        selected = uiState.settings.darkMode == "dark",
                        onClick = { viewModel.updateDarkMode("dark") },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Sección Regional
            SettingsSection(
                title = stringResource(R.string.settings_regional_section),
                icon = Icons.Outlined.Public
            ) {
                Text(
                    text = stringResource(R.string.settings_exchange_rates_help),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                SettingsDropdown(
                    label = stringResource(R.string.currency),
                    value = uiState.settings.defaultCurrency,
                    options = com.gastos.domain.model.SUPPORTED_CURRENCIES,
                    onValueChange = { viewModel.updateDefaultCurrency(it) }
                )

                val isAutonomoPrefs = uiState.settings.userProfileMode != com.gastos.domain.model.UserProfileMode.PARTICULAR
                if (isAutonomoPrefs) {
                    Spacer(modifier = Modifier.height(12.dp))

                    SettingsDropdown(
                        label = stringResource(R.string.default_tax_country),
                        value = uiState.settings.defaultCountry,
                        options = com.gastos.domain.model.SUPPORTED_FISCAL_COUNTRIES,
                        optionLabel = { code: String -> com.gastos.domain.model.fiscalCountryLabel(code) },
                        onValueChange = { viewModel.updateDefaultCountry(it) }
                    )
                    Text(
                        text = stringResource(R.string.settings_country_help),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )

                    // Sugerencia, nunca imposición: país y moneda siguen siendo ajustes distintos.
                    val usualCurrency = com.gastos.domain.model.usualCurrencyForCountry(uiState.settings.defaultCountry)
                    if (usualCurrency != null && usualCurrency != uiState.settings.defaultCurrency) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.settings_currency_suggestion,
                                    com.gastos.domain.model.fiscalCountryLabel(uiState.settings.defaultCountry),
                                    usualCurrency
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { viewModel.updateDefaultCurrency(usualCurrency) }) {
                                Text(stringResource(R.string.settings_currency_suggestion_apply, usualCurrency))
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Tarjeta de tipos de cambio
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.CurrencyExchange,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_exchange_rates_title),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = when {
                                    uiState.isRefreshingRates -> stringResource(R.string.settings_exchange_rates_loading)
                                    uiState.ratesAsOf != null -> {
                                        val d = java.text.SimpleDateFormat(
                                            "dd/MM/yyyy HH:mm", locale
                                        ).format(java.util.Date(uiState.ratesAsOf!!))
                                        pluralStringResource(R.plurals.settings_exchange_rates_status, uiState.ratesCount, uiState.ratesCount, d)
                                    }
                                    else -> stringResource(R.string.settings_exchange_rates_empty)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(
                            onClick = { viewModel.refreshRates() },
                            enabled = !uiState.isRefreshingRates
                        ) {
                            if (uiState.isRefreshingRates) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.update))
                        }
                    }
                }
            }

            }

            if (page == SettingsPage.PREFERENCES) {
            val currentMode = uiState.settings.userProfileMode ?: com.gastos.domain.model.UserProfileMode.AUTONOMO
            SettingsSection(
                title = "Modo de uso",
                icon = Icons.Outlined.PersonOutline
            ) {
                Text(
                    text = "Particular oculta la capa fiscal (IVA, IRPF, trimestre, NIF y exportación para gestoría). Autónomo la muestra al completo.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = currentMode == com.gastos.domain.model.UserProfileMode.PARTICULAR,
                        onClick = { viewModel.updateUserProfileMode(com.gastos.domain.model.UserProfileMode.PARTICULAR) },
                        label = { Text("Particular") },
                        colors = brandFilterChipColors()
                    )
                    FilterChip(
                        selected = currentMode == com.gastos.domain.model.UserProfileMode.AUTONOMO,
                        onClick = { viewModel.updateUserProfileMode(com.gastos.domain.model.UserProfileMode.AUTONOMO) },
                        label = { Text("Autónomo") },
                        colors = brandFilterChipColors()
                    )
                }
            }

            if (currentMode == com.gastos.domain.model.UserProfileMode.AUTONOMO) {
                SettingsSection(
                    title = "Tu situación fiscal",
                    icon = Icons.Outlined.AccountBalance
                ) {
                    FiscalSetupCard(
                        setup = uiState.settings.fiscalSetup,
                        onSave = { viewModel.saveFiscalSetup(it) }
                    )
                }
            }

            // Sección Recordatorios (S12.1: permiso diferido con pre-prompt)
            SettingsSection(
                title = stringResource(R.string.settings_reminders_section),
                icon = Icons.Outlined.Notifications
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_reminders_switch),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = stringResource(R.string.settings_reminders_help),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = uiState.settings.remindersEnabled,
                        onCheckedChange = { enabled ->
                            if (enabled && Build.VERSION.SDK_INT >= 33 && !notificationsGranted) {
                                showNotificationPrePrompt = true
                            } else {
                                viewModel.updateRemindersEnabled(enabled)
                            }
                        }
                    )
                }

                if (uiState.settings.remindersEnabled) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.settings_reminders_frequency),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = uiState.settings.remindersPerDay <= 1,
                            onClick = { viewModel.updateRemindersPerDay(1) },
                            label = { Text(stringResource(R.string.settings_reminders_once)) },
                            colors = brandFilterChipColors()
                        )
                        FilterChip(
                            selected = uiState.settings.remindersPerDay >= 2,
                            onClick = { viewModel.updateRemindersPerDay(2) },
                            label = { Text(stringResource(R.string.settings_reminders_twice)) },
                            colors = brandFilterChipColors()
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(
                            if (uiState.settings.remindersPerDay >= 2) R.string.settings_reminders_twice_help
                            else R.string.settings_reminders_once_help
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (Build.VERSION.SDK_INT >= 33 && !notificationsGranted) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (notificationDeniedOnce) "Notificaciones bloqueadas" else stringResource(R.string.settings_reminders_permission),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = {
                                if (notificationDeniedOnce) {
                                    val intent = Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                        putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                                    }
                                    runBestEffort("Open external activity") { context.startActivity(intent) }
                                } else {
                                    showNotificationPrePrompt = true
                                }
                            }
                        ) {
                            Text(if (notificationDeniedOnce) "Abrir ajustes de Android" else stringResource(R.string.settings_reminders_permission_button))
                        }
                    }
                    if (uiState.isDebug) {
                        Spacer(modifier = Modifier.height(6.dp))
                        TextButton(onClick = { postReminder(context, ReminderSlot.EVENING) }) {
                            Text(stringResource(R.string.settings_reminders_test))
                        }
                    }
                }
            }

            }

            // Sección Debug (solo visible en builds debug)
            if (uiState.isDebug && page == SettingsPage.PREFERENCES) {
                SettingsSection(
                    title = stringResource(R.string.settings_debug_title),
                    icon = Icons.Outlined.BugReport
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.premium_debug),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = stringResource(R.string.premium_debug_help),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = uiState.isPremium,
                            onCheckedChange = { viewModel.debugSetPremium(it) }
                        )
                    }
                }
            }

            if (page == SettingsPage.ACCOUNT) {
                AccountSettingsSection(
                    onAccountDeleted = onNavigateBack,
                    onDialogVisibilityChanged = { _, open -> accountHasOpenDialog = open }
                )
            }

            if (page == SettingsPage.HELP) {
                SettingsSection(stringResource(com.gastos.common.R.string.essential_help), Icons.AutoMirrored.Outlined.HelpOutline) {
                    Text(stringResource(R.string.essential_help_body), style = MaterialTheme.typography.bodyMedium)
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = onNavigateToWelcome,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text("Ver guía de inicio")
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = { PlayStoreListing.open(context) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Outlined.StarBorder, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.settings_rate_on_play))
                    }
                }
            // Footer
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                )
                // Versión real leída del paquete instalado (no hardcodeada).
                val appVersion = remember {
                    runCatching {
                        @Suppress("DEPRECATION")
                        context.packageManager.getPackageInfo(context.packageName, 0).versionName
                    }.getOrNull() ?: ""
                }
                Text(
                    text = stringResource(R.string.version, appVersion),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(32.dp))
            }
            }
        }
    }

    // Diálogo API Key
    if (showApiKeyDialog) {
        DisposableEffect(viewModel) { onDispose { viewModel.resetApiKeyValidation() } }
        LaunchedEffect(apiKeyInput, viewModel) {
            snapshotFlow { apiKeyInput.text }.drop(1).collect { viewModel.resetApiKeyValidation() }
        }
        AlertDialog(
            onDismissRequest = {
                showApiKeyDialog = false
                apiKeyDialogError = null
                viewModel.resetApiKeyValidation()
            },
            title = { Text(stringResource(R.string.settings_api_key_dialog_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.gemini_guide_step), style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(8.dp))
                    when (apiGuideStep) {
                        0 -> Text(stringResource(R.string.gemini_guide_why))
                        1 -> {
                            Text(stringResource(R.string.settings_api_key_help_steps))
                            OutlinedButton(onClick = { apiKeyDialogError = openTrustedUrl(context, "https://aistudio.google.com/apikey", setOf("aistudio.google.com")) }) {
                                Text(stringResource(R.string.settings_open_google_ai_studio))
                            }
                        }
                        2 -> {
                            Text(stringResource(R.string.gemini_guide_paste))
                            Text(
                                stringResource(R.string.gemini_consent_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedSecureTextField(
                                state = apiKeyInput,
                                label = { Text(stringResource(R.string.settings_api_key_label)) },
                                textObfuscationMode = TextObfuscationMode.Hidden,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = geminiBillingConsent,
                                    onCheckedChange = { geminiBillingConsent = it }
                                )
                                Text(
                                    stringResource(R.string.gemini_billing_consent),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                    apiKeyDialogError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (apiGuideStep > 0) TextButton(onClick = { apiGuideStep-- }) { Text(stringResource(R.string.back)) }
                    // Feedback de validación
                    when (val v = uiState.apiKeyValidation) {
                        ApiKeyValidation.None -> {}
                        ApiKeyValidation.Valid -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    stringResource(R.string.settings_api_key_valid),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        is ApiKeyValidation.Invalid -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    v.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                        is ApiKeyValidation.Unavailable -> {
                            Text(stringResource(R.string.gemini_validation_unavailable), style = MaterialTheme.typography.bodySmall)
                            Text(v.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        ApiKeyValidation.StorageError -> Text(stringResource(R.string.gemini_key_storage_failed),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !uiState.isApiKeyValidating &&
                        (apiGuideStep < 2 || canSaveGeminiKey(apiKeyInput.text.toString(), geminiBillingConsent)),
                    onClick = {
                        when {
                            apiGuideStep < 2 -> apiGuideStep++
                            canSaveGeminiKey(apiKeyInput.text.toString(), geminiBillingConsent) ->
                                viewModel.activateGeminiKey(apiKeyInput.text.toString())
                        }
                    }
                ) {
                    Text(
                        when {
                            apiGuideStep < 2 -> stringResource(R.string.gemini_guide_next)
                            uiState.isApiKeyValidating -> stringResource(R.string.settings_api_key_validating_short)
                            else -> stringResource(R.string.gemini_consent_activate)
                        }
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showApiKeyDialog = false
                    apiKeyDialogError = null
                    viewModel.resetApiKeyValidation()
                }) {
                    Text(
                        if (apiGuideStep >= 2) stringResource(R.string.gemini_consent_manual)
                        else stringResource(R.string.cancel)
                    )
                }
            }
        )

        // Cerrar automáticamente cuando la validación es exitosa
        LaunchedEffect(uiState.apiKeyValidation) {
            if (uiState.apiKeyValidation is ApiKeyValidation.Valid) {
                showApiKeyDialog = false
                apiKeyDialogError = null
                viewModel.resetApiKeyValidation()
            }
        }
    }

    if (showNotificationPrePrompt) {
        NotificationPrePrompt(
            onAllow = {
                showNotificationPrePrompt = false
                if (Build.VERSION.SDK_INT >= 33) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    viewModel.updateRemindersEnabled(true)
                }
            },
            onDismiss = { showNotificationPrePrompt = false }
        )
    }

    if (showDeleteApiKeyConfirmation) {
        AlertDialog(
            onDismissRequest = { showDeleteApiKeyConfirmation = false },
            title = { Text(stringResource(R.string.settings_delete_api_key_title)) },
            text = { Text(stringResource(R.string.settings_delete_api_key_message)) },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteApiKeyConfirmation = false
                    viewModel.clearGeminiApiKey()
                }) { Text(stringResource(R.string.settings_delete_api_key_confirm), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteApiKeyConfirmation = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

private fun openTrustedUrl(
    context: Context,
    rawUrl: String,
    allowedHosts: Set<String>
): String? {
    val uri = rawUrl.toUri()
    val host = uri.host?.lowercase(java.util.Locale.ROOT)
    if (uri.scheme != "https" || host !in allowedHosts) {
        return context.getString(R.string.settings_untrusted_link_error)
    }
    val intent = Intent(Intent.ACTION_VIEW, uri)
    return try {
        context.startActivity(intent)
        null
    } catch (_: ActivityNotFoundException) {
        context.getString(R.string.settings_open_link_error)
    }
}

@Composable
private fun SettingsSection(
    title: String,
    icon: ImageVector,
    headerContent: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                )
            }
            headerContent()
        }
        Spacer(modifier = Modifier.height(12.dp))
        content()
    }
    Spacer(modifier = Modifier.height(8.dp))
}

@Composable
private fun ThemeOption(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    }
    
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(containerColor)
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.RadioButton
            )
            .padding(12.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsDropdown(
    label: String,
    value: String,
    options: List<String>,
    valueMap: Map<String, String> = emptyMap(),
    optionLabel: (String) -> String = { it },
    onValueChange: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 8.dp)
    )
    
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it }
    ) {
        OutlinedTextField(
            value = optionLabel(value),
            onValueChange = {},
            readOnly = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
            )
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(optionLabel(option)) },
                    onClick = {
                        onValueChange(valueMap[option] ?: option)
                        expanded = false
                    }
                )
            }
        }
    }
}

/**
 * Tarjeta «Tu situación fiscal». Las respuestas nacen vacías: nada se precarga desde Play,
 * idioma, moneda o documentos. Al guardar se marca [SpanishFiscalSetup.confirmedAt].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FiscalSetupCard(
    setup: com.gastos.domain.model.SpanishFiscalSetup,
    onSave: (com.gastos.domain.model.SpanishFiscalSetup) -> Unit
) {
    var draft by remember(setup) { mutableStateOf(setup) }
    var previousNetText by remember(setup) {
        mutableStateOf(
            setup.previousYearNetIncome
                ?.let { java.math.BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() }
                .orEmpty()
        )
    }
    val territory = draft.territory
    val sameIndirect = draft.indirectTerritory == null || draft.indirectTerritory == territory
    Text(
        text = "Solo con estos datos se activan el 303 y el 130. Play o el país de tus documentos no cuentan como territorio fiscal.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(12.dp))

    SettingsDropdown(
        label = "País fiscal",
        value = draft.country.orEmpty(),
        options = listOf("", "ES", "OTHER"),
        optionLabel = { when (it) { "ES" -> "España"; "OTHER" -> "Otro país"; else -> "Sin elegir" } },
        onValueChange = { draft = draft.copy(country = it.takeIf(String::isNotBlank)) }
    )
    if (draft.country.equals("ES", ignoreCase = true)) {
        Spacer(Modifier.height(12.dp))
        SettingsDropdown(
            label = "Territorio de IRPF",
            value = territory?.name.orEmpty(),
            options = com.gastos.domain.model.FiscalTerritory.entries.map { it.name },
            optionLabel = { name -> runCatching { com.gastos.domain.model.FiscalTerritory.valueOf(name) }
                .map { it.label() }.getOrDefault("Sin elegir") },
            onValueChange = { name ->
                val selected = runCatching { com.gastos.domain.model.FiscalTerritory.valueOf(name) }.getOrNull()
                draft = draft.copy(
                    territory = selected,
                    indirectTerritory = if (sameIndirect) selected else draft.indirectTerritory
                )
            }
        )
        if (territory != null) {
            Spacer(Modifier.height(8.dp))
            Text("Domicilio del IVA/IGIC/IPSI", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = sameIndirect,
                    onClick = { draft = draft.copy(indirectTerritory = territory) },
                    label = { Text("Mismo") }, colors = brandFilterChipColors())
                FilterChip(selected = !sameIndirect,
                    onClick = {
                        draft = draft.copy(indirectTerritory =
                            draft.indirectTerritory ?: if (territory == com.gastos.domain.model.FiscalTerritory.COMUN)
                                com.gastos.domain.model.FiscalTerritory.CANARIAS
                            else com.gastos.domain.model.FiscalTerritory.COMUN)
                    },
                    label = { Text("Otro") }, colors = brandFilterChipColors())
            }
            if (!sameIndirect) {
                SettingsDropdown(
                    label = "Territorio del IVA/IGIC/IPSI",
                    value = draft.indirectTerritory?.name.orEmpty(),
                    options = com.gastos.domain.model.FiscalTerritory.entries.map { it.name },
                    optionLabel = { name -> runCatching { com.gastos.domain.model.FiscalTerritory.valueOf(name) }
                        .map { it.label() }.getOrDefault("Sin elegir") },
                    onValueChange = { name ->
                        draft = draft.copy(indirectTerritory = runCatching {
                            com.gastos.domain.model.FiscalTerritory.valueOf(name) }.getOrNull())
                    }
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        SettingsDropdown(
            label = "Tipo de contribuyente",
            value = draft.contributorType?.name.orEmpty(),
            options = com.gastos.domain.model.FiscalContributorType.entries.map { it.name },
            optionLabel = { name -> runCatching { com.gastos.domain.model.FiscalContributorType.valueOf(name) }
                .map { it.label() }.getOrDefault("Sin elegir") },
            onValueChange = { name -> draft = draft.copy(contributorType = runCatching {
                com.gastos.domain.model.FiscalContributorType.valueOf(name) }.getOrNull()) }
        )
        Spacer(Modifier.height(12.dp))
        SettingsDropdown(
            label = "Actividad",
            value = draft.activity?.name.orEmpty(),
            options = com.gastos.domain.model.FiscalActivityType.entries.map { it.name },
            optionLabel = { name -> runCatching { com.gastos.domain.model.FiscalActivityType.valueOf(name) }
                .map { it.label() }.getOrDefault("Sin elegir") },
            onValueChange = { name -> draft = draft.copy(activity = runCatching {
                com.gastos.domain.model.FiscalActivityType.valueOf(name) }.getOrNull()) }
        )
        Spacer(Modifier.height(12.dp))
        SettingsDropdown(
            label = "Régimen de IRPF",
            value = draft.irpfRegime?.name.orEmpty(),
            options = com.gastos.domain.model.IrpfRegime.entries.map { it.name },
            optionLabel = { name -> runCatching { com.gastos.domain.model.IrpfRegime.valueOf(name) }
                .map { it.label() }.getOrDefault("Sin elegir") },
            onValueChange = { name -> draft = draft.copy(irpfRegime = runCatching {
                com.gastos.domain.model.IrpfRegime.valueOf(name) }.getOrNull()) }
        )
        Spacer(Modifier.height(12.dp))
        SettingsDropdown(
            label = "Régimen de IVA/IGIC/IPSI",
            value = draft.vatRegime?.name.orEmpty(),
            options = com.gastos.domain.model.VatRegime.entries.map { it.name },
            optionLabel = { name -> runCatching { com.gastos.domain.model.VatRegime.valueOf(name) }
                .map { it.label() }.getOrDefault("Sin elegir") },
            onValueChange = { name -> draft = draft.copy(vatRegime = runCatching {
                com.gastos.domain.model.VatRegime.valueOf(name) }.getOrNull()) }
        )
        Spacer(Modifier.height(12.dp))
        Text("¿Al menos el 70 % de tus ingresos del año anterior tuvo retención?",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = draft.exempt130By70 == false,
                onClick = { draft = draft.copy(exempt130By70 = false) },
                label = { Text("No") }, colors = brandFilterChipColors())
            FilterChip(selected = draft.exempt130By70 == true,
                onClick = { draft = draft.copy(exempt130By70 = true) },
                label = { Text("Sí") }, colors = brandFilterChipColors())
        }

        Spacer(Modifier.height(12.dp))
        Text("Operaciones especiales (marca solo si las realizas)",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            com.gastos.domain.model.SpecialOperation.entries.forEach { operation ->
                FilterChip(
                    selected = operation in draft.specialOperations,
                    onClick = {
                        draft = draft.copy(specialOperations = if (operation in draft.specialOperations)
                            draft.specialOperations - operation else draft.specialOperations + operation)
                    },
                    label = { Text(operation.label(), style = MaterialTheme.typography.labelSmall) },
                    colors = brandFilterChipColors()
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Text("Año fiscal", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(2026, 2027).forEach { year ->
                FilterChip(selected = draft.year == year,
                    onClick = {
                        if (year != draft.year) {
                            draft = setup.forYear(year) ?: draft.draftForYear(year)
                            previousNetText = draft.previousYearNetIncome?.let {
                                java.math.BigDecimal.valueOf(it).stripTrailingZeros().toPlainString()
                            }.orEmpty()
                        }
                    },
                    label = { Text(year.toString()) }, colors = brandFilterChipColors())
            }
        }

        if (draft.year == 2027 && draft.irpfRegime != com.gastos.domain.model.IrpfRegime.MODULOS) {
            Spacer(Modifier.height(12.dp))
            Text("Cifra neta de negocios en 2025 de las actividades en estimación directa no agrícolas. " +
                "Si empezaste en 2025, usa la cifra anualizada.", style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ReferenceTurnover.entries.forEach { band ->
                    FilterChip(selected = draft.turnover2025 == band,
                        onClick = { draft = draft.copy(turnover2025 = band, fullRefund2025 = null, specialPayment036 = null) },
                        label = { Text(when (band) {
                            ReferenceTurnover.NO_ACTIVITY -> "Sin actividad en 2025"
                            ReferenceTurnover.BELOW_85000 -> "Menos de 85.000 €"
                            ReferenceTurnover.FROM_85000_TO_249999 -> "Desde 85.000 hasta menos de 250.000 €"
                            ReferenceTurnover.AT_LEAST_250000 -> "250.000 € o más"
                        }) }, colors = brandFilterChipColors())
                }
            }
            if (draft.requiresRefundAnswer) {
                FiscalYesNo("¿La cuota diferencial de 2025 fue negativa y la devolución cubrió todos los pagos fraccionados de esas actividades?",
                    draft.fullRefund2025) { draft = draft.copy(fullRefund2025 = it, specialPayment036 = null) }
            }
            if (draft.requires036Answer) {
                FiscalYesNo("¿Has elegido la modalidad especial de pago domiciliado mediante el modelo 036?",
                    draft.specialPayment036) { draft = draft.copy(specialPayment036 = it) }
            }
        }

        val parsedPreviousNet = previousNetText.trim().takeIf { it.isNotEmpty() }
            ?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it.isFinite() }
        val previousNetInvalid = previousNetText.isNotBlank() && parsedPreviousNet == null
        if (draft.irpfRegime != com.gastos.domain.model.IrpfRegime.MODULOS) {
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = previousNetText,
                onValueChange = { previousNetText = it },
                label = { Text("Rendimiento neto año anterior (casilla 13) · opcional") },
                supportingText = {
                    Text(
                        if (previousNetInvalid) "Introduce un importe numérico válido o déjalo vacío."
                        else "Vacío si no lo confirmas (casilla 13 = 0). Hasta 12.000 € aplica minoración (25–100 €)."
                    )
                },
                isError = previousNetInvalid,
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(Modifier.height(12.dp))
        val ready = draft.territory != null && draft.indirectTerritory != null &&
            draft.contributorType != null && draft.activity != null && draft.irpfRegime != null &&
            draft.vatRegime != null && draft.exempt130By70 != null && !previousNetInvalid &&
            (draft.referenceComplete || draft.irpfRegime == com.gastos.domain.model.IrpfRegime.MODULOS)
        val previewDraft = draft.copy(previousYearNetIncome = parsedPreviousNet)
        val warning = (if (previewDraft.confirmedAt != null) previewDraft else previewDraft.copy(confirmedAt = 1L)).modelWarning()
        if (warning != null && (draft.confirmedAt != null || draft.year == 2027)) {
            Text(warning, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
        }
        Button(onClick = { onSave(previewDraft) }, enabled = ready,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(if (draft.confirmedAt == null) "Guardar situación fiscal" else "Actualizar situación fiscal")
        }
        if (draft.confirmedAt == null) {
            Spacer(Modifier.height(6.dp))
            Text("Sin confirmar, el libro se genera en modo genérico sin 303/130.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } else {
        Spacer(Modifier.height(12.dp))
        Text("Este libro solo calcula modelos españoles. Con otro país fiscal se genera el libro genérico.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = { onSave(draft) }, enabled = draft.country != null,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("Guardar situación fiscal")
        }
    }
}

@Composable
private fun FiscalYesNo(question: String, answer: Boolean?, select: (Boolean) -> Unit) {
    Text(question, style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(false, true).forEach { yes ->
            FilterChip(selected = answer == yes, onClick = { select(yes) },
                label = { Text(if (yes) "Sí" else "No") }, colors = brandFilterChipColors())
        }
    }
}

/** Estado que Ajustes muestra para la suscripción gestionada de IA. */
internal enum class AiIncludedLinkStatus { ACTIVE, STALE, PENDING_LINK, INACTIVE }

internal fun aiIncludedLinkStatus(
    session: com.gastos.domain.account.AccountSessionState,
    playSubscriptionActive: Boolean,
    accountDeleted: Boolean = false,
    nowMs: Long = System.currentTimeMillis()
): AiIncludedLinkStatus = when {
    // Misma regla de frescura que BillingManager: nunca marcar activa una sesión que el gate niega.
    aiSubscriptionLinked(session, accountDeleted, nowMs) -> AiIncludedLinkStatus.ACTIVE
    aiSessionNeedsReverification(session, accountDeleted, nowMs) -> AiIncludedLinkStatus.STALE
    session.needsRelink || playSubscriptionActive -> AiIncludedLinkStatus.PENDING_LINK
    else -> AiIncludedLinkStatus.INACTIVE
}
