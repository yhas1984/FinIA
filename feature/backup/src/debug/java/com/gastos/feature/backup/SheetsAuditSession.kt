package com.gastos.feature.backup

import android.accounts.Account
import android.accounts.AccountManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.room.Room
import com.gastos.domain.model.*
import com.gastos.repository.BackupDataRepository
import com.gastos.repository.BackupDataset
import com.gastos.repository.BackupSettingsProvider
import com.gastos.repository.RestorableSettings
import com.gastos.storage.InvoiceImageStorage
import com.gastos.repository.CurrencyPreference
import com.gastos.repository.ExchangeRateProvider
import com.gastos.repository.FiscalProfilePreference
import com.gastos.repository.PremiumStatusProvider
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File

/** Debug only. No Hilt graph, app account, purchase state or local documents are reused. */
class SheetsAuditSession private constructor(base: Context, mode: UserProfileMode) {
    constructor(base: Context) : this(base, UserProfileMode.AUTONOMO)

    /** Use the QA grant, but separate links, files and recovery snapshots for each disposable copy. */
    suspend fun withCopySession(mode: UserProfileMode, run: suspend (SheetsAuditSession) -> Unit) {
        require(mode == UserProfileMode.PARTICULAR || mode == UserProfileMode.NEGOCIO)
        val account = checkNotNull(links.authorizedAccount())
        val prefix = "qa_copy_" + java.util.UUID.randomUUID()
        val names = mutableSetOf<String>()
        val sandbox = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, flags: Int): android.content.SharedPreferences {
                val key = "${prefix}_$name"
                names.add(key)
                return super.getSharedPreferences(key, flags)
            }
            override fun getCacheDir() = File(super.getCacheDir(), prefix)
            override fun getFilesDir() = File(super.getFilesDir(), prefix)
            override fun getNoBackupFilesDir() = File(super.getNoBackupFilesDir(), prefix)
        }
        try {
            val child = SheetsAuditSession(sandbox, mode)
            child.links.selectAuthorizedAccount(account)
            run(child)
        } finally {
            names.forEach { context.deleteSharedPreferences("qa_independent_$it") }
            listOf(sandbox.cacheDir, sandbox.filesDir, sandbox.noBackupFilesDir).forEach { it.deleteRecursively() }
        }
    }

    val context: Context = object : ContextWrapper(base) {
        override fun getSharedPreferences(name: String, mode: Int) =
            base.getSharedPreferences("qa_independent_$name", mode)
        override fun getCacheDir() = File(base.cacheDir, "qa_independent").apply { mkdirs() }
        override fun getNoBackupFilesDir() = File(base.noBackupFilesDir, "qa_independent").apply { mkdirs() }
        override fun getFilesDir() = File(base.filesDir, "qa_independent").apply { mkdirs() }
    }
    class Fixture(private val mode: UserProfileMode = UserProfileMode.AUTONOMO) : PremiumStatusProvider, CurrencyPreference, ExchangeRateProvider, FiscalProfilePreference {
        override suspend fun ledgerMode() = mode
        override val isPremium = MutableStateFlow(true)
        override val isPurchaseStateKnown = MutableStateFlow(true)
        override val hasStoredLifetimePro = MutableStateFlow(false)
        override val defaultCurrency = MutableStateFlow("EUR")
        override val rates = MutableStateFlow(mapOf("EUR" to 1.0))
        override val lastUpdated = MutableStateFlow<Long?>(null)
        override suspend fun refresh() = Unit
        override fun convert(amount: Double, from: String, to: String) = amount.takeIf { from == to }
        override val fiscalProfile = MutableStateFlow(FiscalProfilePreference.ES_AUTONOMO)
        override val fiscalSetup = MutableStateFlow(SpanishFiscalSetup(
            country = "ES", territory = FiscalTerritory.COMUN, indirectTerritory = FiscalTerritory.COMUN,
            contributorType = FiscalContributorType.AUTONOMO_PF, activity = FiscalActivityType.PROFESIONAL,
            irpfRegime = IrpfRegime.ED_SIMPLIFICADA, vatRegime = VatRegime.GENERAL,
            exempt130By70 = false, confirmedAt = 1L
        ))
        override suspend fun saveFiscalSetup(setup: SpanishFiscalSetup) { fiscalSetup.value = setup }
    }
    val fixture = Fixture(mode).apply {
        if (mode != UserProfileMode.AUTONOMO) {
            fiscalProfile.value = FiscalProfilePreference.GENERIC
            fiscalSetup.value = SpanishFiscalSetup(country = "VE")
            defaultCurrency.value = if (mode == UserProfileMode.NEGOCIO) "USD" else "VES"
        }
    }
    companion object {
        const val SCHEMA_VERSION = SheetsSchema.SCHEMA_VERSION
        const val APPEARANCE_VERSION = SheetsAppearancePlan.VERSION
    }
    val links = SheetsLinkStore(context).apply { auditOnly = true }
    val coordinator = SheetsOperationCoordinator()
    val export = SheetsExportService(context, fixture, fixture, fixture, links, coordinator, fixture)

    private class SyntheticRecords(private val data: BackupDataset) : BackupDataRepository {
        override suspend fun snapshot() = data
        override suspend fun replaceAll(dataset: BackupDataset) = error("Read only")
        override suspend fun replaceAllWithRestoreMarker(dataset: BackupDataset, restoreId: String) = error("Read only")
        override suspend fun committedRestoreId(): String? = null
        override suspend fun clearRestoreMarker(restoreId: String) = error("Read only")
    }

    fun archive(images: InvoiceImageStorage, outbox: RemoteSyncOutboxRepository, cache: DriveImageCache,
        repository: BackupDataRepository? = null, preferences: BackupSettingsProvider? = null): BackupArchiveService {
        val records = repository ?: SyntheticRecords(BackupDataset(
            listOf(Invoice(id = 1, fecha = System.currentTimeMillis(), proveedor = "Gasto QA",
                tipo = InvoiceType.GASTO, total = 121.0)), emptyList(),
            listOf(Income(id = 2, fecha = System.currentTimeMillis(), concepto = "Ingreso QA", monto = 242.0)),
            emptyList(), emptyList()
        ))
        check((repository == null) == (preferences == null)) { "Supply both isolated stores for restore" }
        val settings = preferences ?: object : BackupSettingsProvider {
            override suspend fun snapshotSettings() = RestorableSettings()
            override suspend fun restoreSettings(settings: RestorableSettings) = error("Read only")
        }
        // The temporary key exists only in this test process.
        val keys = object : BackupKeyPrefs {
            private val entries = mutableMapOf<String, Any>()
            override fun contains(key: String) = entries.containsKey(key)
            override fun getString(key: String, default: String?) = entries[key] as? String ?: default
            override fun getInt(key: String, default: Int) = entries[key] as? Int ?: default
            override fun putAll(values: Map<String, Any>): Boolean { entries.putAll(values); return true }
            override fun clear(): Boolean { entries.clear(); return true }
        }
        return BackupArchiveService(context, records, settings, images, BackupKeyStore({ keys }, { keys.clear() }),
            BackupRestoreJournal(context), outbox, cache)
    }

    fun isolatedCloud(archive: BackupArchiveService, namespace: java.util.UUID) =
        CloudBackupService(context, archive, export, fixture, namespace)

    suspend fun processImages(queue: RemoteSyncOutboxRepository, invoices: com.gastos.repository.InvoiceRepository,
        incomes: com.gastos.repository.IncomeRepository, uploads: InvoiceDriveService, sync: SheetsSyncManager) {
        val processor = RemoteSyncProcessor(queue, invoices, incomes, uploads, sync)
        queue.pending().filter { it.target == RemoteSyncTarget.INVOICE_DRIVE || it.target == RemoteSyncTarget.INCOME_DRIVE }
            .forEach { check(it.action == RemoteSyncAction.UPSERT); processor.process(it) }
    }

    suspend fun download(archive: BackupArchiveService, id: String, marker: String): File =
        isolatedCloud(archive, java.util.UUID.fromString(marker)).downloadBackup(id)

    @Composable fun SyncButton(syncing: Boolean, onSync: () -> Unit) = LinkedSheetsSyncButton(syncing, onSync)

    // Fail immediately if a future version uses a live repository instead of the isolated snapshot.
    private inline fun <reified T> unusedRepository(): T = java.lang.reflect.Proxy.newProxyInstance(
        T::class.java.classLoader, arrayOf(T::class.java)
    ) { _, method, _ -> error("Unexpected repository call: $method") } as T

    suspend fun syncFromButton(account: DriveAccount, id: String, data: BackupDataset): Int {
        check(links.getSpreadsheetId(account) == id && id.isNotBlank())
        val scheduler = object : RemoteSyncScheduler { override fun schedule() = Unit }
        val queue = Room.inMemoryDatabaseBuilder(context, RemoteSyncOutboxDatabase::class.java).build()
        return try {
            val outbox = RemoteSyncOutboxRepository(queue.dao(), scheduler)
            val manager = SheetsSyncManager(context, fixture, export, unusedRepository(), unusedRepository(),
                unusedRepository(), fixture, fixture, links, coordinator, outbox, scheduler, SyntheticRecords(data))
            manager.syncChanges()
        } finally { queue.close() }
    }

    fun resumeAfterRecovery(account: DriveAccount, id: String) {
        val key = SheetsLinkStore.getAccountPreferenceKey(account.id, account.email)
        check(links.isRecoveryPaused(key, id))
        links.setRecoveryPaused(key, id, false)
    }

    /** A silent audit must never replace the workbook owner with the current default Google account. */
    suspend fun reuseWorkbookGrant() {
        val destination: Pair<String, String> = checkNotNull(links.lastDestination())
        val previous: DriveAccount? = links.authorizedAccount()
        val owner: Account = previous?.takeIf {
            SheetsLinkStore.getAccountPreferenceKey(it.id, it.email) == destination.first
        }?.account ?: withContext(Dispatchers.IO) {
            val candidates: Array<Account> = AccountManager.get(context).getAccountsByType("com.google")
            checkNotNull(candidates.singleOrNull { candidate ->
                val id: String = GoogleAuthUtil.getAccountId(context, candidate.name)
                SheetsLinkStore.getAccountPreferenceKey(id, null) == destination.first
            }) { "The original QA account is not visible to Dev" }
        }
        val request: AuthorizationRequest = AuthorizationRequest.builder()
            .setAccount(owner)
            .setRequestedScopes((driveScopes + listOf("openid", "https://www.googleapis.com/auth/userinfo.email")).map(::Scope))
            .build()
        val result = Identity.getAuthorizationClient(context).authorize(request).await()
        check(!result.hasResolution()) { "Google requires interaction for the existing QA account" }
        val verified: DriveAccount = result.driveAccount()
        check(SheetsLinkStore.getAccountPreferenceKey(verified.id, verified.email) == destination.first)
        check(links.lastDestination() == destination && links.getSpreadsheetId(verified) == destination.second)
        links.selectAuthorizedAccount(verified)
    }

    suspend fun begin(selectAccount: Boolean) = export.beginAuthorization(selectAccount)
    suspend fun finish(data: Intent) = export.finishAuthorization(data)
}
