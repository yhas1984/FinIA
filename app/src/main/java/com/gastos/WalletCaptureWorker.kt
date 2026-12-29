package com.gastos

import android.content.Context
import com.gastos.storage.LedgerSlot
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.gastos.domain.model.AutomationCodec
import com.gastos.domain.model.WalletPayment
import com.gastos.storage.WalletPaymentStore
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.encodeToString
import java.util.concurrent.TimeUnit

/** WorkManager durably keeps only normalized data, before any expense is inserted. */
@HiltWorker
class WalletCaptureWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val payments: WalletPaymentStore
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        if (!LedgerSlot.current.ownsWork(inputData.getString(LedgerSlot.WORK_ORIGIN))) return Result.retry()
        return try {
            inputData.getString(PAYMENT)?.let { payload ->
                val payment: WalletPayment = AutomationCodec.json.decodeFromString(payload)
                val session = inputData.getString(SESSION).orEmpty()
                if (session.isEmpty() || session != payments.captureSession()) return Result.success()
                if (!payments.receive(payment, session) && session != payments.captureSession()) return Result.success()
                // A duplicate may still have a durable pending row to process.
            }
            val hasAccess = { NotificationManagerCompat.getEnabledListenerPackages(applicationContext).contains(applicationContext.packageName) }
            if (payments.retryPending(hasAccess)) Result.retry() else Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A database/storage failure must not silently discard the captured event.
            Result.retry()
        }
    }

    companion object {
        private const val PAYMENT: String = "payment"
        private const val SESSION: String = "session"
        private const val TAG: String = com.gastos.storage.WalletPaymentStore.WORK_TAG
        fun schedule(context: Context, payment: WalletPayment? = null, session: String = "", replaceExisting: Boolean = false) {
            val input = androidx.work.Data.Builder().putString(LedgerSlot.WORK_ORIGIN, LedgerSlot.current.name)
            if (payment != null) input.putString(PAYMENT, AutomationCodec.json.encodeToString(payment)).putString(SESSION, session)
            val builder = OneTimeWorkRequestBuilder<WalletCaptureWorker>().addTag(TAG).setInputData(input.build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            WorkManager.getInstance(context).enqueueUniqueWork(LedgerSlot.file("$TAG:${payment?.eventId ?: "recovery"}"),
                if (replaceExisting) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, builder.build())
        }
    }
}
