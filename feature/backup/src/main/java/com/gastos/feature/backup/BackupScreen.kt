package com.gastos.feature.backup

import android.content.Context
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.gastos.common.design.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.SimpleDateFormat
import java.util.*

enum class DataPage { OVERVIEW, SHEETS, DRIVE, COPIES, REPORTS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(
    onNavigateBack: () -> Unit,
    onNavigateToPremium: () -> Unit = {},
    page: DataPage = DataPage.OVERVIEW,
    onNavigateToSection: (DataPage) -> Unit = {},
    /** Atajo a Ajustes → Preferencias, donde se eligen el país fiscal y la moneda. */
    onNavigateToRegionalSettings: () -> Unit = {},
    viewModel: BackupViewModel = hiltViewModel(),
    onDialogVisibilityChanged: (Any, Boolean) -> Unit = { _, _ -> }
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    BackHandler(enabled = uiState.isRestoring) { /* Restore cancellation uses its explicit progress action. */ }
    val context = LocalContext.current
    val locale = LocalLocale.current.platformLocale
    var showReportDialog by rememberSaveable { mutableStateOf(false) }
    val reportCategories by viewModel.reportCategories.collectAsStateWithLifecycle()
    var reportFilter by rememberSaveable(stateSaver = androidx.compose.runtime.saveable.listSaver(
        save = { listOf(it.startInclusive ?: -1L, it.endExclusive ?: -1L, it.kind?.name.orEmpty(), it.category.orEmpty(), it.subcategory.orEmpty()) },
        restore = { com.gastos.domain.model.ReportFilter((it[0] as Long).takeIf { v -> v != -1L }, (it[1] as Long).takeIf { v -> v != -1L },
            (it[2] as String).takeIf(String::isNotEmpty)?.let(com.gastos.domain.model.DocumentKind::valueOf), (it[3] as String).takeIf(String::isNotEmpty), (it[4] as String).takeIf(String::isNotEmpty)) }
    )) { mutableStateOf(viewModel.reportFilter) }
    var reportFilterValid by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(showReportDialog) { if (showReportDialog) viewModel.loadReportCategories() }
    var reportDetail by rememberSaveable { mutableStateOf(ReportDetail.SUMMARY) }
    var reportFormat by rememberSaveable { mutableStateOf(ReportFormat.CSV) }
    var showSheetsAdvanced by rememberSaveable { mutableStateOf(false) }
    var confirmSheetsAction by rememberSaveable { mutableStateOf<String?>(null) }
    var exportMode by rememberSaveable { mutableStateOf(BackupMode.DATA_ONLY) }
    var showPasswordSetup by rememberSaveable { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var passwordConfirmation by remember { mutableStateOf("") }
    var passwordValidationError by remember { mutableStateOf<String?>(null) }
    var restorePassword by remember { mutableStateOf("") }
    var showDeleteCloudConfirmation by rememberSaveable { mutableStateOf(false) }
    var externalLinkError by remember { mutableStateOf<String?>(null) }
    var showProDataPrompt by rememberSaveable { mutableStateOf(false) }
    var showPremiumVerificationPrompt by rememberSaveable { mutableStateOf(false) }

    val dialogInstanceKey = remember { Any() }
    val hasOpenDialog = backupHasOpenDialog(
        reportDialog = showReportDialog,
        sheetsRecoveryDialog = uiState.sheetsRecoverySnapshots != null && uiState.sheetsRecoveryPreview == null,
        sheetsRecoveryPreviewDialog = uiState.sheetsRecoveryPreview != null,
        confirmSheetsAction = confirmSheetsAction != null,
        premiumVerificationPrompt = showPremiumVerificationPrompt,
        proDataPrompt = showProDataPrompt,
        pendingRestore = uiState.pendingRestore != null,
        passwordSetup = showPasswordSetup,
        deleteCloudConfirmation = showDeleteCloudConfirmation
    )
    val currentOnDialogVisibilityChanged by rememberUpdatedState(onDialogVisibilityChanged)
    SideEffect { currentOnDialogVisibilityChanged(dialogInstanceKey, hasOpenDialog) }
    DisposableEffect(dialogInstanceKey) {
        onDispose { currentOnDialogVisibilityChanged(dialogInstanceKey, false) }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(BACKUP_MIME_TYPE)
    ) { uri ->
        uri?.let { viewModel.exportEncryptedBackup(context, it, exportMode) }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.inspectManualBackup(context, it) }
    }

    val exportCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        uri?.let {
            viewModel.exportToCsv(context, it)
        }
    }

    val exportPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let {
            viewModel.exportToPdf(context, it)
        }
    }

    // Launcher para Google Sign-In con permisos de Sheets.
    val signInLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        viewModel.handleSignInResult(result.data)
    }

    if (showReportDialog) {
        AlertDialog(onDismissRequest = { showReportDialog = false }, title = { Text(stringResource(R.string.export_report)) },
            text = {
                Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                    ReportFilters(reportCategories, reportFilter) { filter, valid -> reportFilter = filter; reportFilterValid = valid }
                    TextButton(onClick = { viewModel.reportFilter = reportFilter; viewModel.reportDetail = reportDetail; showReportDialog = false; viewModel.previewReport(context, reportFormat) }, enabled = reportFilterValid) {
                        Text(stringResource(com.gastos.common.R.string.essential_preview))
                    }
                    if (reportFormat == ReportFormat.PDF) ReportDetail.entries.forEach { detail ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = reportDetail == detail, onClick = { reportDetail = detail })
                            Text(stringResource(if (detail == ReportDetail.SUMMARY) R.string.report_detail_summary else R.string.report_detail_full))
                        }
                    }
                    ReportFormat.entries.forEach { format ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = reportFormat == format, onClick = { reportFormat = format })
                            Text(if (format == ReportFormat.CSV && !uiState.isPremium) "${format.name} (Pro)" else format.name)
                        }
                    }
                }
            }, confirmButton = {
                TextButton(onClick = {
                    if (reportFormat == ReportFormat.CSV && !uiState.isPremium) {
                        showReportDialog = false
                        onNavigateToPremium()
                        return@TextButton
                    }
                    viewModel.reportFilter = reportFilter
                    viewModel.reportDetail = reportDetail
                    showReportDialog = false
                    val name = "finai_report_${System.currentTimeMillis()}.${reportFormat.extension}"
                    if (reportFormat == ReportFormat.CSV) exportCsvLauncher.launch(name) else exportPdfLauncher.launch(name)
                }, enabled = reportFilterValid) { Text(stringResource(R.string.save_report)) }
            }, dismissButton = {
                TextButton(onClick = {
                    if (reportFormat == ReportFormat.CSV && !uiState.isPremium) {
                        showReportDialog = false
                        onNavigateToPremium()
                        return@TextButton
                    }
                    viewModel.reportFilter = reportFilter
                    viewModel.reportDetail = reportDetail
                    showReportDialog = false
                    viewModel.shareReport(context, reportFormat)
                }, enabled = reportFilterValid) { Text(stringResource(R.string.share_report)) }
            })
    }
    uiState.sheetsRecoverySnapshots?.let { snapshots ->
        if (uiState.sheetsRecoveryPreview == null) AlertDialog(onDismissRequest = viewModel::dismissSheetsRecovery,
            title = { Text(stringResource(R.string.sheets_recovery_title)) },
            text = { Column {
                if (snapshots.isEmpty()) Text(stringResource(R.string.sheets_recovery_empty))
                snapshots.forEach { snapshot -> TextButton(onClick = { viewModel.previewSheetsRecovery(snapshot) }, enabled = !uiState.sheetsRecoveryLoading) {
                    Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(snapshot.createdAt)))
                } }
                if (uiState.sheetsRecoveryLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                uiState.sheetsError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            } }, confirmButton = { TextButton(onClick = viewModel::dismissSheetsRecovery, enabled = !uiState.sheetsRecoveryLoading) { Text(stringResource(R.string.cancel_action)) } })
    }
    uiState.sheetsRecoveryPreview?.let { preview ->
        AlertDialog(onDismissRequest = viewModel::dismissSheetsRecovery,
            title = { Text(stringResource(R.string.sheets_recovery_title)) },
            text = { Column {
                Text(stringResource(R.string.sheets_recovery_scope, preview.restoredRows, preview.removedRows))
                Text(stringResource(R.string.sheets_recovery_pause))
                if (uiState.sheetsRecoveryLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                uiState.sheetsError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            } }, confirmButton = { TextButton(onClick = viewModel::restoreSheetsRecovery, enabled = !uiState.sheetsRecoveryLoading) { Text(stringResource(R.string.sheets_recovery_apply)) } },
            dismissButton = { TextButton(onClick = viewModel::dismissSheetsRecovery, enabled = !uiState.sheetsRecoveryLoading) { Text(stringResource(R.string.cancel_action)) } })
    }
    confirmSheetsAction?.let { action ->
        AlertDialog(onDismissRequest = { confirmSheetsAction = null },
            title = { Text(stringResource(when (action) {
                "rebuild" -> R.string.sheets_rebuild
                "takeover" -> R.string.sheets_takeover
                else -> R.string.sheets_discard_creation_title
            })) },
            text = { Text(stringResource(when (action) {
                "rebuild" -> R.string.sheets_rebuild_explanation
                "takeover" -> R.string.sheets_takeover_explanation
                else -> R.string.sheets_discard_creation_explanation
            })) },
            confirmButton = { TextButton(onClick = {
                confirmSheetsAction = null
                when (action) {
                    "rebuild" -> viewModel.rebuildSheets()
                    "takeover" -> viewModel.takeOverSheets()
                    else -> viewModel.discardPendingSheetsCreation()
                }
            }) { Text(stringResource(R.string.confirm_sheet_action)) } },
            dismissButton = { TextButton(onClick = { confirmSheetsAction = null }) { Text(stringResource(R.string.cancel_report)) } })
    }

    Scaffold(
        topBar = { EssentialHeader(stringResource(when (page) {
            DataPage.OVERVIEW -> com.gastos.common.R.string.essential_data
            DataPage.SHEETS -> com.gastos.common.R.string.essential_sheets
            DataPage.DRIVE -> com.gastos.common.R.string.essential_drive
            DataPage.COPIES -> com.gastos.common.R.string.essential_copies
            DataPage.REPORTS -> com.gastos.common.R.string.essential_reports
        }), { if (!uiState.isRestoring) onNavigateBack() }) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            externalLinkError?.let { message ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                ) {
                    Text(
                        text = message,
                        modifier = Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
            if (page == DataPage.OVERVIEW) {
                Surface(shape = MaterialTheme.shapes.large) { Column {
                    EssentialRow(stringResource(com.gastos.common.R.string.essential_copies), stringResource(com.gastos.common.R.string.essential_copies_hint), Icons.Default.Lock, { onNavigateToSection(DataPage.COPIES) })
                    HorizontalDivider()
                    EssentialRow(stringResource(com.gastos.common.R.string.essential_reports), stringResource(com.gastos.common.R.string.essential_reports_hint), Icons.Default.Description, { onNavigateToSection(DataPage.REPORTS) })
                    HorizontalDivider()
                    val dataGate = premiumDataGate(
                        isPremium = uiState.isPremium,
                        hasStoredLifetimePro = uiState.hasStoredLifetimePro,
                        isPurchaseStateKnown = uiState.isPurchaseStateKnown
                    )
                    EssentialRow(
                        title = stringResource(com.gastos.common.R.string.essential_sheets),
                        subtitle = if (uiState.isPremium) stringResource(com.gastos.common.R.string.essential_sheets_hint) else "Pro",
                        icon = Icons.Default.TableChart,
                        onClick = {
                            when (dataGate) {
                                PremiumDataGate.ALLOW -> onNavigateToSection(DataPage.SHEETS)
                                PremiumDataGate.VERIFY -> showPremiumVerificationPrompt = true
                                PremiumDataGate.BUY -> showProDataPrompt = true
                            }
                        }
                    )
                    HorizontalDivider()
                    EssentialRow(
                        title = stringResource(com.gastos.common.R.string.essential_drive),
                        subtitle = if (uiState.isPremium) stringResource(com.gastos.common.R.string.essential_drive_hint) else "Pro",
                        icon = Icons.Default.CloudQueue,
                        onClick = {
                            when (dataGate) {
                                PremiumDataGate.ALLOW -> onNavigateToSection(DataPage.DRIVE)
                                PremiumDataGate.VERIFY -> showPremiumVerificationPrompt = true
                                PremiumDataGate.BUY -> showProDataPrompt = true
                            }
                        }
                    )
                } }
            }
            if (uiState.isPremium && (page == DataPage.OVERVIEW || page == DataPage.DRIVE ||
                (uiState.isSignedIn && (page == DataPage.SHEETS || page == DataPage.COPIES)))) {
            // Cuenta Google compartida por Drive y Sheets (solo visible en Pro, S11)
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.google_account_section), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(8.dp))
                    if (uiState.isSignedIn) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text("Cuenta Google · Conectado")
                                Text(maskEmail(uiState.email.orEmpty()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (page == DataPage.OVERVIEW || page == DataPage.DRIVE) TextButton(onClick = viewModel::signOut, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.google_sign_out))
                        }
                    } else {
                        Text(
                            "Conecta tu cuenta para Sheets y Drive.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "FinAI solo accede a la hoja y a los archivos que crea.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = { signInLauncher.launch(viewModel.getSignInIntent()) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Conectar")
                        }
                    }
                }
            }

            }

            if (showPremiumVerificationPrompt) {
                AlertDialog(
                    onDismissRequest = { showPremiumVerificationPrompt = false },
                    title = { Text("Comprobando tu compra") },
                    text = {
                        Text(
                            "Estamos confirmando tu compra de Pro con Google Play. " +
                                "Si la compra está en otra cuenta, cambia a esa cuenta en Play Store y pulsa Restaurar compra. " +
                                "No hace falta comprar otra vez."
                        )
                    },
                    confirmButton = {
                        Button(onClick = {
                            showPremiumVerificationPrompt = false
                            viewModel.restorePremiumPurchase()
                            onNavigateToPremium()
                        }) {
                            Text("Restaurar compra")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showPremiumVerificationPrompt = false }) {
                            Text("Ahora no")
                        }
                    }
                )
            }

            if (showProDataPrompt) {
                AlertDialog(
                    onDismissRequest = { showProDataPrompt = false },
                    title = { Text("Funciones Pro") },
                    text = { Text("Google Sheets, el libro con NIF y el CSV forman parte de Pro: pago único o IA Incluida. El PDF y la copia local son gratis.") },
                    confirmButton = {
                        Button(onClick = { showProDataPrompt = false; onNavigateToPremium() }) {
                            Text("Ver detalles")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showProDataPrompt = false }) {
                            Text("Ahora no")
                        }
                    }
                )
            }

            if (page == DataPage.DRIVE) ImageSyncStatusPanel()
            if (page == DataPage.COPIES && uiState.isLoading && !uiState.isRestoring) LinearProgressIndicator(Modifier.fillMaxWidth())

            if (page == DataPage.COPIES) {
            // Backup portable cifrado
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.backup_encrypted_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    if (!uiState.isBackupKeyConfigured) {
                        Button(onClick = { showPasswordSetup = true }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.Password, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.configure_recovery_password_action))
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.encryption_configured))
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = exportMode == BackupMode.DATA_ONLY, onClick = { exportMode = BackupMode.DATA_ONLY })
                        Text(stringResource(R.string.backup_mode_data))
                        RadioButton(selected = exportMode == BackupMode.COMPLETE, onClick = { exportMode = BackupMode.COMPLETE })
                        Text(stringResource(R.string.backup_mode_complete))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", locale).format(Date())
                                exportBackupLauncher.launch("finai_backup_$timestamp.$BACKUP_FILE_EXTENSION")
                            },
                            modifier = Modifier.weight(1f),
                            enabled = uiState.isBackupKeyConfigured && !uiState.isLoading && !uiState.isRestoring
                        ) {
                            Icon(Icons.Default.Save, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.export))
                        }
                        OutlinedButton(
                            onClick = { importBackupLauncher.launch(arrayOf(BACKUP_MIME_TYPE, "application/octet-stream")) },
                            modifier = Modifier.weight(1f),
                            enabled = !uiState.isLoading && !uiState.isRestoring
                        ) {
                            Icon(Icons.Default.Restore, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.restore))
                        }
                    }
                    EssentialSection(stringResource(com.gastos.common.R.string.essential_how_it_works)) {
                        Text(stringResource(R.string.backup_encrypted_description), style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(R.string.backup_mode_help), style = MaterialTheme.typography.bodySmall)
                    }
                    Text(
                        text = stringResource(R.string.keep_password_safe_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 10.dp)
                    )
                }
            }

            }

            if (page == DataPage.COPIES) {
            // Backup automático Premium
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.drive_backup_section), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    uiState.cloudBackupStatus.lastSuccessAt?.let { timestamp ->
                        Text(stringResource(R.string.last_backup_prefix, SimpleDateFormat("dd/MM/yyyy HH:mm", locale).format(Date(timestamp))),
                            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 8.dp))
                    }
                    EssentialSection(stringResource(com.gastos.common.R.string.essential_how_it_works)) {
                        Text(stringResource(R.string.drive_backup_description), style = MaterialTheme.typography.bodySmall)
                    }
                    when {
                        !uiState.isPremium -> Button(onClick = onNavigateToPremium, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.Lock, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.unlock_premium_backup_action))
                        }
                        !uiState.isSignedIn -> OutlinedButton(
                            onClick = { signInLauncher.launch(viewModel.getSignInIntent()) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(stringResource(R.string.connect_google_action)) }
                        !uiState.isBackupKeyConfigured -> Button(
                            onClick = { showPasswordSetup = true },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(stringResource(R.string.configure_recovery_password_action)) }
                        else -> {
                            if (uiState.cloudBackupStatus.needsConsentConfirmation) {
                                Text(stringResource(R.string.cloud_confirm_legacy_account),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(bottom = 8.dp))
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(stringResource(R.string.daily_backup_status))
                                    Text(stringResource(R.string.daily_backup_status_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(
                                    checked = uiState.cloudBackupStatus.enabled,
                                    onCheckedChange = viewModel::setAutomaticCloudBackup
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = viewModel::createCloudBackupNow,
                                    modifier = Modifier.weight(1f),
                                    enabled = !uiState.isCloudLoading
                                ) {
                                    Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(stringResource(R.string.create_backup))
                                }

                            }
                            uiState.cloudBackupStatus.lastError?.let { message ->
                                Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                            TextButton(onClick = viewModel::loadCloudBackups, enabled = !uiState.isCloudLoading) {
                                Icon(Icons.Default.Refresh, contentDescription = null)
                                Text(stringResource(R.string.refresh_backup_list))
                            }
                            uiState.cloudListError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                            if (uiState.cloudBackups.isNotEmpty()) {
                                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
                                Text(stringResource(R.string.available_backups_section), style = MaterialTheme.typography.titleSmall)
                                uiState.cloudBackups.forEach { backup ->
                                    CloudBackupRow(
                                        backup = backup,
                                        locale = locale,
                                        enabled = !uiState.isCloudLoading && !uiState.isRestoring,
                                        onRestore = { viewModel.requestCloudRestore(backup) }
                                    )
                                }
                                TextButton(
                                    onClick = { showDeleteCloudConfirmation = true },
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = !uiState.isCloudLoading
                                ) {
                                    Icon(Icons.Default.DeleteForever, contentDescription = null)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.delete_drive_backups_action), color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }

            }

            if (page == DataPage.SHEETS) {
            // Exportación a Google Sheets
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(stringResource(if (uiState.hasSheetLink) R.string.sheets_linked_workbook else R.string.sheets_setup_workbook),
                        style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    if (uiState.hasSheetLink) {
                        Text(stringResource(R.string.sheets_queue_state, uiState.sheetsPending, uiState.sheetsFailed), style = MaterialTheme.typography.bodySmall)
                        if (uiState.sheetsSynced && uiState.sheetsPending == 0 && uiState.sheetsFailed == 0 && uiState.sheetsError == null && uiState.sheetsSyncError == null)
                            Text(stringResource(R.string.sheets_all_synced), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                        Spacer(Modifier.height(8.dp))
                    }
                    if (!uiState.isPremium) {
                        Button(
                            onClick = onNavigateToPremium,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.unlock_premium_for_sheets_action))
                        }
                    } else if (!uiState.isSignedIn) {
                        OutlinedButton(
                            onClick = { signInLauncher.launch(viewModel.getSignInIntent()) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.connect_google_account_action))
                        }
                    } else {
                        if (uiState.hasSheetLink) {
                            Button(onClick = { viewModel.exportToSheets() }, enabled = !uiState.isExportingSheets,
                                modifier = Modifier.fillMaxWidth()) {
                                if (uiState.isExportingSheets) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary)
                                else Icon(Icons.Default.Sync, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(if (uiState.isExportingSheets) R.string.sheets_syncing_changes else R.string.sync_changes))
                            }
                            if (uiState.sheetsRecoveryPaused) Text(stringResource(R.string.sheets_recovery_pause), style = MaterialTheme.typography.bodySmall)

                        } else {
                            Button(
                                onClick = { viewModel.exportToSheets() },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !uiState.isExportingSheets
                            ) {
                                if (uiState.isExportingSheets) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                } else {
                                    Icon(Icons.Default.TableChart, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(if (uiState.isExportingSheets) stringResource(R.string.exporting) else stringResource(R.string.export_to_google_sheets))
                            }
                        }
                    }

                    if (uiState.appearanceApplying) Text(stringResource(R.string.sheets_applying_appearance), style = MaterialTheme.typography.bodySmall)
                    uiState.appearanceError?.let { message ->
                        Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { viewModel.retrySheetsAppearance() }, enabled = !uiState.appearanceApplying && !uiState.isExportingSheets) { Text(stringResource(R.string.sheets_retry_appearance)) }
                    }
                    (uiState.sheetsError ?: uiState.sheetsSyncError)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (uiState.sheetsPendingCreation) {
                        TextButton(onClick = { confirmSheetsAction = "discardCreation" }, enabled = !uiState.isExportingSheets) {
                            Text(stringResource(R.string.sheets_discard_creation))
                        }
                    }
                    // Persistent workbook access is independent of the last sync result.
                    uiState.sheetsUrl?.let { url ->
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = { externalLinkError = openTrustedUrl(context = context, rawUrl = url, allowedHosts = setOf("docs.google.com")) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.open_in_google_sheets_action))
                        }
                    }
                    EssentialSection(stringResource(com.gastos.common.R.string.essential_how_it_works)) {
                        Text(stringResource(R.string.google_sheets_description_localized), style = MaterialTheme.typography.bodySmall)
                    }
                    if (uiState.isSignedIn && uiState.isPremium && uiState.hasSheetLink) {
                            TextButton(onClick = { showSheetsAdvanced = !showSheetsAdvanced }) { Text(stringResource(R.string.sheets_advanced)) }
                            if (showSheetsAdvanced) {
                                TextButton(onClick = viewModel::loadSheetsRecovery, enabled = !uiState.isExportingSheets && !uiState.sheetsRecoveryLoading) { Text(stringResource(R.string.sheets_recovery_title)) }
                                TextButton(onClick = { viewModel.retrySheetsAppearance(reset = true) }, enabled = !uiState.isExportingSheets && !uiState.appearanceApplying) { Text(stringResource(R.string.sheets_reset_appearance)) }
                                TextButton(onClick = { confirmSheetsAction = "rebuild" }, enabled = !uiState.isExportingSheets) { Text(stringResource(R.string.sheets_rebuild)) }
                                TextButton(onClick = { confirmSheetsAction = "takeover" }, enabled = !uiState.isExportingSheets) { Text(stringResource(R.string.sheets_takeover)) }
                            }
                    }

                }
            }

            }

            if (page == DataPage.COPIES) {
            // Resultado del backup
            uiState.backupResult?.let { result ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (result.success)
                            MaterialTheme.colorScheme.primaryContainer
                        else
                            MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = if (result.success) stringResource(R.string.backup_completed_message) else stringResource(R.string.error),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(text = result.message)
                    }
                }
            }

            }

            if (page == DataPage.REPORTS) {
            if (uiState.isAutonomo) {
            // Resumen de IVA
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.fiscal_section),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = when (uiState.fiscalRequestedPeriod) {
                            VatPeriodType.MONTHLY -> stringResource(R.string.fiscal_section_desc_monthly)
                            VatPeriodType.ANNUAL -> stringResource(R.string.fiscal_section_desc_annual)
                            else -> stringResource(R.string.fiscal_section_desc)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    val calendar = java.util.Calendar.getInstance()
                    val year = if (uiState.fiscalYear > 0) uiState.fiscalYear else calendar.get(java.util.Calendar.YEAR)
                    val currentMonth = calendar.get(java.util.Calendar.MONTH) + 1
                    val selector = if (uiState.fiscalMonthOrQuarter in 1..12) uiState.fiscalMonthOrQuarter else currentMonth
                    val countryPeriod = uiState.fiscalRequestedPeriod
                    val isQuarterly = countryPeriod == VatPeriodType.QUARTERLY
                    val isAnnual = countryPeriod == VatPeriodType.ANNUAL
                    // El idioma del informe lo pone el país; si no tiene reglas, lo elige el usuario.
                    val countryUnverified = uiState.fiscalConfig?.tipoPeriodo == com.gastos.domain.model.TaxPeriodType.USER_DEFINED
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = {
                            when {
                                isAnnual -> viewModel.setFiscalPeriod(year - 1, selector)
                                isQuarterly -> {
                                    val q = (selector - 1) / 3 + 1
                                    if (q == 1) viewModel.setFiscalPeriod(year - 1, 10) else viewModel.setFiscalPeriod(year, (q - 2) * 3 + 1)
                                }
                                else -> if (selector == 1) viewModel.setFiscalPeriod(year - 1, 12) else viewModel.setFiscalPeriod(year, selector - 1)
                            }
                        }) { Text("‹") }
                        Text(
                            text = when {
                                isAnnual -> "$year"
                                isQuarterly -> "T" + (((selector - 1) / 3) + 1) + " " + year
                                else -> selector.toString().padStart(2, '0') + "/" + year
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        TextButton(onClick = {
                            when {
                                isAnnual -> viewModel.setFiscalPeriod(year + 1, selector)
                                isQuarterly -> {
                                    val q = (selector - 1) / 3 + 1
                                    if (q == 4) viewModel.setFiscalPeriod(year + 1, 1) else viewModel.setFiscalPeriod(year, q * 3 + 1)
                                }
                                else -> if (selector == 12) viewModel.setFiscalPeriod(year + 1, 1) else viewModel.setFiscalPeriod(year, selector + 1)
                            }
                        }) { Text("›") }
                    }
                    if (countryUnverified) {
                        Text(
                            text = stringResource(R.string.fiscal_declaration_period) + ":",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row {
                            listOf(
                                VatPeriodType.MONTHLY to stringResource(R.string.fiscal_period_monthly),
                                VatPeriodType.QUARTERLY to stringResource(R.string.fiscal_period_quarterly),
                                VatPeriodType.ANNUAL to stringResource(R.string.fiscal_period_annual)
                            ).forEach { (type, label) ->
                                TextButton(onClick = { viewModel.setRequestedFiscalPeriod(type) }) {
                                    Text(
                                        text = label,
                                        fontWeight = if (type == countryPeriod) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }
                    uiState.fiscalSummary?.let { summary ->
                        summary.output.lines.forEach { line ->
                            Text(
                                text = stringResource(R.string.fiscal_output_block) + " · " + FiscalSummaryText.rate(line.rate) +
                                    " · " + FiscalSummaryText.money(line.base, summary.currency) +
                                    " / " + FiscalSummaryText.money(line.quota, summary.currency),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        summary.input.lines.forEach { line ->
                            Text(
                                text = stringResource(R.string.fiscal_input_block) + " · " + FiscalSummaryText.rate(line.rate) +
                                    " · " + FiscalSummaryText.money(line.base, summary.currency) +
                                    " / " + FiscalSummaryText.money(line.quota, summary.currency),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = (when (summary.resultKind) {
                                VatResultKind.PAYABLE -> stringResource(R.string.fiscal_result_to_pay)
                                VatResultKind.REFUNDABLE -> stringResource(R.string.fiscal_result_to_offset)
                                VatResultKind.ZERO -> stringResource(
                                    if (summary.totalExcluded > 0) R.string.fiscal_result_zero_with_excluded
                                    else R.string.fiscal_result_zero
                                )
                            }) +
                                ": " + FiscalSummaryText.money(summary.result.abs(), summary.currency),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        if (summary.totalExcluded > 0) {
                            Text(
                                text = stringResource(R.string.fiscal_excluded_title) + ": " + summary.totalExcluded,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            // El motivo importa: «en otra moneda» se arregla cambiando la moneda del
                            // informe, «sin datos de IVA» abriendo el documento. Sin el detalle, el
                            // usuario solo ve un número y no sabe qué hacer.
                            listOf(
                                VatExclusion.FOREIGN_CURRENCY to R.string.fiscal_excluded_currency,
                                VatExclusion.MISSING_TAX_DATA to R.string.fiscal_excluded_missing,
                                VatExclusion.MISSING_RATE to R.string.fiscal_excluded_rate,
                                VatExclusion.EXEMPT to R.string.fiscal_excluded_exempt
                            ).forEach { (reason, labelRes) ->
                                summary.excluded[reason]?.let { count ->
                                    Text(
                                        text = "· " + stringResource(labelRes) + ": " + count,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    val premium = uiState.isPremium
                    // vc44: el muro estaba al revés. El PDF del trimestre es gratis para
                    // todos; el CSV del resumen es la función Premium. Y el que no paga
                    // tiene que VER la función que existe, no solo leer una frase.
                    Button(
                        onClick = { viewModel.shareFiscalSummary(ReportFormat.PDF) },
                        enabled = !uiState.isExporting,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.fiscal_export_pdf)) }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { viewModel.shareFiscalSummary(ReportFormat.CSV) },
                        enabled = premium && !uiState.isExporting,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (premium) stringResource(R.string.fiscal_export_csv)
                            else stringResource(R.string.fiscal_export_csv) + " · " +
                                stringResource(R.string.premium_feature_locked)
                        )
                    }
                    if (!premium) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.fiscal_premium_required),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(onClick = onNavigateToPremium, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.unlock_premium_backup))
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.fiscal_disclaimer),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            }

            // Exportar datos
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.export_share_section),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.export_share_description_localized),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(onClick = { showReportDialog = true }, enabled = !uiState.isExporting, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Description, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.export_report))
                    }
                    if (uiState.isExporting) {
                        LinearProgressIndicator(progress = { uiState.reportProgress }, modifier = Modifier.fillMaxWidth())
                        TextButton(onClick = viewModel::cancelReport) { Text(stringResource(R.string.cancel_report)) }
                    }
                }
            }

            }

            if (page == DataPage.REPORTS) {
            // Resultado de exportación
            uiState.exportResult?.let { result ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (result.success)
                            MaterialTheme.colorScheme.primaryContainer
                        else
                            MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = if (result.success) stringResource(R.string.export_completed_message) else stringResource(R.string.error),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(text = result.message)
                    }
                }
            }

            }

            // Error
            uiState.error?.takeIf { page == DataPage.COPIES || page == DataPage.OVERVIEW }?.let { error ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = stringResource(R.string.error),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = error,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }
        }
    }

    if (showPasswordSetup) {
        AlertDialog(
            onDismissRequest = { showPasswordSetup = false },
            title = { Text(stringResource(R.string.recovery_password_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.recovery_password_help_text))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(stringResource(R.string.password_label)) },
                        visualTransformation = rememberTimedPasswordVisualTransformation(password),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = passwordConfirmation,
                        onValueChange = { passwordConfirmation = it },
                        label = { Text(stringResource(R.string.confirm_password_label)) },
                        visualTransformation = rememberTimedPasswordVisualTransformation(passwordConfirmation),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        singleLine = true
                    )
                    passwordValidationError?.let { message ->
                        Text(
                            text = message,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                val tooShortMessage = stringResource(R.string.backup_password_too_short)
                val mismatchMessage = stringResource(R.string.backup_password_mismatch)
                TextButton(onClick = {
                    passwordValidationError = when {
                        password.length < 8 -> tooShortMessage
                        password != passwordConfirmation -> mismatchMessage
                        else -> null
                    }
                    if (passwordValidationError != null) return@TextButton
                    viewModel.configureBackupPassword(password, passwordConfirmation)
                    password = ""
                    passwordConfirmation = ""
                    passwordValidationError = null
                    showPasswordSetup = false
                }) { Text(stringResource(R.string.save_action)) }
            },
            dismissButton = { TextButton(onClick = { passwordValidationError = null; showPasswordSetup = false }) { Text(stringResource(R.string.cancel_action)) } }
        )
    }

    uiState.pendingRestore?.let { pending ->
        val running = uiState.restoreState as? BackupRestoreState.Running
        AlertDialog(
            onDismissRequest = { if (running == null) viewModel.dismissRestore() },
            title = { Text(stringResource(R.string.restore_backup_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.restore_summary_localized, pending.preview.invoiceCount, pending.preview.productCount, pending.preview.incomeCount, pending.preview.imageCount)
                    )
                    Text(
                        stringResource(R.string.restore_replaces_data_warning),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold
                    )
                    OutlinedTextField(
                        value = restorePassword,
                        onValueChange = { restorePassword = it },
                        label = { Text(stringResource(R.string.recovery_password_title)) },
                        visualTransformation = rememberTimedPasswordVisualTransformation(restorePassword),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        enabled = running == null,
                        singleLine = true
                    )
                    uiState.restoreSheetsImpact?.let { impact ->
                        Text(stringResource(R.string.restore_sheets_scope, impact.expenses, impact.incomes))
                        Text("https://docs.google.com/spreadsheets/d/${impact.workbookId}/edit", style = MaterialTheme.typography.bodySmall)
                    }
                    if (running != null && uiState.restoreSheetsImpact == null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                            Text(running.stage, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                if (uiState.restoreSheetsImpact != null) {
                    TextButton(onClick = viewModel::confirmRestoreSheets) { Text(stringResource(R.string.restore_sheets_confirm)) }
                } else if (running == null) {
                    TextButton(
                        onClick = {
                            viewModel.restorePendingBackup(context, restorePassword)
                            restorePassword = ""
                        },
                        enabled = restorePassword.length >= 8 && !uiState.isLoading
                    ) { Text(stringResource(R.string.replace_and_restore_action)) }
                }
            },
            dismissButton = {
                if (running == null || running.canCancel) {
                    TextButton(
                        onClick = if (running == null) viewModel::dismissRestore else viewModel::cancelRestore
                    ) {
                        Text(if (running == null) stringResource(R.string.cancel_action) else stringResource(R.string.cancel_restore_action))
                    }
                }
            },
        )
    }

    if (showDeleteCloudConfirmation) {
        AlertDialog(
            onDismissRequest = { showDeleteCloudConfirmation = false },
            title = { Text(stringResource(R.string.delete_drive_backups_title)) },
            text = { Text(stringResource(R.string.delete_drive_backups_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteCloudConfirmation = false
                    viewModel.deleteCloudBackups()
                }) { Text(stringResource(R.string.delete_action), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteCloudConfirmation = false }) { Text(stringResource(R.string.cancel_action)) }
            }
        )
    }
}

private fun openTrustedUrl(
    context: Context,
    rawUrl: String,
    allowedHosts: Set<String>
): String? {
    val uri = Uri.parse(rawUrl)
    val host = uri.host?.lowercase(Locale.ROOT)
    if (uri.scheme != "https" || host !in allowedHosts) {
        return context.getString(R.string.invalid_link_message)
    }
    val intent = Intent(Intent.ACTION_VIEW, uri)
    return try {
        context.startActivity(intent)
        null
    } catch (_: ActivityNotFoundException) {
        context.getString(R.string.could_not_open_link_message)
    }
}

@Composable
private fun CloudBackupRow(
    backup: CloudBackupInfo,
    locale: Locale,
    enabled: Boolean,
    onRestore: () -> Unit
) {
    val dateFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", locale)
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = dateFormat.format(Date(backup.createdAt)),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "${backup.preview.invoiceCount} facturas · ${backup.preview.incomeCount} ingresos · ${backup.sizeBytes / 1024} KB",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        OutlinedButton(onClick = onRestore, enabled = enabled) {
            Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(stringResource(R.string.restore))
        }
    }
}

internal fun maskEmail(email: String): String {
    val at = email.indexOf('@')
    if (at <= 1) return email
    val local = email.substring(0, at)
    val domain = email.substring(at)
    val prefix = local.take(2)
    return "$prefix***$domain"
}
