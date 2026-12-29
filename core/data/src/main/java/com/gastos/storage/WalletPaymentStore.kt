package com.gastos.storage

import com.gastos.extension.commitChanges
import android.content.Context
import androidx.room.withTransaction
import androidx.work.Operation
import androidx.work.WorkManager
import com.gastos.extension.runBestEffort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.gastos.data.local.entity.*
import com.gastos.domain.model.*
import com.gastos.local.database.AppDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WalletPaymentStore @Inject constructor(@ApplicationContext private val context: Context, private val database: AppDatabase) {
    private val settings get() = context.getSharedPreferences(com.gastos.storage.LedgerSlot.file(PREFERENCES), Context.MODE_PRIVATE)
    // Aviso al usuario cuando el gasto queda registrado (best-effort, no rompe la captura).
    private val captureNotifier = WalletCaptureNotifier(context)
    val enabled: Boolean get() = settings.getBoolean("enabled", false)
    /** Desactiva capturas y cancela workers pendientes antes del borrado de cuenta. */
    /**
     * Desactiva y borra la sesión de captura. Los workers pendientes fallan por
     * `session != storedSession`; la cancelación se espera en IO.
     */
    suspend fun clearForAccountDeletion(): Boolean = withContext(Dispatchers.IO) {
        val prefsCleared = settings.commitChanges { clear() }
        val workCancelled = runCatching {
            isWorkCancellationSuccessful(
                WorkManager.getInstance(context).cancelAllWorkByTag(WORK_TAG).result.get()
            )
        }.getOrDefault(false)
        runBestEffort("Prune completed work") { WorkManager.getInstance(context).pruneWork().result.get() }
        prefsCleared && workCancelled
    }

    @Synchronized
    fun setEnabled(enabled: Boolean) {
        val wasEnabled = this.enabled
        val hadSession = settings.getString("session", null) != null
        check(settings.commitChanges {
            putBoolean("enabled", enabled)
            // Opt-out conserva la sesión para no perder un worker ya aceptado; solo un opt-in
            // nuevo (o la primera activación) genera sesión y evita importar el backlog antiguo.
            if (shouldStartWalletSession(enabled, wasEnabled, hadSession)) {
                putString("session", java.util.UUID.randomUUID().toString())
                putLong(SESSION_START, System.currentTimeMillis())
            }
        }) { "WALLET_SETTINGS_FAILED" }
    }
    @Synchronized
    fun captureSession(): String {
        if (!enabled) return ""
        if (settings.getString("session", null) == null) setEnabled(true)
        // Older opt-ins have no trustworthy lower bound. Initialize it on first connection,
        // before any new notification arrives, without invalidating accepted background work.
        if (!settings.contains(SESSION_START) &&
            !settings.commitChanges { putLong(SESSION_START, System.currentTimeMillis()) }
        ) return ""
        return settings.getString("session", "").orEmpty()
    }

    /** Bind the event and the consent boundary to the same opt-in, including reconnects. */
    @Synchronized
    fun sessionForNotice(occurredAt: Long, postedAt: Long, maxAgeMs: Long): String? {
        val session = captureSession().takeIf { it.isNotBlank() } ?: return null
        val now = System.currentTimeMillis()
        val start = settings.getLong(SESSION_START, now)
        return session.takeIf { noticeInSession(occurredAt, postedAt, start, now, maxAgeMs) }
    }

    suspend fun receive(payment: WalletPayment, session: String): Boolean = database.withTransaction {
        WalletPaymentPolicy.validate(payment)
        // Un worker encolado con una sesión anterior no puede volver a escribir el gasto
        // después de desactivar Wallet o de borrar la cuenta.
        val storedSession = settings.getString("session", "").orEmpty()
        if (!mayCapture(session, storedSession)) return@withTransaction false
        val dao = database.automationDao()
        if (dao.record("wallet:${payment.eventId}") != null || dao.record(pendingId(payment.eventId)) != null) return@withTransaction false
        putCapture(WalletCaptureRecord(payment, session))
        true
    }

    /** Keep normalized evidence durable even when the financial transaction fails. */
    suspend fun capture(payment: WalletPayment): Boolean {
        if (!enabled) return false
        receive(payment, captureSession())
        return process(pendingId(payment.eventId))
    }

    suspend fun retryPending(hasAccess: () -> Boolean = { true }): Boolean {
        if (!enabled || !hasAccess()) return false
        val records = pendingCaptures()
        records.filter { it.session == captureSession() && it.status != WalletCaptureStatus.IGNORED && it.attempts < WalletPaymentPolicy.MAX_ATTEMPTS }.forEach {
            try { process(pendingId(it.payment.eventId), hasAccess) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* The normalized event and stable error remain available. */ }
        }
        return enabled && hasAccess() && pendingCaptures().any { it.session == captureSession() && it.status != WalletCaptureStatus.IGNORED && it.attempts < WalletPaymentPolicy.MAX_ATTEMPTS }
    }

    suspend fun retry(id: String) = database.withTransaction {
        require(enabled) { "WALLET_DISABLED" }
        val record: WalletCaptureRecord = AutomationCodec.json.decodeFromString(requireNotNull(database.automationDao().record(id)).payload)
        putCapture(record.copy(session = captureSession(), status = WalletCaptureStatus.PENDING, attempts = 0, error = null))
    }

    suspend fun ignore(id: String) = database.withTransaction {
        val record: WalletCaptureRecord = AutomationCodec.json.decodeFromString(requireNotNull(database.automationDao().record(id)).payload)
        putCapture(record.copy(status = WalletCaptureStatus.IGNORED))
    }

    private suspend fun pendingCaptures(): List<WalletCaptureRecord> = database.automationDao().records(WalletPaymentPolicy.CAPTURE_TYPE)
        .map { AutomationCodec.json.decodeFromString(it.payload) }

    private suspend fun process(id: String, hasAccess: () -> Boolean = { true }): Boolean {
        try {
            val captured = database.withTransaction {
                val row = database.automationDao().record(id) ?: return@withTransaction null
                val capture: WalletCaptureRecord = AutomationCodec.json.decodeFromString(row.payload)
                if (!enabled || !hasAccess() || capture.session != captureSession() || capture.status == WalletCaptureStatus.IGNORED || capture.attempts >= WalletPaymentPolicy.MAX_ATTEMPTS) return@withTransaction null
                val payment: WalletPayment = capture.payment
                if (database.automationDao().record("wallet:${payment.eventId}") != null) {
                    database.automationDao().deleteRecord(id)
                    return@withTransaction null
                }
                // Segundo guard: si Wallet re-publicó el MISMO aviso con un `when` nuevo, el eventId cambia y
                // el chequeo anterior no lo ve — la identidad del aviso (id|tag) decide. Un evento deshecho no
                // cuenta: su gasto ya no está, así que no debe bloquear una compra real posterior.
                val recentEvents: List<PaymentEvent> = database.automationDao().records("PAYMENT")
                    .map { AutomationCodec.json.decodeFromString<PaymentEvent>(it.payload) }
                    .filter { !it.undone }
                if (WalletPaymentPolicy.isDuplicateNotice(payment, recentEvents)) {
                    database.automationDao().deleteRecord(id)
                    return@withTransaction null
                }
                register(payment)
                // A disable during a suspended database call rolls the transaction back.
                check(enabled && hasAccess() && capture.session == captureSession()) { "WALLET_DISABLED" }
                database.automationDao().deleteRecord(id)
                capture
            }
            // Confirmation only after the expense is durably committed.
            if (captured != null) captureNotifier.notifyCaptured(captured.payment)
            return captured != null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (failure.message == "WALLET_DISABLED") return false
            database.withTransaction {
                database.automationDao().record(id)?.let { row ->
                    val capture: WalletCaptureRecord = AutomationCodec.json.decodeFromString(row.payload)
                    putCapture(capture.copy(status = WalletCaptureStatus.FAILED,
                        attempts = (capture.attempts + 1).coerceAtMost(WalletPaymentPolicy.MAX_ATTEMPTS), error = "WALLET_STORAGE_FAILED"))
                }
            }
            throw failure
        }
    }

    private suspend fun register(payment: WalletPayment) {
        val evidence = DocumentEvidence(ScannedDocument(issuer = payment.merchant, total = payment.amount,
            currency = payment.currency, date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date(payment.occurredAt))),
            fieldOrigins = setOf("issuer", "date", "currency", "total").associateWith { DocumentFieldOrigin.WALLET })
        val record = CategoryCatalog(database).assign(Invoice(documentUuid = java.util.UUID.randomUUID().toString(), proveedor = payment.merchant,
            total = payment.amount, fecha = payment.occurredAt, moneda = payment.currency, ivaPercent = null,
            paisCodigo = "", notas = context.getString(com.gastos.data.R.string.wallet_event_date), tipo = InvoiceType.GASTO, origin = "WALLET", evidence = evidence), useRules = true)
        database.invoiceDao().insertInvoice(record.toEntity())
        database.automationDao().putRecord(AutomationRecordEntity("wallet:${payment.eventId}", "PAYMENT",
            AutomationCodec.json.encodeToString(PaymentEvent(payment.eventId, payment.notificationKey, record.documentUuid, payment.occurredAt,
                merchant = payment.merchant, amount = payment.amount, currency = payment.currency))))
        FinancialMutationStore(context, database).enqueue(record.documentUuid)
        database.chatMessageDao().insertAndTrim(createDocumentChatMessage(context, record.documentIdentity()))
    }
    suspend fun undo(id: String) = database.withTransaction {
        val row = requireNotNull(database.automationDao().record(id))
        val event: PaymentEvent = AutomationCodec.json.decodeFromString(row.payload)
        val bankLinked = database.automationDao().records("BANK_ROW").any {
            AutomationCodec.json.decodeFromString<BankTransaction>(it.payload).documentUuid == event.documentUuid
        }
        val invoice = database.invoiceDao().documentRecords().firstOrNull { it.documentUuid == event.documentUuid }
        require(WalletPaymentPolicy.canUndo(event, invoice?.toDomain(), bankLinked)) { "PAYMENT_CHANGED" }
        // A remote deletion is prepared durably by the caller before this transaction.
        val current = requireNotNull(invoice)
        database.invoiceDao().deleteByIdentity(current.id, current.documentUuid)
        database.automationDao().putRecord(row.copy(payload = AutomationCodec.json.encodeToString(event.copy(undone = true))))
    }
    private suspend fun putCapture(record: WalletCaptureRecord) = database.automationDao().putRecord(
        AutomationRecordEntity(pendingId(record.payment.eventId), WalletPaymentPolicy.CAPTURE_TYPE, AutomationCodec.json.encodeToString(record)))
    private fun pendingId(eventId: String): String = "wallet:pending:$eventId"
    companion object {
        private const val SESSION_START = "session_start_ms"

        internal fun noticeInSession(occurredAt: Long, postedAt: Long, start: Long, now: Long, maxAgeMs: Long): Boolean =
            occurredAt in maxOf(start, now - maxAgeMs)..now && postedAt in start..now

        const val PREFERENCES = "finai_wallet_capture"
        const val WORK_TAG = "finai-wallet-capture"

        internal fun shouldStartWalletSession(enabled: Boolean, wasEnabled: Boolean, hasSession: Boolean): Boolean =
            enabled && (!wasEnabled || !hasSession)

        internal fun mayCapture(session: String, storedSession: String): Boolean =
            session.isNotBlank() && session == storedSession

        internal fun isWorkCancellationSuccessful(state: Operation.State): Boolean =
            state is Operation.State.SUCCESS
    }
}
