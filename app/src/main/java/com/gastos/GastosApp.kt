package com.gastos

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.gastos.extension.runBestEffort
import com.gastos.feature.backup.BackupArchiveService
import com.gastos.feature.backup.CloudBackupScheduler
import com.gastos.feature.backup.RemoteSyncQueue
import com.gastos.feature.backup.launchPremiumRemoteSyncTrigger
import com.gastos.repository.CountryFiscalConfigRepository
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Misma detección de proceso aislado en todas las APIs (en <28 no existe Process.isIsolated). */
internal fun isIsolatedWidgetProcess(
    sdkInt: Int,
    isIsolatedApi28: () -> Boolean,
    myUid: Int,
    isApplicationUid: (Int) -> Boolean
): Boolean = if (sdkInt >= 28) isIsolatedApi28() else !isApplicationUid(myUid)

@HiltAndroidApp
class GastosApp : Application(), Configuration.Provider {
    // The isolated PDF process must not construct repositories or access private preferences.
    @Inject lateinit var startup: dagger.Lazy<AppStartup>
    @Inject lateinit var workerFactory: dagger.Lazy<HiltWorkerFactory>

    private var isHandoff = false

    override fun attachBaseContext(base: android.content.Context) {
        if (isIsolatedProcess()) return super.attachBaseContext(base)
        val process = if (android.os.Build.VERSION.SDK_INT >= 28) getProcessName() else
            base.getSystemService(android.app.ActivityManager::class.java).runningAppProcesses
                ?.find { it.pid == android.os.Process.myPid() }?.processName
        isHandoff = process?.endsWith(":handoff") == true
        if (!isHandoff) com.gastos.storage.LedgerSlot.initialize(base)
        super.attachBaseContext(localizedContext(base))
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory.get()).build()

    override fun onCreate() {
        super.onCreate()
        if (!isIsolatedProcess() && !isHandoff) startup.get().start()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (isIsolatedProcess() || isHandoff) return
        // API 33 no reenvía APPWIDGET_UPDATE al cambiar fontScale: recalcula el cuerpo común.
        // Usa la escala del nuevo Configuration porque resources aún puede tener la anterior.
        com.gastos.widget.QuickScanWidgets.refreshAll(this, newConfig.fontScale)
        // El launcher puede recolocar el widget (p. ej. 176→160 dp) después del cambio de
        // configuración; un segundo refresco asegura el cálculo con el ancho definitivo.
        widgetRefreshHandler.removeCallbacks(widgetRefreshRunnable)
        widgetRefreshHandler.postDelayed(widgetRefreshRunnable, 800L)
    }

    @android.annotation.SuppressLint("NewApi") // isIsolatedWidgetProcess solo llama a isIsolated en API >= 28
    private fun isIsolatedProcess(): Boolean = isIsolatedWidgetProcess(
        sdkInt = android.os.Build.VERSION.SDK_INT,
        isIsolatedApi28 = { android.os.Process.isIsolated() },
        myUid = android.os.Process.myUid(),
        isApplicationUid = { uid -> android.os.Process.isApplicationUid(uid) }
    )

    private val widgetRefreshHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val widgetRefreshRunnable = Runnable {
        com.gastos.widget.QuickScanWidgets.refreshAll(this)
    }
}

@Singleton
class AppStartup @Inject constructor() {
    @Inject @dagger.hilt.android.qualifiers.ApplicationContext lateinit var context: android.content.Context
    @Inject lateinit var fiscalConfigRepository: CountryFiscalConfigRepository
    @Inject lateinit var cloudBackupScheduler: CloudBackupScheduler
    @Inject lateinit var backupArchiveService: BackupArchiveService
    @Inject lateinit var remoteSyncOutbox: com.gastos.feature.backup.RemoteSyncOutboxRepository
    @Inject lateinit var backupDataRepository: com.gastos.repository.BackupDataRepository
    @Inject lateinit var remoteSyncQueue: RemoteSyncQueue
    @Inject lateinit var premiumStatus: com.gastos.repository.PremiumStatusProvider

    @Inject lateinit var categoryCatalog: com.gastos.storage.CategoryCatalog
    @Inject lateinit var syncRelay: com.gastos.feature.backup.AutomationSyncRelay

    @Inject lateinit var limitNotifier: com.gastos.automation.LimitNotifier

    @Inject lateinit var dailyReminderScheduler: com.gastos.feature.settings.DailyReminderScheduler

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun start() {
        val startupTime = System.currentTimeMillis()
        applicationScope.launch {
            runBestEffort("Initialize fiscal defaults") { fiscalConfigRepository.insertDefaultConfigs() }
            runBestEffort("Initialize categories") { categoryCatalog.initialize() }
            runBestEffort("Recover interrupted restore") { backupArchiveService.recoverInterruptedRestore() }
            runBestEffort("Clean temporary backups") { backupArchiveService.cleanupTemporaryFiles(startupTime) }
            runBestEffort("Reconcile sync queue") { remoteSyncOutbox.reconcile(backupDataRepository.snapshot(), preserveDeletes = true) }
            WalletCaptureWorker.schedule(context)
        }
        applicationScope.launch { syncRelay.observe() }
        applicationScope.launch { limitNotifier.observe() }
        // Si Pro se restaura con la app abierta, el outbox de Sheets no espera al backoff de WorkManager.
        applicationScope.launchPremiumRemoteSyncTrigger(premiumStatus.isPremium) { delayMillis ->
            // REPLACE inmediato: no espera a que termine el reintento diferido anterior.
            remoteSyncQueue.scheduleAfter(delayMillis)
        }
        cloudBackupScheduler.reconcile()
        remoteSyncQueue.schedule()
        applicationScope.launch { runBestEffort("Reconcile daily reminders") { dailyReminderScheduler.reconcile() } }
    }
}
