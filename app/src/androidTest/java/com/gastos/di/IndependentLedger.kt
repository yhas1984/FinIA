package com.gastos.di

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.gastos.domain.usecase.SaveIncomeUseCase
import com.gastos.domain.usecase.SaveInvoiceUseCase
import com.gastos.feature.ai.AIService
import com.gastos.feature.ai.GeminiRestClient
import com.gastos.feature.backup.*
import com.gastos.feature.chatbot.ChatbotViewModel
import com.gastos.feature.chatbot.DocumentCaptureViewModel
import com.gastos.feature.voice.VoiceRecognitionService
import com.gastos.local.database.AppDatabase
import com.gastos.repository.*
import com.gastos.repository.impl.*
import com.gastos.storage.*
import com.google.api.client.googleapis.extensions.android.gms.auth.GoogleAccountCredential
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import com.google.api.services.drive.Drive
import com.google.api.services.drive.DriveScopes
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.junit.After

/** Explicit opt-in. The real account is used only via the separate authorization and link of the audit. */
abstract class OptionalDeviceTest {
    internal var isolated: IndependentLedger? = null
        private set

    internal suspend fun testApp(context: Context, seed: Boolean = true): LiveAccountTestEntryPoint {
        val args = InstrumentationRegistry.getArguments()
        if (args.getString("existingOnly") != "true") {
            check(args.getString("liveSheetsAudit") != "true") { "Use existingOnly for the independent book" }
            return EntryPointAccessors.fromApplication(context, LiveAccountTestEntryPoint::class.java)
        }
        check(context.packageName == "com.gastos.ingresos.dev" && args.getString("liveSheetsAudit") == "true")
        return withContext(Dispatchers.IO) {
            val ledger = IndependentLedger(SheetsAuditSession(context))
            isolated = ledger
            ledger.verifyDestination()
            if (seed) ledger.snapshots().replaceAll(auditDataset())
            ledger
        }
    }

    @After fun closeLedger() { isolated?.close() }
}

/** Real repositories, an in-memory Room database and a separate outbox. No WorkManager jobs. */
internal class IndependentLedger(val session: SheetsAuditSession) : LiveAccountTestEntryPoint, AutoCloseable {
    val context = session.context
    private val fixture = session.fixture
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val queue = Room.inMemoryDatabaseBuilder(context, RemoteSyncOutboxDatabase::class.java).build()
    private val scheduler = object : RemoteSyncScheduler { override fun schedule() = Unit }
    private val records = BackupDataRepositoryImpl(db.backupDao(), db)
    private val expenseRepo = InvoiceRepositoryImpl(db.invoiceDao(), db.productDao(), db)
    private val incomeRepo = IncomeRepositoryImpl(db.incomeDao(), db)
    private val productRepo = ProductRepositoryImpl(db.productDao())
    private val config = CountryFiscalConfigRepositoryImpl(db.countryFiscalConfigDao())
    private val syncQueue = RemoteSyncOutboxRepository(queue.dao(), scheduler)
    private val manager = SheetsSyncManager(context, fixture, session.export, expenseRepo, incomeRepo, productRepo,
        fixture, fixture, session.links, session.coordinator, syncQueue, scheduler, records)
    private val storage = InvoiceImageStorage(context)
    private val drafts = DocumentCaptureStore(context, db, storage)
    private val uploads = InvoiceDriveService(context, session.export, expenseRepo, fixture, syncQueue, incomeRepo)
    private val driveCache = DriveImageCache(context, uploads, storage)
    private val ai = lazy { AIService(context, config, GeminiRestClient(), fixture, TestAiConsentProvider) }
    private val preferences = object : BackupSettingsProvider {
        private var value = RestorableSettings(darkMode = "light")
        override suspend fun snapshotSettings() = value
        override suspend fun restoreSettings(settings: RestorableSettings) { value = settings }
    }
    val cloudNamespace = java.util.UUID.randomUUID()
    val archive by lazy { session.archive(storage, syncQueue, driveCache, records, preferences) }
    val account = checkNotNull(session.export.getLastSignedInAccount())
    private val credential = GoogleAccountCredential.usingOAuth2(context, listOf(DriveScopes.DRIVE_FILE))
        .setSelectedAccount(account.account)
    val driveApi = Drive.Builder(NetHttpTransport(), GsonFactory.getDefaultInstance(), credential)
        .setApplicationName("FinAI QA").build()
    val book = session.links.getSpreadsheetId(account).also { check(it.isNotBlank()) }
    val name get() = "FinAI QA · " + session.links.writerId().take(8)
    fun verifyDestination() { check(ownBook(driveApi, session, account) == book) }

    override fun database() = db
    override fun reader() = ai.value
    override fun captureStore() = drafts
    override fun snapshots() = records
    override fun settings(): BackupSettingsProvider = preferences
    override fun invoices() = expenseRepo
    override fun incomes() = incomeRepo
    override fun sheets() = session.export
    override fun sync() = manager
    override fun drive() = uploads
    override fun images() = storage
    override fun cache() = driveCache
    override fun outbox() = syncQueue
    override fun premium() = fixture
    override fun billing(): Nothing = error("The QA ledger must never touch Play billing")

    suspend fun export() {
        val data = records.financialSnapshot()
        check(session.export.exportToSheets(account, data.invoices, data.incomes, data.products, book).second == book)
        check(session.export.appearance.value.error == null)
    }

    private fun backupModel(): BackupViewModel {
        val cloud = CloudBackupPreferences(context)
        return BackupViewModel(context, archive, session.isolatedCloud(archive, cloudNamespace),
            CloudBackupScheduler(context, cloud), cloud, BackupRestoreCoordinator(), session.export, manager,
            uploads, expenseRepo, incomeRepo, productRepo, fixture, fixture, fixture,
            FinancialReportWriter(context, records, fixture, fixture), FiscalSummaryWriter(context), config,
            object : ManualEntryDefaultsProvider {
                override suspend fun manualEntryDefaults() = ManualEntryDefaults("EUR", "ES")
            }, records, fiscalProfilePreference = fixture)
    }

    private var folder: String? = null

    suspend fun prepareImages() = withContext(Dispatchers.IO) {
        verifyDestination()
        val meta = com.google.api.services.drive.model.File().setName("FinAI QA $cloudNamespace")
            .setMimeType("application/vnd.google-apps.folder")
            .setAppProperties(mapOf("finaiImageTest" to cloudNamespace.toString()))
        val created = driveApi.files().create(meta).setFields("id,shared,ownedByMe").execute()
        check(created.shared == false && created.ownedByMe == true)
        folder = created.id
        val prefs = context.getSharedPreferences(UserLocalDataRegistry.DRIVE_SYNC_PREFERENCES, Context.MODE_PRIVATE)
        check(prefs.edit().putString("folder_id_${account.id.hashCode()}", created.id).commit())
    }

    /** Delete only the synthetic files created by this invocation, never an existing cloud backup. */
    suspend fun cleanJourney(captured: Set<String>) = withContext(Dispatchers.IO) {
        uploads.clearAccountCache()
        val scoped = GoogleAccountCredential.usingOAuth2(context, listOf(DriveScopes.DRIVE_APPDATA))
            .setSelectedAccount(account.account)
        val appData = Drive.Builder(NetHttpTransport(), GsonFactory.getDefaultInstance(), scoped)
            .setApplicationName("FinAI QA").build()
        val query = "appProperties has { key='finaiBackup' and value='qa-$cloudNamespace' }"
        val copies = appData.files().list().setSpaces("appDataFolder").setQ(query).setFields("files(id,appProperties)").execute()
        for (file in copies.files.orEmpty()) {
            check(file.appProperties["finaiBackup"] == "qa-$cloudNamespace")
            appData.files().delete(file.id).execute()
        }
        check(appData.files().list().setSpaces("appDataFolder").setQ(query).execute().files.isNullOrEmpty())
        folder?.let { id ->
            val owner = driveApi.files().get(id).setFields("appProperties,ownedByMe,shared").execute()
            check(owner.ownedByMe == true && owner.shared == false &&
                owner.appProperties["finaiImageTest"] == cloudNamespace.toString())
            fun children() = driveApi.files().list().setQ("'$id' in parents")
                .setFields("nextPageToken,files(id,appProperties,ownedByMe)").execute()
            val files = children()
            check(files.nextPageToken == null)
            for (file in files.files.orEmpty()) {
                check(file.ownedByMe == true && file.appProperties["finaiUuid"] in captured)
                driveApi.files().delete(file.id).execute()
            }
            check(children().files.isNullOrEmpty())
            driveApi.files().delete(id).execute()
        }
        verifyDestination()
        records.replaceAll(auditDataset())
        export()
    }

    fun models(owner: androidx.lifecycle.ViewModelStoreOwner) = ViewModelProvider(owner, object : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val value = when (modelClass) {
                BackupViewModel::class.java -> backupModel()
                DocumentCaptureViewModel::class.java -> DocumentCaptureViewModel(context, reader(), drafts, storage, manager)
                ChatbotViewModel::class.java -> ChatbotViewModel(context, reader(), ChatMessageRepositoryImpl(db.chatMessageDao()),
                    fixture, VoiceRecognitionService(context), expenseRepo, incomeRepo, productRepo, manager, uploads,
                    syncQueue, storage, SaveInvoiceUseCase(expenseRepo), SaveIncomeUseCase(incomeRepo), fixture, fixture,
                    CommandOperationStore(context, db))
                else -> error("Unexpected QA model")
            }
            return checkNotNull(modelClass.cast(value))
        }
    })

    override fun close() {
        if (ai.isInitialized()) kotlinx.coroutines.runBlocking { ai.value.configureGemini("", "") }
        queue.close()
        db.close()
    }
}
