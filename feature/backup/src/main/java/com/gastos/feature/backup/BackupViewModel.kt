package com.gastos.feature.backup

import android.content.Context
import com.gastos.extension.runBestEffort
import dagger.hilt.android.qualifiers.ApplicationContext
import android.app.PendingIntent
import android.content.Intent
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gastos.domain.model.ConversionSummary
import com.gastos.domain.model.moneyRecord
import com.gastos.domain.model.summarize
import com.gastos.domain.model.Income
import com.gastos.domain.model.Invoice
import com.gastos.domain.model.InvoiceType
import com.gastos.domain.model.Product
import com.gastos.repository.CurrencyPreference
import com.gastos.repository.ExchangeRateProvider
import com.gastos.repository.IncomeRepository
import com.gastos.repository.InvoiceRepository
import com.gastos.repository.CountryFiscalConfigRepository
import com.gastos.repository.PremiumStatusProvider
import com.gastos.repository.ProductRepository
import com.google.android.gms.common.api.ApiException
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import javax.inject.Inject


/** Decisión única de la pantalla de Datos para Sheets/Drive. */
internal enum class PremiumDataGate { ALLOW, VERIFY, BUY }

/**
 * P0: si hay una compra guardada sin confirmar, la pantalla de Datos nunca abre el
 * diálogo de venta. Se muestra «Comprobando/Restaurar» hasta que Play responda.
 */
internal fun premiumDataGate(
    isPremium: Boolean,
    hasStoredLifetimePro: Boolean,
    isPurchaseStateKnown: Boolean
): PremiumDataGate = when {
    isPremium && (!hasStoredLifetimePro || isPurchaseStateKnown) -> PremiumDataGate.ALLOW
    hasStoredLifetimePro || !isPurchaseStateKnown -> PremiumDataGate.VERIFY
    else -> PremiumDataGate.BUY
}

/**
 * La reseña in-app se gana con una exportación real, no con la vista previa.
 * [preview] abre el informe con `ACTION_VIEW`; no crea ni comparte un archivo
 * con el usuario y no debe hacer elegible la reseña.
 */
internal suspend fun recordReportExportForReview(
    tracker: com.gastos.domain.review.InAppReviewTracker?,
    preview: Boolean
) {
    if (preview) return
    runBestEffort("Record export for review") { tracker?.recordExportCompleted() }
}

/**
 * La copia cifrada `.finai` solo cuenta como momento de valor si se crea con datos reales
 * (al menos un gasto/factura o un ingreso). Una copia vacía recién instalada no hace elegible
 * la reseña; los errores al registrar el hito nunca rompen la copia.
 */
internal suspend fun recordLocalBackupForReview(
    tracker: com.gastos.domain.review.InAppReviewTracker?,
    preview: BackupPreview
) {
    if (preview.invoiceCount + preview.incomeCount <= 0) return
    runBestEffort("Record export for review") { tracker?.recordExportCompleted() }
}

data class BackupUiState(
    val sheetsRecoveryLoading: Boolean = false,
    val sheetsRecoverySnapshots: List<SheetsRecoveryInfo>? = null,
    val sheetsRecoveryPreview: SheetsRecoveryPreview? = null,
    val sheetsRecoveryPaused: Boolean = false,
    val appearanceApplying: Boolean = false,
    val appearanceError: String? = null,
    val reportProgress: Float = 0f,
    /** Contadores del último libro generado, para el aviso de cobertura. */
    val ledgerStats: LedgerStats? = null,
    val cloudListError: String? = null,
    val sheetsError: String? = null,
    val sheetsPendingCreation: Boolean = false,
    val sheetsSyncError: String? = null,
    val sheetsPending: Int = 0,
    val sheetsFailed: Int = 0,
    val sheetsSynced: Boolean = false,
    val isSignedIn: Boolean = false,
    val email: String? = null,
    val hasSheetLink: Boolean = false,
    val isPremium: Boolean = false,
    /** Hay un Pro guardado en el móvil, aunque Play no lo haya confirmado aún. */
    val hasStoredLifetimePro: Boolean = false,
    /** Play ya respondió si hay o no compra en esta sesión. */
    val isPurchaseStateKnown: Boolean = true,
    val isLoading: Boolean = false,
    val isExporting: Boolean = false,
    val isExportingSheets: Boolean = false,
    val backupResult: BackupResult? = null,
    val exportResult: BackupResult? = null,
    val sheetsUrl: String? = null,
    val isBackupKeyConfigured: Boolean = false,
    val cloudBackupStatus: CloudBackupStatus = CloudBackupStatus(false, null, null),
    val cloudBackups: List<CloudBackupInfo> = emptyList(),
    val isCloudLoading: Boolean = false,
    val pendingRestore: PendingBackupRestore? = null,
    val restoreSheetsImpact: RestoreSheetsImpact? = null,
    val restoreState: BackupRestoreState = BackupRestoreState.Idle,
    val error: String? = null,
    val fiscalSummary: FiscalSummary? = null,
    val isFiscalLoading: Boolean = false,
    val fiscalError: Boolean = false,
    val fiscalYear: Int = 0,
    /** Mes o trimestre según el periodo del país; en un país mensual es el mes. */
    val fiscalMonthOrQuarter: Int = 0,
    val fiscalConfig: com.gastos.domain.model.CountryFiscalConfig? = null,
    /** Periodo de declaración elegido por el usuario cuando el país no lo tiene verificado. */
    val fiscalRequestedPeriod: VatPeriodType = VatPeriodType.MONTHLY,
    val isAutonomo: Boolean = true,
    /** Aviso único en Trimestres para quien aún no confirmó su situación fiscal. */
    val showFiscalSetupNotice: Boolean = false
) {
    val isRestoring: Boolean
        get() = restoreState is BackupRestoreState.Running
}

sealed interface PendingBackupRestore {
    val preview: BackupPreview

    data class Manual(val uri: Uri, override val preview: BackupPreview) : PendingBackupRestore
    data class Cloud(val backup: CloudBackupInfo) : PendingBackupRestore {
        override val preview: BackupPreview = backup.preview
    }
}

data class BackupResult(
    val success: Boolean,
    val message: String,
    val timestamp: Long = System.currentTimeMillis(),
    val sharedFile: File? = null
)

@HiltViewModel
class BackupViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val backupArchiveService: BackupArchiveService,
    private val cloudBackupService: CloudBackupService,
    private val cloudBackupScheduler: CloudBackupScheduler,
    private val cloudBackupPreferences: CloudBackupPreferences,
    private val restoreCoordinator: BackupRestoreCoordinator,
    private val sheetsExportService: SheetsExportService,
    private val sheetsSyncManager: SheetsSyncManager,
    private val invoiceDriveService: InvoiceDriveService,
    private val invoiceRepository: InvoiceRepository,
    private val incomeRepository: IncomeRepository,
    private val productRepository: ProductRepository,
    private val premiumStatus: PremiumStatusProvider,
    private val exchangeRateProvider: ExchangeRateProvider,
    private val currencyPreference: CurrencyPreference,
    private val reportWriter: FinancialReportWriter,
    private val fiscalSummaryWriter: FiscalSummaryWriter,
    private val fiscalConfigRepository: CountryFiscalConfigRepository,
    private val manualEntryDefaults: com.gastos.repository.ManualEntryDefaultsProvider,
    private val snapshots: com.gastos.repository.BackupDataRepository,
    /** Flujo del país fiscal elegido; al final y opcional para no romper construcciones existentes. */
    private val fiscalCountryPreference: com.gastos.repository.FiscalCountryPreference? = null,
    private val inAppReviewTracker: com.gastos.domain.review.InAppReviewTracker? = null,
    private val userProfileModePreference: com.gastos.repository.UserProfileModePreference? = null,
    private val fiscalProfilePreference: com.gastos.repository.FiscalProfilePreference? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(BackupUiState())
    val uiState: StateFlow<BackupUiState> = _uiState.asStateFlow()
    private var observedCloudSuccessAt: Long? = cloudBackupPreferences.status().lastSuccessAt
    private val fiscalManualInputsStore = FiscalManualInputsStore(context)

    init {
        refreshFiscalSummary()
        viewModelScope.launch {
            userProfileModePreference?.userProfileMode?.collect { mode ->
                _uiState.update { it.copy(isAutonomo = mode == com.gastos.domain.model.UserProfileMode.AUTONOMO) }
            }
        }
        // Si el usuario cambia el país fiscal o la moneda, el informe se recalcula solo. Antes se
        // quedaba con el país y la moneda anteriores hasta salir de la pantalla y volver a entrar.
        viewModelScope.launch {
            val countryFlow = fiscalCountryPreference?.defaultCountry ?: flowOf("")
            val setupFlow = fiscalProfilePreference?.fiscalSetup
                ?: flowOf(com.gastos.domain.model.SpanishFiscalSetup())
            val profileFlow = userProfileModePreference?.userProfileMode ?: flowOf(null)
            var selectedYear = fiscalProfilePreference?.fiscalSetup?.value?.takeIf { it.isConfirmed }?.year
            combine(currencyPreference.defaultCurrency, countryFlow, setupFlow, profileFlow) { _, _, setup, _ ->
                setup.takeIf { it.isConfirmed && it.country.equals("ES", true) }?.year
            }.drop(1).collect { year ->
                if (year != selectedYear) {
                    selectedYear = year
                    _uiState.update { it.copy(fiscalYear = year ?: 0, fiscalMonthOrQuarter = 0) }
                }
                refreshFiscalSummary()
            }
        }
        viewModelScope.launch {
            sheetsExportService.appearance.collect { state ->
                val account = sheetsExportService.getLastSignedInAccount()
                val matches = state.bookId.isNotBlank() && account != null && state.accountKey == SheetsLinkStore.getAccountPreferenceKey(account.id, account.email) &&
                    state.bookId == sheetsSyncManager.getStoredId(account)
                _uiState.update { it.copy(appearanceApplying = matches && state.applying,
                    appearanceError = state.error?.takeIf { matches }?.let { code ->
                        context.getString(R.string.sheets_appearance_failed, sheetsErrorMessage(context, code)) }) }
            }
        }
        viewModelScope.launch {
            sheetsSyncManager.operations.collect { operations ->
                val sheets = sheetsSyncManager.currentOperations(operations)
                _uiState.update { it.copy(sheetsPending = sheets.count { row -> row.status != RemoteSyncStatus.FAILED },
                    sheetsFailed = sheets.count { row -> row.status == RemoteSyncStatus.FAILED },
                    sheetsSyncError = sheetsErrorMessage(context, sheets.firstNotNullOfOrNull { row -> row.lastError })) }
            }
        }
        checkSignInStatus()
        refreshBackupState()
        // Observa el estado Premium para habilitar/ocultar la sección Sheets.
        viewModelScope.launch {
            premiumStatus.isPremium.collect { premium ->
                _uiState.update { it.copy(isPremium = premium) }
                if (premium && sheetsExportService.isSignedIn()) loadCloudBackups()
            }
        }
        viewModelScope.launch {
            premiumStatus.hasStoredLifetimePro.collect { stored ->
                _uiState.update { it.copy(hasStoredLifetimePro = stored) }
            }
        }
        viewModelScope.launch {
            premiumStatus.isPurchaseStateKnown.collect { known ->
                _uiState.update { it.copy(isPurchaseStateKnown = known) }
            }
        }
        viewModelScope.launch {
            restoreCoordinator.state.collect { restoreState ->
                _uiState.update { it.copy(restoreState = restoreState) }
            }
        }
        viewModelScope.launch {
            cloudBackupPreferences.statusFlow.collect { status ->
                val hasNewBackup = status.lastSuccessAt != null &&
                    status.lastSuccessAt != observedCloudSuccessAt
                observedCloudSuccessAt = status.lastSuccessAt
                _uiState.update { it.copy(cloudBackupStatus = status) }
                if (
                    hasNewBackup &&
                    !_uiState.value.isCloudLoading &&
                    premiumStatus.isPremium.value &&
                    sheetsExportService.isSignedIn()
                ) {
                    loadCloudBackups()
                }
            }
        }
    }

    private fun checkSignInStatus() {
        val account = sheetsExportService.getLastSignedInAccount()
        cloudBackupPreferences.selectAccount(account?.let { SheetsLinkStore.getAccountPreferenceKey(it.id, it.email) })
        _uiState.update {
            it.copy(
                isSignedIn = sheetsExportService.isSignedIn(),
                email = account?.email,
                hasSheetLink = account?.let(sheetsSyncManager::isEnabled) == true,
                sheetsRecoveryPaused = sheetsSyncManager.isRecoveryPaused(),
                sheetsUrl = account?.let(sheetsSyncManager::getStoredId)?.takeIf(String::isNotBlank)?.let { id -> "https://docs.google.com/spreadsheets/d/$id/edit" }
            )
        }
    }

    private fun refreshBackupState() {
        _uiState.update {
            it.copy(
                isBackupKeyConfigured = backupArchiveService.isPasswordConfigured(),
                cloudBackupStatus = cloudBackupPreferences.status()
            )
        }
    }

    /** Restaura la compra guardada sin abrir el paywall (Datos > Sheets/Drive). */
    fun restorePremiumPurchase() {
        premiumStatus.restorePremiumPurchase()
    }

    suspend fun beginSignIn(launch: (PendingIntent) -> Unit) {
        try {
            val resolution = sheetsExportService.beginAuthorization()
            if (resolution != null) launch(resolution) else onAuthorized()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            onSignInFailure(failure)
        }
    }

    suspend fun handleSignInResult(data: Intent?) {
        if (data == null) {
            _uiState.update { it.copy(error = context.getString(R.string.google_sign_in_cancelled)) }
            return
        }
        try {
            sheetsExportService.finishAuthorization(data)
            onAuthorized()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            onSignInFailure(failure)
        }
    }

    private fun onAuthorized() {
        checkSignInStatus()
        _uiState.update { it.copy(error = null) }
        if (premiumStatus.isPremium.value) loadCloudBackups()
    }

    private fun onSignInFailure(failure: Exception) {
        val message = if (failure is ApiException) {
            context.getString(R.string.google_sign_in_error, failure.statusCode, context.getString(R.string.no_details))
        } else {
            context.getString(R.string.reconnect_google_permission_backup)
        }
        _uiState.update { it.copy(error = message) }
    }

    /**
     * Exporta los datos al Google Sheet vinculado o crea uno si no existe.
     * El resultado (URL del sheet) se expone en [BackupUiState.sheetsUrl].
     */
    fun exportToSheets(rebuild: Boolean = false, discardMissingCreation: Boolean = false) {
        if (_uiState.value.isExportingSheets) return
        _uiState.update { it.copy(isExportingSheets = true, sheetsError = null, sheetsPendingCreation = false, sheetsSynced = false) }
        viewModelScope.launch {
            try {
                val account = sheetsExportService.getLastSignedInAccount()
                if (account == null || !sheetsExportService.isSignedIn()) {
                    _uiState.update {
                        it.copy(
                            isExportingSheets = false,
                            error = context.getString(R.string.google_sign_in_required)
                        )
                    }
                    return@launch
                }
                // Reutiliza el sheet existente si ya había uno vinculado.
                val existingId = sheetsSyncManager.getStoredId(account)
                if (existingId.isNotBlank() && !rebuild) {
                    val remaining = sheetsSyncManager.syncChanges()
                    _uiState.update { it.copy(isExportingSheets = false, hasSheetLink = true, sheetsRecoveryPaused = sheetsSyncManager.isRecoveryPaused(),
                        sheetsSynced = remaining == 0,
                        sheetsUrl = "https://docs.google.com/spreadsheets/d/$existingId/edit") }
                    return@launch
                }
                val (invoices, incomes, products) = loadData()
                val (url, spreadsheetId) = sheetsExportService.exportToSheets(
                    account, invoices, incomes, products, existingId, discardMissingCreation
                )
                sheetsSyncManager.setSpreadsheetId(account, spreadsheetId)
                val remaining = sheetsSyncManager.syncChanges()
                _uiState.update {
                    it.copy(isExportingSheets = false, sheetsUrl = url, hasSheetLink = true, sheetsRecoveryPaused = sheetsSyncManager.isRecoveryPaused(), sheetsSynced = remaining == 0)
                }
            } catch (cancelled: CancellationException) {
                _uiState.update { it.copy(isExportingSheets = false) }
                throw cancelled
            } catch (e: Exception) {
                val code = sheetsFailureCode(e)
                _uiState.update {
                    it.copy(
                        isExportingSheets = false,
                        sheetsPendingCreation = code == "SHEETS_CREATION_PENDING",
                        sheetsError = sheetsErrorMessage(context, code)
                    )
                }
            }
        }
    }

    /**
     * The user explicitly discards a creation token after Drive confirmed that no file carries it.
     * The next export creates one workbook; it never reuses an unverified marker.
     */
    fun discardPendingSheetsCreation() {
        if (sheetsExportService.getLastSignedInAccount() == null) return
        _uiState.update { it.copy(sheetsPendingCreation = false, sheetsError = null) }
        // Re-check the token inside the same export; only a still-missing file is cleared.
        exportToSheets(discardMissingCreation = true)
    }

    fun clearSheetsResult() { _uiState.update { it.copy(sheetsError = null, sheetsPendingCreation = false) } }
    fun loadSheetsRecovery() {
        if (_uiState.value.sheetsRecoveryLoading) return
        viewModelScope.launch {
            _uiState.update { it.copy(sheetsRecoveryLoading = true, sheetsError = null) }
            try { val snapshots = sheetsExportService.recoverySnapshots(); _uiState.update { it.copy(sheetsRecoverySnapshots = snapshots) } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { _uiState.update { it.copy(sheetsError = sheetsErrorMessage(context, sheetsFailureCode(error))) } }
            finally { _uiState.update { it.copy(sheetsRecoveryLoading = false) } }
        }
    }

    fun previewSheetsRecovery(snapshot: SheetsRecoveryInfo) {
        if (_uiState.value.sheetsRecoveryLoading) return
        viewModelScope.launch {
            _uiState.update { it.copy(sheetsRecoveryLoading = true, sheetsError = null) }
            try {
                val preview = sheetsExportService.previewRecovery(snapshot)
                _uiState.update { it.copy(sheetsRecoveryPreview = preview) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { _uiState.update { it.copy(sheetsError = sheetsErrorMessage(context, sheetsFailureCode(error))) } }
            finally { _uiState.update { it.copy(sheetsRecoveryLoading = false) } }
        }
    }

    fun dismissSheetsRecovery() { if (!_uiState.value.sheetsRecoveryLoading) _uiState.update { it.copy(sheetsRecoveryPreview = null, sheetsRecoverySnapshots = null) } }

    fun restoreSheetsRecovery() {
        val preview = _uiState.value.sheetsRecoveryPreview ?: return
        if (_uiState.value.sheetsRecoveryLoading) return
        viewModelScope.launch {
            _uiState.update { it.copy(sheetsRecoveryLoading = true, sheetsError = null) }
            try {
                sheetsExportService.restoreRecovery(preview)
                _uiState.update { it.copy(sheetsRecoveryPreview = null, sheetsRecoverySnapshots = null,
                    sheetsRecoveryPaused = true, backupResult = BackupResult(true, context.getString(R.string.sheets_recovery_done))) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { _uiState.update { it.copy(sheetsError = sheetsErrorMessage(context, sheetsFailureCode(error))) } }
            finally { _uiState.update { it.copy(sheetsRecoveryLoading = false, sheetsRecoveryPaused = sheetsSyncManager.isRecoveryPaused()) } }
        }
    }

    fun retrySheetsAppearance(reset: Boolean = false) {
        if (_uiState.value.appearanceApplying || _uiState.value.isExportingSheets) return
        viewModelScope.launch {
            try {
                val account = requireNotNull(sheetsExportService.getLastSignedInAccount())
                sheetsExportService.ensureAppearance(account, sheetsSyncManager.getStoredId(account), reset)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { _uiState.update { it.copy(appearanceError = context.getString(R.string.sheets_appearance_failed,
                sheetsErrorMessage(context, sheetsFailureCode(failure)))) } }
        }
    }

    fun rebuildSheets() = exportToSheets(rebuild = true)
    fun takeOverSheets() {
        if (_uiState.value.isExportingSheets) return
        _uiState.update { it.copy(isExportingSheets = true, sheetsError = null, sheetsSynced = false) }
        viewModelScope.launch {
            try {
                val account = requireNotNull(sheetsExportService.getLastSignedInAccount())
                sheetsExportService.takeOverWriter(account, sheetsSyncManager.getStoredId(account))
                val remaining = sheetsSyncManager.syncChanges()
                _uiState.update { it.copy(sheetsSynced = remaining == 0) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { _uiState.update { it.copy(sheetsError = sheetsErrorMessage(context, sheetsFailureCode(error))) } }
            finally { _uiState.update { it.copy(isExportingSheets = false) } }
        }
    }

    fun configureBackupPassword(password: String, confirmation: String) {
        if (password.length < 8) {
            _uiState.update { it.copy(error = "La contraseña debe tener al menos 8 caracteres.") }
            return
        }
        if (password != confirmation) {
            _uiState.update { it.copy(error = "Las contraseñas no coinciden.") }
            return
        }
        viewModelScope.launch(Dispatchers.Default) {
            val chars = password.toCharArray()
            try {
                backupArchiveService.configurePassword(chars)
                _uiState.update {
                    it.copy(
                        isBackupKeyConfigured = true,
                        backupResult = BackupResult(true, context.getString(R.string.backup_password_configured)),
                        error = null
                    )
                }
            } catch (error: Exception) {
                _uiState.update {
                    it.copy(error = error.message ?: context.getString(R.string.backup_password_configure_failed))
                }
            } finally {
                chars.fill('\u0000')
            }
        }
    }

    fun exportEncryptedBackup(context: Context, uri: Uri, mode: BackupMode = BackupMode.DATA_ONLY) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, backupResult = null, error = null) }
            try {
                check(backupArchiveService.isPasswordConfigured()) {
                    "Configura una contraseña de recuperación primero."
                }
                val output = context.contentResolver.openOutputStream(uri)
                    ?: error(context.getString(R.string.destination_open_error))
                val preview = output.use { backupArchiveService.createArchive(it, mode) }
                recordLocalBackupForReview(inAppReviewTracker, preview)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        backupResult = BackupResult(
                            success = true,
                            message = context.getString(
                                R.string.encrypted_backup_created,
                                preview.invoiceCount,
                                preview.productCount,
                                preview.incomeCount
                            )
                        )
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, error = e.message ?: context.getString(R.string.backup_create_failed))
                }
            }
        }
    }

    fun inspectManualBackup(context: Context, uri: Uri) {
        viewModelScope.launch {
            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: error(context.getString(R.string.backup_open_selected_failed))
                val preview = input.use(backupArchiveService::inspect)
                _uiState.update {
                    it.copy(pendingRestore = PendingBackupRestore.Manual(uri, preview), error = null)
                }
            } catch (error: Exception) {
                _uiState.update { it.copy(error = error.message ?: context.getString(R.string.backup_invalid)) }
            }
        }
    }

    fun requestCloudRestore(backup: CloudBackupInfo) {
        _uiState.update { it.copy(pendingRestore = PendingBackupRestore.Cloud(backup), error = null) }
    }

    fun dismissRestore() {
        if (restoreCoordinator.isRunning()) return
        _uiState.update { it.copy(pendingRestore = null) }
    }

    private var restoreSheetsApproval: kotlinx.coroutines.CompletableDeferred<Boolean>? = null

    fun confirmRestoreSheets() { restoreSheetsApproval?.complete(true) }

    fun restorePendingBackup(context: Context, password: String) {
        val pending = _uiState.value.pendingRestore ?: return
        val chars = password.toCharArray()
        val sourceLabel = when (pending) {
            is PendingBackupRestore.Manual -> context.getString(R.string.backup_file_label)
            is PendingBackupRestore.Cloud -> if (pending.backup.legacy) context.getString(R.string.legacy_ledger) else pending.backup.name
        }
        val started = restoreCoordinator.start(viewModelScope, sourceLabel) {
            _uiState.update { it.copy(error = null) }
            var downloaded: File? = null
            try {
                restoreCoordinator.updateStage(context.getString(R.string.restore_stage_opening))
                val input = when (pending) {
                    is PendingBackupRestore.Manual -> context.contentResolver.openInputStream(pending.uri)
                        ?: error(context.getString(R.string.backup_open_selected_failed))
                    is PendingBackupRestore.Cloud -> {
                        restoreCoordinator.updateStage(context.getString(R.string.restore_stage_downloading))
                        downloaded = cloudBackupService.downloadBackup(pending.backup.fileId, pending.backup.legacy)
                        requireNotNull(downloaded).inputStream()
                    }
                }
                restoreCoordinator.updateStage(context.getString(R.string.restore_stage_restoring))
                val result = input.use {
                    backupArchiveService.restoreWithSheetsPreview(it, chars, restoreCoordinator::beginCommit) { impact ->
                        val approval = kotlinx.coroutines.CompletableDeferred<Boolean>()
                        restoreSheetsApproval = approval
                        _uiState.update { state -> state.copy(restoreSheetsImpact = impact) }
                        try { approval.await() }
                        finally {
                            restoreSheetsApproval = null
                            _uiState.update { state -> state.copy(restoreSheetsImpact = null) }
                        }
                    }
                }
                refreshBackupState()
                _uiState.update {
                    it.copy(
                        pendingRestore = null,
                        backupResult = BackupResult(
                            true,
                            context.getString(
                                R.string.restore_completed,
                                result.preview.invoiceCount,
                                result.preview.productCount,
                                result.preview.incomeCount,
                                result.restoredImages
                            )
                        )
                    )
                }
            } catch (error: CancellationException) {
                _uiState.update { it.copy(error = context.getString(R.string.restore_cancelled)) }
                throw error
            } catch (error: Exception) {
                _uiState.update {
                    it.copy(error = error.message ?: context.getString(R.string.restore_failed))
                }
            } finally {
                chars.fill('\u0000')
                downloaded?.delete()
            }
        }
        if (!started) {
            chars.fill('\u0000')
            _uiState.update { it.copy(error = context.getString(R.string.restore_in_progress)) }
        }
    }

    fun cancelRestore() {
        restoreCoordinator.cancel()
    }

    fun setAutomaticCloudBackup(enabled: Boolean) {
        if (enabled) {
            when {
                !_uiState.value.isPremium -> {
                    _uiState.update { it.copy(error = context.getString(R.string.auto_backup_requires_premium)) }
                    return
                }
                !_uiState.value.isSignedIn -> {
                    _uiState.update { it.copy(error = context.getString(R.string.connect_google_first)) }
                    return
                }
                !backupArchiveService.isPasswordConfigured() -> {
                    _uiState.update { it.copy(error = context.getString(R.string.configure_recovery_password_before_auto_backup)) }
                    return
                }
            }
        }
        cloudBackupScheduler.setEnabled(enabled)
        refreshBackupState()
    }

    fun createCloudBackupNow() {
        if (_uiState.value.isCloudLoading) return
        val operationAccount = sheetsExportService.getLastSignedInAccount()?.let { SheetsLinkStore.getAccountPreferenceKey(it.id, it.email) }
        _uiState.update { it.copy(isCloudLoading = true, error = null, cloudListError = null) }
        viewModelScope.launch {
            try {
                val backup = cloudBackupService.createBackup()
                cloudBackupPreferences.recordSuccess(backup.createdAt, backup.accountKey.takeIf(String::isNotBlank))
                val activeAccount = sheetsExportService.getLastSignedInAccount()?.let { SheetsLinkStore.getAccountPreferenceKey(it.id, it.email) }
                if (backup.accountKey.isNotBlank() && backup.accountKey != activeAccount) {
                    _uiState.update { it.copy(isCloudLoading = false) }
                    return@launch
                }
                _uiState.update { it.copy(cloudBackupStatus = cloudBackupPreferences.status(),
                    cloudListError = if (backup.maintenancePending) context.getString(R.string.cloud_maintenance_pending) else null,
                    backupResult = BackupResult(true, context.getString(
                        if (backup.recoveredUpload) R.string.cloud_upload_recovered else R.string.drive_backup_saved, backup.name), backup.createdAt)) }
            } catch (cancelled: CancellationException) {
                _uiState.update { it.copy(isCloudLoading = false) }
                throw cancelled
            } catch (error: Exception) {
                cloudBackupPreferences.recordError(error.message ?: context.getString(R.string.drive_backup_create_failed), operationAccount)
                _uiState.update { it.copy(isCloudLoading = false, cloudBackupStatus = cloudBackupPreferences.status(), error = error.message) }
                return@launch
            }
            refreshCloudList()
        }
    }

    private suspend fun refreshCloudList() {
        try {
            val backups = cloudBackupService.listBackups()
            _uiState.update { it.copy(cloudBackups = backups) }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { _uiState.update { it.copy(cloudListError = context.getString(R.string.cloud_list_error)) } }
        finally { _uiState.update { it.copy(isCloudLoading = false) } }
    }

    fun loadCloudBackups() {
        if (!premiumStatus.isPremium.value || !sheetsExportService.isSignedIn() || _uiState.value.isCloudLoading) return
        viewModelScope.launch {
            _uiState.update { it.copy(isCloudLoading = true, cloudListError = null) }
            refreshCloudList()
        }
    }

    fun deleteCloudBackups() {
        viewModelScope.launch {
            _uiState.update { it.copy(isCloudLoading = true, error = null) }
            try {
                val deleted = cloudBackupService.deleteAllBackups()
                _uiState.update {
                    it.copy(
                        isCloudLoading = false,
                        cloudBackups = emptyList(),
                        backupResult = BackupResult(true, context.resources.getQuantityString(R.plurals.drive_backups_deleted, deleted, deleted))
                    )
                }
            } catch (error: Exception) {
                _uiState.update {
                    it.copy(isCloudLoading = false, error = error.message ?: context.getString(R.string.drive_backups_delete_failed))
                }
            }
        }
    }

    private suspend fun loadData(): Triple<List<Invoice>, List<Income>, List<Product>> {
        val data = snapshots.financialSnapshot()
        return Triple(data.invoices, data.incomes, data.products)
    }

    private var reportJob: kotlinx.coroutines.Job? = null

    var reportDetail: ReportDetail = ReportDetail.SUMMARY
    var reportFilter: com.gastos.domain.model.ReportFilter = com.gastos.domain.model.ReportFilter()
    val reportCategories = MutableStateFlow<List<Pair<String?, String?>>>(emptyList())
    fun loadReportCategories() { viewModelScope.launch {
        val data = snapshots.financialSnapshot()
        reportCategories.value = (data.invoices.map { it.categoria to it.subcategoria } + data.incomes.map { it.categoria to it.subcategoria }).distinct()
    } }
    fun exportToCsv(context: Context, uri: Uri) = exportReport(context, uri, ReportFormat.CSV)
    fun exportToPdf(context: Context, uri: Uri) = exportReport(context, uri, ReportFormat.PDF)
    fun shareReport(context: Context, format: ReportFormat) = exportReport(context, null, format)
    fun previewReport(context: Context, format: ReportFormat) = exportReport(context, null, format, preview = true)
    fun cancelReport() { reportJob?.cancel() }

    private fun exportReport(context: Context, destination: Uri?, format: ReportFormat, preview: Boolean = false) {
        if (_uiState.value.isExporting) return
        if (format == ReportFormat.CSV && !premiumStatus.isPremium.value) {
            _uiState.update { it.copy(exportResult = BackupResult(false, context.getString(R.string.fiscal_premium_required))) }
            return
        }
        _uiState.update { it.copy(isExporting = true, exportResult = null, reportProgress = 0f, ledgerStats = null) }
        reportJob = viewModelScope.launch {
            var temporary: File? = null
            try {
                val file = reportWriter.generateReport(format, reportFilter, reportDetail) { progress ->
                    _uiState.update { it.copy(reportProgress = progress) }
                }
                temporary = file
                if (destination != null) kotlinx.coroutines.withContext(Dispatchers.IO) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    // Finish the final copy once it starts; cancellation only discards generated temporary data.
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                        context.contentResolver.openOutputStream(destination, "wt").use { output ->
                            requireNotNull(output) { context.getString(R.string.destination_open_error) }
                            file.inputStream().use { it.copyTo(output) }
                        }
                    }
                } else {
                    val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                    val intent = Intent(if (preview) Intent.ACTION_VIEW else Intent.ACTION_SEND).apply {
                        if (preview) setDataAndType(uri, format.mime) else {
                            type = format.mime
                            putExtra(Intent.EXTRA_STREAM, uri)
                        }
                        clipData = android.content.ClipData.newRawUri("FinAI report", uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity((if (preview) intent else Intent.createChooser(intent, context.getString(R.string.share_chooser))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                recordReportExportForReview(inAppReviewTracker, preview)
                _uiState.update { it.copy(exportResult = BackupResult(true, context.getString(R.string.report_ready)), ledgerStats = null) }
            } catch (cancelled: CancellationException) {
                _uiState.update { it.copy(exportResult = null) }
                throw cancelled
            } catch (error: Exception) {
                _uiState.update { it.copy(exportResult = BackupResult(false, context.getString(R.string.share_error, error.message.orEmpty()))) }
            } finally {
                if (destination != null || !(_uiState.value.exportResult?.success ?: false)) temporary?.delete()
                _uiState.update { it.copy(isExporting = false) }
            }
        }
    }

    // ---- Resumen de IVA ----

    /**
     * El usuario decide cada cuánto declara. Solo se usa cuando el país no tiene sus reglas
     * verificadas (USER_DEFINED); si las tiene, manda el país.
     */
    fun setRequestedFiscalPeriod(period: VatPeriodType) {
        _uiState.update { it.copy(fiscalRequestedPeriod = period) }
        refreshFiscalSummary()
    }

    fun setFiscalPeriod(year: Int, monthOrQuarter: Int) {
        _uiState.update { it.copy(fiscalYear = year, fiscalMonthOrQuarter = monthOrQuarter, isFiscalLoading = true, fiscalError = false) }
        refreshFiscalSummary()
    }

    fun setFiscalQuarter(year: Int, quarter: Int) {
        val month = ((quarter.coerceIn(1, 4) - 1) * 3) + 1
        setFiscalPeriod(year, month)
    }

    fun shareExpenseLedgerCsv(onExportGenerated: () -> Unit = {}) = shareLedger(false, onExportGenerated)

    fun shareLedger(income: Boolean, onExportGenerated: () -> Unit = {}) {
        if (_uiState.value.isExporting || !_uiState.value.isAutonomo) return
        if (!premiumStatus.isPremium.value) {
            _uiState.update { it.copy(exportResult = BackupResult(false, context.getString(R.string.fiscal_premium_required))) }
            return
        }
        _uiState.update { it.copy(isExporting = true, exportResult = null, ledgerStats = null) }
        reportJob = viewModelScope.launch {
            try {
                fiscalRefreshJob?.join()
                val summary = _uiState.value.fiscalSummary ?: throw IllegalStateException(context.getString(R.string.fiscal_empty))
                val period = VatPeriodCalculator.quarterOf(summary.period.startInclusive, java.util.TimeZone.getTimeZone("Europe/Madrid"))
                val cutoff = System.currentTimeMillis() + 1
                check(period.startInclusive < cutoff) { context.getString(R.string.fiscal_empty) }
                val filter = com.gastos.domain.model.ReportFilter(
                    startInclusive = period.startInclusive,
                    endExclusive = minOf(period.endExclusive, cutoff),
                    kind = if (income) com.gastos.domain.model.DocumentKind.INCOME else com.gastos.domain.model.DocumentKind.EXPENSE
                )
                val reportProgress: (Float) -> Unit = { progress -> _uiState.update { it.copy(reportProgress = progress) } }
                val ledger = if (income) reportWriter.generateIncomeLedger(filter, reportProgress)
                    else reportWriter.generateLedger(filter, reportProgress)
                val content = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", ledger.file)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = ReportFormat.CSV.mime
                    putExtra(Intent.EXTRA_STREAM, content)
                    clipData = android.content.ClipData.newRawUri("FinAI libro", content)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                try {
                    context.startActivity(Intent.createChooser(intent, context.getString(R.string.share_chooser)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: android.content.ActivityNotFoundException) {
                    saveFileToDownloads(ledger.file, ReportFormat.CSV.mime)
                }
                onExportGenerated()
                runBestEffort("Record export for review") { inAppReviewTracker?.recordExportCompleted() }
                val coverage = "${ledger.stats.includedInvoices} facturas de actividad incluidas · " +
                    "${ledger.stats.excludedInvoices} excluidas por ámbito o desglose fiscal."
                _uiState.update { it.copy(exportResult = BackupResult(true, coverage), ledgerStats = ledger.stats) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.update { it.copy(exportResult = BackupResult(false, context.getString(R.string.share_error, error.message.orEmpty()))) }
            } finally {
                _uiState.update { it.copy(isExporting = false) }
            }
        }
    }

    private fun saveFileToDownloads(file: File, mimeType: String) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(android.provider.MediaStore.Downloads.MIME_TYPE, mimeType)
                put(android.provider.MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
            values.clear()
            values.put(android.provider.MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
    }

    private var fiscalRefreshJob: kotlinx.coroutines.Job? = null

    fun saveFiscalManualInputs(inputs: FiscalManualInputs) {
        fiscalManualInputsStore.save(inputs)
        refreshFiscalSummary()
    }

    fun refreshFiscalSummary() {
        fiscalRefreshJob?.cancel()
        _uiState.update { it.copy(isFiscalLoading = true, fiscalError = false) }
        fiscalRefreshJob = viewModelScope.launch {
            try {
                val fiscalSetup = fiscalProfilePreference?.fiscalSetup?.value
                val spanish = fiscalSetup?.country.equals("ES", ignoreCase = true)
                val calendar = if (spanish) Calendar.getInstance(java.util.TimeZone.getTimeZone("Europe/Madrid"))
                    else Calendar.getInstance()
                val cutoff = calendar.timeInMillis
                val year = _uiState.value.fiscalYear.takeIf { it > 0 }
                    ?: fiscalSetup?.takeIf { spanish && it.isConfirmed }?.year ?: calendar.get(Calendar.YEAR)
                val month = when {
                    !spanish || year == calendar.get(Calendar.YEAR) -> calendar.get(Calendar.MONTH) + 1
                    year < calendar.get(Calendar.YEAR) -> 12
                    else -> 1
                }
                val stored = _uiState.value.fiscalMonthOrQuarter
                val selector = if (stored in 1..12) stored else month
                val data = snapshots.financialSnapshot()
                val currency = currencyPreference.defaultCurrency.value
                // Manda el país elegido por el usuario en Ajustes; si no hay, se deduce de los
                // documentos y, en último caso, España. Así una app usada en México no se comporta
                // como si estuviera en España solo porque las facturas de ejemplo sean españolas.
                val configuredCountry: String = manualEntryDefaults.manualEntryDefaults().country
                val countryCode = configuredCountry.takeIf { it.isNotBlank() }
                    ?: predominantCountry(data.invoices, year)
                val config = fiscalConfigRepository.getConfigByCountry(countryCode)
                val requested = config.vatPeriodTypeOrNull() ?: _uiState.value.fiscalRequestedPeriod
                val period = VatPeriodCalculator.forCountry(config, year, selector, requested, calendar.timeZone)
                val summary = VatSummaryCalculator.summary(
                    period = period,
                    currency = currency,
                    invoices = data.invoices.filter { it.fecha <= cutoff },
                    incomes = data.incomes.filter { it.fecha <= cutoff },
                    fiscalConfig = config
                )
                // El bloque fiscal español depende de la situación fiscal confirmada, no del país
                // o los documentos: así una app configurada en otro país sigue mostrando 303/130
                // si el usuario confirmó que tributa en España con un modelo soportado.
                val isAutonomo = userProfileModePreference?.userProfileMode?.value
                    ?.let { it == com.gastos.domain.model.UserProfileMode.AUTONOMO }
                    ?: _uiState.value.isAutonomo
                val calculateSpanishBlock = isAutonomo && (
                    fiscalSetup == null ||
                    !fiscalSetup.isConfirmed ||
                    fiscalSetup.country.equals("ES", ignoreCase = true)
                )
                val spanishQuarter = period.quarter ?: ((selector - 1) / 3 + 1)
                val quarterSummary = if (calculateSpanishBlock) {
                    SpanishFiscalEngine.calculate(
                        year = period.year,
                        quarter = spanishQuarter,
                        invoices = data.invoices,
                        incomes = data.incomes,
                        manual = fiscalManualInputsStore.get(period.year, spanishQuarter),
                        setup = fiscalSetup ?: com.gastos.domain.model.SpanishFiscalSetup(year = period.year),
                        cutoff = cutoff,
                        manualInputsFor = fiscalManualInputsStore::get
                    )
                } else null
                // El prompt de situación fiscal se muestra una sola vez a quien aún no la
                // confirmó; no se repite al volver a Trimestres.
                val noticePending = calculateSpanishBlock &&
                    fiscalSetup?.forYear(period.year)?.isConfirmed != true &&
                    (fiscalProfilePreference?.fiscalSetupNoticeSeen()?.not() ?: false)
                _uiState.update {
                    it.copy(
                        fiscalSummary = summary.alignedWithQuarter(quarterSummary),
                        isFiscalLoading = false,
                        fiscalError = false,
                        fiscalYear = year,
                        fiscalMonthOrQuarter = selector,
                        fiscalConfig = config,
                        fiscalRequestedPeriod = requested,
                        showFiscalSetupNotice = noticePending
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // El resumen es informativo: si no se puede calcular, se marca error con reintento.
                _uiState.update { it.copy(fiscalSummary = null, isFiscalLoading = false, fiscalError = true) }
            }
        }
    }

    fun dismissFiscalSetupNotice() {
        _uiState.update { it.copy(showFiscalSetupNotice = false) }
        viewModelScope.launch {
            fiscalProfilePreference?.markFiscalSetupNoticeSeen()
        }
    }

    /** País predominante entre los documentos del año; si no hay datos, España. */
    private fun predominantCountry(invoices: List<Invoice>, year: Int): String {
        val annual = VatPeriodCalculator.yearOf(year)
        val codes = invoices
            .filter { it.fecha >= annual.startInclusive && it.fecha < annual.endExclusive }
            .map { it.paisCodigo.uppercase() }
            .filter { it.isNotBlank() }
            .groupingBy { it }.eachCount()
        return codes.maxByOrNull { it.value }?.key ?: "ES"
    }

    fun shareFiscalSummary(format: ReportFormat, onExportGenerated: () -> Unit = {}) =
        exportFiscalSummary(null, format, onExportGenerated)

    fun exportFiscalSummary(uri: Uri?, format: ReportFormat, onExportGenerated: () -> Unit = {}) {
        if (_uiState.value.isExporting) return
        // vc44: solo el CSV del resumen es Premium. El PDF del trimestre es gratis para
        // todos: es el anzuelo del canal de gestoría y no puede chocar con un muro.
        if (format == ReportFormat.CSV && !premiumStatus.isPremium.value) {
            _uiState.update { it.copy(exportResult = BackupResult(false, context.getString(R.string.fiscal_premium_required))) }
            return
        }
        _uiState.update { it.copy(isExporting = true, exportResult = null) }
        reportJob = viewModelScope.launch {
            var temporary: File? = null
            try {
                fiscalRefreshJob?.join()
                val summary = _uiState.value.fiscalSummary ?: run {
                    refreshFiscalSummary()
                    fiscalRefreshJob?.join()
                    _uiState.value.fiscalSummary
                } ?: throw IllegalStateException(context.getString(R.string.fiscal_empty))
                val file = fiscalSummaryWriter.generate(
                    summary = summary,
                    labels = FiscalSummaryWriter.labelsOf(context),
                    format = format,
                    fiscalConfig = _uiState.value.fiscalConfig
                )
                temporary = file
                if (uri != null) {
                    kotlinx.coroutines.withContext(Dispatchers.IO) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                            context.contentResolver.openOutputStream(uri, "wt").use { output ->
                                requireNotNull(output) { context.getString(R.string.destination_open_error) }
                                file.inputStream().use { it.copyTo(output) }
                            }
                        }
                    }
                } else {
                    val content = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = format.mime
                        putExtra(Intent.EXTRA_STREAM, content)
                        clipData = android.content.ClipData.newRawUri("FinAI IVA", content)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    try {
                        context.startActivity(Intent.createChooser(intent, context.getString(R.string.share_chooser)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (_: android.content.ActivityNotFoundException) {
                        saveFileToDownloads(file, format.mime)
                    }
                }
                onExportGenerated()
                runBestEffort("Record export for review") { inAppReviewTracker?.recordExportCompleted() }
                _uiState.update { it.copy(exportResult = BackupResult(true, context.getString(R.string.report_ready))) }
            } catch (cancelled: CancellationException) {
                _uiState.update { it.copy(exportResult = null) }
                throw cancelled
            } catch (error: Exception) {
                _uiState.update { it.copy(exportResult = BackupResult(false, context.getString(R.string.share_error, error.message.orEmpty()))) }
            } finally {
                if (uri != null || !(_uiState.value.exportResult?.success ?: false)) temporary?.delete()
                _uiState.update { it.copy(isExporting = false) }
            }
        }
    }

    fun clearExportResult() {
        _uiState.update { it.copy(exportResult = null) }
    }

    /**
     * Cierra sesión de Google (desvincula la cuenta de esta app) y limpia
     * el sheetId guardado. Tras esto, la pantalla vuelve al estado "no
     * conectado" y se puede elegir otra cuenta.
     */
    fun signOut() {
        viewModelScope.launch {
            sheetsExportService.signOut()
            cloudBackupScheduler.setEnabled(false)
            cloudBackupPreferences.selectAccount(null)
            invoiceDriveService.clearAccountCache()
            _uiState.update {
                it.copy(
                    isSignedIn = false,
                    email = null,
                    hasSheetLink = false,
                    sheetsUrl = null,
                    cloudBackups = emptyList(),
                    cloudBackupStatus = cloudBackupPreferences.status()
                )
            }
        }
    }
}
