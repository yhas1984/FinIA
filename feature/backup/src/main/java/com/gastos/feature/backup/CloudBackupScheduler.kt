package com.gastos.feature.backup

import android.content.Context
import com.gastos.storage.LedgerSlot
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CloudBackupScheduler @Inject constructor(
    @ApplicationContext context: Context,
    private val preferences: CloudBackupPreferences
) {
    private val slot = LedgerSlot.current
    private val periodicWork = slot.nameFor(PERIODIC_WORK)
    private val immediateWork = slot.nameFor(IMMEDIATE_WORK)
    private fun origin() = androidx.work.workDataOf(
        LedgerSlot.WORK_ORIGIN to slot.name, ACCOUNT to preferences.status().accountKey
    )
    private val workManager = WorkManager.getInstance(context)

    fun reconcile() {
        if (preferences.status().enabled) schedulePeriodic() else cancel()
    }

    fun setEnabled(enabled: Boolean) {
        preferences.setEnabled(enabled)
        if (enabled) {
            schedulePeriodic()
            enqueueNow()
        } else {
            cancel()
        }
    }

    fun enqueueNow() {
        val request = OneTimeWorkRequestBuilder<CloudBackupWorker>()
            .setInputData(origin())
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .build()
        workManager.enqueueUniqueWork(immediateWork, ExistingWorkPolicy.REPLACE, request)
    }

    fun cancel() {
        workManager.cancelUniqueWork(periodicWork)
        workManager.cancelUniqueWork(immediateWork)
    }

    private fun schedulePeriodic() {
        val request = PeriodicWorkRequestBuilder<CloudBackupWorker>(24, TimeUnit.HOURS)
            .setInputData(origin())
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .build()
        workManager.enqueueUniquePeriodicWork(
            periodicWork,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    private fun networkConstraints(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .setRequiresBatteryNotLow(true)
        .build()

    internal companion object {
        const val ACCOUNT = "finai_backup_owner"
        const val PERIODIC_WORK = "finai_encrypted_cloud_backup"
        const val IMMEDIATE_WORK = "finai_encrypted_cloud_backup_now"
    }
}
