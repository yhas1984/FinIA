package com.gastos.feature.backup

import android.content.Context
import com.gastos.storage.LedgerSlot
import dagger.hilt.android.qualifiers.ApplicationContext
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.gastos.extension.SafeLog
import com.gastos.repository.AccountSubscriptionRepository
import com.gastos.repository.PremiumStatusProvider
import com.gastos.repository.PremiumVerification
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Qué hacer con el backup diario tras comprobar el entitlement. */
internal enum class CloudBackupEntitlementDecision { RUN, SKIP_INACTIVE, SKIP_UNVERIFIED }

/**
 * Decisión pura del worker: un fallo de verificación no se convierte en un éxito silencioso.
 * Se reintenta con backoff y se registra un error visible en ambos casos de omisión.
 */
internal fun cloudBackupDecision(
    verification: PremiumVerification
): CloudBackupEntitlementDecision = when (verification) {
    PremiumVerification.ACTIVE -> CloudBackupEntitlementDecision.RUN
    PremiumVerification.INACTIVE -> CloudBackupEntitlementDecision.SKIP_INACTIVE
    PremiumVerification.UNVERIFIED -> CloudBackupEntitlementDecision.SKIP_UNVERIFIED
}

@HiltWorker
class CloudBackupWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted params: WorkerParameters,
    private val cloudBackupService: CloudBackupService,
    private val archiveService: BackupArchiveService,
    private val sheetsExportService: SheetsExportService,
    private val premiumStatus: PremiumStatusProvider,
    private val accountSubscriptionRepository: AccountSubscriptionRepository,
    private val preferences: CloudBackupPreferences
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        if (!LedgerSlot.current.ownsWork(inputData.getString(LedgerSlot.WORK_ORIGIN))) return Result.retry()
        val expected = inputData.getString(CloudBackupScheduler.ACCOUNT)
        if (sheetsExportService.isSignedIn()) {
            val current = cloudBackupService.accountKey()
            if (expected != null && expected != current) return Result.success()
            preferences.selectAccount(current)
        }
        if (!preferences.status().enabled) return Result.success()
        // La sesión vinculada puede seguir activa en el servidor aunque Play no tenga la compra
        // local. Se reverifica /v2 antes de decidir para no saltarse la copia de un suscriptor.
        refreshLinkedSession()
        // El flag local de Premium caduca a los 7 días. Sin esta espera, un proceso nuevo de
        // WorkManager se saltaba la copia de un cliente de pago sin avisar.
        when (cloudBackupDecision(premiumStatus.verifyFreshPremium(PREMIUM_CHECK_TIMEOUT_MS))) {
            CloudBackupEntitlementDecision.SKIP_INACTIVE -> {
                preferences.recordError(appContext.getString(R.string.cloud_backup_premium_inactive))
                return Result.success()
            }
            CloudBackupEntitlementDecision.SKIP_UNVERIFIED -> {
                preferences.recordError(appContext.getString(R.string.cloud_backup_premium_unverified))
                return if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.success()
            }
            CloudBackupEntitlementDecision.RUN -> Unit
        }
        if (!archiveService.isPasswordConfigured()) return Result.success()
        if (!sheetsExportService.isSignedIn()) {
            preferences.recordError(appContext.getString(R.string.reconnect_google_backup_auto))
            return Result.success()
        }
        val operationAccount = cloudBackupService.accountKey()
        return try {
            if (expected != null && operationAccount != expected) return Result.success()
            val backup = cloudBackupService.createBackupFor(operationAccount)
            preferences.recordSuccess(backup.createdAt, backup.accountKey)
            if (backup.maintenancePending) preferences.recordError(appContext.getString(R.string.cloud_maintenance_pending), backup.accountKey)
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val classified = GoogleApiErrorClassifier.classify(
                error,
                GoogleApiErrorContext(
                    featureLabel = appContext.getString(R.string.auto_backup_feature_label),
                    networkMessage = appContext.getString(R.string.drive_network_message),
                    transientMessage = appContext.getString(R.string.drive_transient_message),
                    quotaMessage = appContext.getString(R.string.drive_quota_message),
                    genericMessage = appContext.getString(R.string.drive_generic_message)
                )
            )
            if (classified.category != GoogleApiErrorCategory.CANCELLATION) {
                SafeLog.e(TAG, "Backup automático falló (${classified.category})", error)
            }
            preferences.recordError(classified.message, operationAccount)
            if (classified.shouldRetry && runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.success()
        }
    }

    /**
     * Refresca `/v2/subscriptions/status` cuando hay una sesión vinculada. La renovación del
     * token de 24 h ya no depende de la compra local; si la red falla, se deja que la
     * verificación fresca devuelva UNVERIFIED y el worker lo registre.
     */
    private suspend fun refreshLinkedSession() {
        if (accountSubscriptionRepository.sessionState.value.sessionToken == null) return
        withTimeoutOrNull(SESSION_CHECK_TIMEOUT_MS) {
            runCatching { accountSubscriptionRepository.refreshStatus() }
        }
    }

    private companion object {
        const val TAG = "CloudBackupWorker"
        const val MAX_RETRY_ATTEMPTS = 3
        const val PREMIUM_CHECK_TIMEOUT_MS = 7_000L
        const val SESSION_CHECK_TIMEOUT_MS = 7_000L
    }
}
