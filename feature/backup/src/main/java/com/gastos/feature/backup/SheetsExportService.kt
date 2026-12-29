package com.gastos.feature.backup

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.gastos.domain.model.Income
import com.gastos.domain.model.Invoice
import com.gastos.domain.model.InvoiceType
import com.gastos.domain.model.Product
import com.gastos.extension.SafeLog
import com.gastos.repository.CurrencyPreference
import com.gastos.repository.ExchangeRateProvider
import com.gastos.repository.PremiumStatusProvider
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.api.client.googleapis.json.GoogleJsonResponseException
import com.google.api.client.googleapis.extensions.android.gms.auth.GoogleAccountCredential
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import com.google.api.services.drive.Drive
import com.google.api.services.drive.DriveScopes
import com.google.api.services.drive.model.File as DriveFile
import com.google.api.services.sheets.v4.Sheets
import com.google.api.services.sheets.v4.model.AddSheetRequest
import com.google.api.services.sheets.v4.model.BatchUpdateSpreadsheetRequest
import com.google.api.services.sheets.v4.model.CellFormat
import com.google.api.services.sheets.v4.model.Color
import com.google.api.services.sheets.v4.model.DeleteSheetRequest
import com.google.api.services.sheets.v4.model.GridProperties
import com.google.api.services.sheets.v4.model.NumberFormat
import com.google.api.services.sheets.v4.model.RepeatCellRequest
import com.google.api.services.sheets.v4.model.Request
import com.google.api.services.sheets.v4.model.SheetProperties
import com.google.api.services.sheets.v4.model.Spreadsheet
import com.google.api.services.sheets.v4.model.SpreadsheetProperties
import com.google.api.services.sheets.v4.model.TextFormat
import com.google.api.services.sheets.v4.model.UpdateCellsRequest
import com.google.api.services.sheets.v4.model.ValueRange
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** Google authentication and safe, account-scoped FinAI workbook access. */
internal data class SheetsRefreshDecision(
    val initializeFilters: Boolean,
    val resetAppearance: Boolean
)

/** A fiscal-profile switch appends/renames columns, so filters and appearance must refresh. */
internal fun sheetsRefreshDecision(
    schemaVersion: Int?,
    previous: SheetsFiscalProfile,
    current: SheetsFiscalProfile
): SheetsRefreshDecision = SheetsRefreshDecision(
    initializeFilters = schemaVersion != SheetsSchema.SCHEMA_VERSION || previous != current,
    // A schema bump always appends managed columns, so the appearance pass must style them.
    resetAppearance = schemaVersion != SheetsSchema.SCHEMA_VERSION || previous != current
)

@Singleton
class SheetsExportService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val premiumStatus: PremiumStatusProvider,
    private val exchangeRateProvider: ExchangeRateProvider,
    private val currencyPreference: CurrencyPreference,
    private val sheetsLinkStore: SheetsLinkStore,
    private val operationCoordinator: SheetsOperationCoordinator,
    private val fiscalProfile: com.gastos.repository.FiscalProfilePreference
) : com.gastos.repository.GoogleSessionSignOut {
    private val _appearance = kotlinx.coroutines.flow.MutableStateFlow(SheetsAppearanceState())
    val appearance: kotlinx.coroutines.flow.StateFlow<SheetsAppearanceState> = _appearance
    private val fiscalManualInputsStore = FiscalManualInputsStore(context)

    companion object {
        private const val SPREADSHEET_MIME_TYPE = "application/vnd.google-apps.spreadsheet"
        private const val FINAI_SHEET_PROPERTY = "finaiSpreadsheet"
        private const val FINAI_SCHEMA_VERSION_PROPERTY = "finaiSchemaVersion"
        private const val FINAI_SCHEMA_LOCALE_PROPERTY = "finaiSchemaLocale"
        private const val FINAI_FISCAL_PROFILE_PROPERTY = "finaiFiscalProfile"
        private const val FINAI_SHEET_PROPERTY_VALUE = "true"
    }

    /** drive.file covers app-created Sheets. Request identity only to select the matching Drive account. */
    internal suspend fun beginAuthorization(selectAccount: Boolean = true): PendingIntent? {
        val request = AuthorizationRequest.builder()
            .setRequestedScopes((driveScopes + listOf("openid", "https://www.googleapis.com/auth/userinfo.email")).map(::Scope))
            .apply { if (selectAccount) setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT) }
            .build()
        val result = Identity.getAuthorizationClient(context).authorize(request).await()
        if (result.hasResolution()) return checkNotNull(result.pendingIntent)
        sheetsLinkStore.selectAuthorizedAccount(result.driveAccount())
        return null
    }

    internal suspend fun finishAuthorization(data: Intent) {
        val result = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
        sheetsLinkStore.selectAuthorizedAccount(result.driveAccount())
    }

    override fun signOut() = sheetsLinkStore.selectAuthorizedAccount(null)

    fun isSignedIn(): Boolean = getLastSignedInAccount() != null

    fun getSignedInEmail(): String? = getLastSignedInAccount()?.email

    fun getLastSignedInAccount(): DriveAccount? = sheetsLinkStore.authorizedAccount()

    suspend fun exportToSheets(
        account: DriveAccount,
        invoices: List<Invoice>,
        incomes: List<Income>,
        products: List<Product>,
        existingSpreadsheetId: String = "",
        discardMissingCreation: Boolean = false
    ): Pair<String, String> = operationCoordinator.mutex.withLock {
        withContext(Dispatchers.IO) {
            check(premiumStatus.isPremium.value) { context.getString(R.string.sheets_export_requires_premium) }
            val (sheets, drive) = services(account)
            checkAccount(account)
            val stored = sheetsLinkStore.getSpreadsheetId(account)
            val linked = existingSpreadsheetId.ifBlank { stored }
            check(!sheetsLinkStore.auditOnly || linked.isNotBlank() && linked == stored) { "SHEETS_LINK_UNAVAILABLE" }
            val pendingToken = sheetsLinkStore.pendingCreation(account)
            val reusable = if (linked.isNotBlank()) {
                // A failed read below must never create a replacement book silently.
                SpreadsheetResolution(linked)
            } else if (pendingToken != null) null // The exact token wins over a generic newest-file scan.
            else findReusableSpreadsheet(drive, sheetsLinkStore.getLegacySpreadsheetId(), account.email)
            val id = reusable?.id ?: SheetsWorkbookCreation(drive, remoteLedger()).create(
                pendingToken, discardMissingCreation) { sheetsLinkStore.recordCreation(account, it) }
            val isLinked = stored == id || reusable?.adoptedLegacyId == true || reusable == null
            val properties = writableProperties(drive, id, isLinked)
            val version = properties[FINAI_SCHEMA_VERSION_PROPERTY]?.toIntOrNull()
            val locale = if (reusable == null) resolveSchemaLocale() else resolveSpreadsheetLocale(drive, sheets, id) ?: resolveSchemaLocale()
            checkAccount(account)
            try {
                verifyWriter(drive, id, allowClaim = true, linked = isLinked)
            } catch (failure: IllegalStateException) {
                if (failure.message == "SHEETS_OTHER_DEVICE" && stored.isBlank()) sheetsLinkStore.rememberWriter(account, id)
                throw failure
            }
            if (reusable != null) createVerifiedCopy(sheets, account, id)
            // Only confirmed, compatible books replace the link. Retain the creation token until then.
            checkAccount(account)
            sheetsLinkStore.setSpreadsheetId(account, id)
            val previousProfile = SheetsFiscalProfile.fromValue(properties[FINAI_FISCAL_PROFILE_PROPERTY])
            val profile = SheetsFiscalProfile.fromPreference(fiscalProfile.fiscalProfile.value)
                ?: previousProfile
            val refresh = sheetsRefreshDecision(version, previousProfile, profile)
            SheetsWorkbookEngine(sheets, id, conversion(locale), profile, previousProfile,
                manualInputsFor = { year, quarter -> fiscalManualInputsStore.get(year, quarter) },
                setup = fiscalProfile.fiscalSetup.value) { verifyWriter(drive, id) }.write(invoices, incomes, products,
                full = true,
                initializeFilters = refresh.initializeFilters,
                initializeWorkbook = properties["finaiInitializing"] == "true")
            markAsFinAiSpreadsheet(drive, id, locale, profile)
            sheetsLinkStore.clearFingerprints(SheetsLinkStore.getAccountPreferenceKey(account.id, account.email), id)
            if (reusable?.adoptedLegacyId == true) sheetsLinkStore.clearLegacySpreadsheetId()
            // A profile change appends fiscal columns; force appearance so their styles and the
            // filter range are applied in this same pass, not on a later force refresh.
            applyAppearanceSafely(account, id, sheets, drive, locale, profile,
                reset = refresh.resetAppearance, previousProfile = previousProfile)
            "https://docs.google.com/spreadsheets/d/$id/edit" to id
        }
    }

    internal suspend fun schemaVersion(account: DriveAccount, id: String): Int? = withContext(Dispatchers.IO) {
        val raw = SheetsWorkbookAccess.read(services(account).second, id).appProperties?.get(FINAI_SCHEMA_VERSION_PROPERTY)
        check(raw == null || raw.toIntOrNull() != null) { "SHEETS_UNKNOWN_SCHEMA" }
        raw?.toIntOrNull()
    }

    internal fun fiscalProfileValue(): String = fiscalProfile.fiscalProfile.value

    internal fun fiscalStateFingerprint(years: Set<Int>): String {
        val setup = fiscalProfile.fiscalSetup.value
        val manual = (years + setup.year + setup.history.keys).sorted().flatMap { year ->
            (1..4).map { quarter -> fiscalManualInputsStore.get(year, quarter).toString() }
        }
        val text = fiscalProfile.fiscalProfile.value + "|" + setup.toString() + "|" + manual.joinToString(",")
        return java.security.MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    internal suspend fun syncDocument(account: DriveAccount, id: String, invoices: List<Invoice>, incomes: List<Income>,
        products: List<Product>, deletion: SheetsDocumentKey? = null,
        summaryInvoices: List<Invoice> = invoices, summaryIncomes: List<Income> = incomes) =
        syncDocuments(account, id, invoices, incomes, products, setOfNotNull(deletion), summaryInvoices, summaryIncomes)

    internal suspend fun syncDocuments(account: DriveAccount, id: String, invoices: List<Invoice>, incomes: List<Income>,
        products: List<Product>, deletions: Set<SheetsDocumentKey> = emptySet(),
        summaryInvoices: List<Invoice> = invoices, summaryIncomes: List<Income> = incomes) = operationCoordinator.mutex.withLock {
        withContext(Dispatchers.IO) {
            check(premiumStatus.isPremium.value) { "PREMIUM_REQUIRED" }
            check(sheetsLinkStore.getSpreadsheetId(account) == id && getLastSignedInAccount()?.let {
                SheetsLinkStore.getAccountPreferenceKey(it.id, it.email) == SheetsLinkStore.getAccountPreferenceKey(account.id, account.email)
            } == true) { "WRONG_ACCOUNT" }
            // A worker may have queued before a recovery acquired this same mutex.
            check(!sheetsLinkStore.isRecoveryPaused(SheetsLinkStore.getAccountPreferenceKey(account.id, account.email), id)) {
                "SHEETS_RECOVERY_PAUSED"
            }
            val (sheets, drive) = services(account)
            val properties = SheetsWorkbookAccess.read(drive, id).appProperties.orEmpty()
            check(properties[FINAI_SCHEMA_VERSION_PROPERTY]?.toIntOrNull() == SheetsSchema.SCHEMA_VERSION) { "SHEETS_SCHEMA_REQUIRED" }
            verifyWriter(drive, id)
            val previousProfile = SheetsFiscalProfile.fromValue(properties[FINAI_FISCAL_PROFILE_PROPERTY])
            val profile = SheetsFiscalProfile.fromPreference(fiscalProfile.fiscalProfile.value)
                ?: previousProfile
            val locale = SheetsSchema.localeFromCode(properties[FINAI_SCHEMA_LOCALE_PROPERTY])
            SheetsWorkbookEngine(sheets, id, conversion(locale), profile, previousProfile,
                manualInputsFor = { year, quarter -> fiscalManualInputsStore.get(year, quarter) },
                setup = fiscalProfile.fiscalSetup.value) { verifyWriter(drive, id) }
                .write(invoices, incomes, products, deletions = deletions,
                    summaryInvoices = summaryInvoices, summaryIncomes = summaryIncomes)
            // A profile switch changes fiscal headers and hides/shows Trimestres. Persist it only
            // after the financial batch committed, then refresh filters and appearance in place.
            if (profile != previousProfile) {
                markAsFinAiSpreadsheet(drive, id, locale, profile)
                applyAppearanceSafely(account, id, sheets, drive, locale, profile,
                    reset = true, previousProfile = previousProfile)
            } else {
                applyAppearanceSafely(account, id, sheets, drive, locale, profile)
            }
        }
    }

    /** Independently retry appearance; a formatting failure never changes financial acknowledgements. */
    suspend fun ensureAppearance(account: DriveAccount, id: String, reset: Boolean = false) = operationCoordinator.mutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                val (sheets, drive) = services(account)
                val properties = SheetsWorkbookAccess.read(drive, id).appProperties.orEmpty()
                val version = properties[FINAI_SCHEMA_VERSION_PROPERTY]?.toIntOrNull()
                check(version == SheetsSchema.SCHEMA_VERSION) { "SHEETS_UNKNOWN_SCHEMA" }
                val locale = SheetsSchema.localeFromCode(properties[FINAI_SCHEMA_LOCALE_PROPERTY])
                val profile = SheetsFiscalProfile.fromValue(properties[FINAI_FISCAL_PROFILE_PROPERTY])
                applyAppearanceSafely(account, id, sheets, drive, locale, profile, reset)
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (failure: Exception) {
                _appearance.value = SheetsAppearanceState(SheetsLinkStore.getAccountPreferenceKey(account.id, account.email), id, error = sheetsFailureCode(failure))
            }
        }
    }

    private suspend fun applyAppearanceSafely(account: DriveAccount, id: String, sheets: Sheets, drive: Drive,
        locale: SheetsSchema.LocaleCode, profile: SheetsFiscalProfile = SheetsFiscalProfile.GENERIC, reset: Boolean = false,
        previousProfile: SheetsFiscalProfile? = null) {
        val key = SheetsLinkStore.getAccountPreferenceKey(account.id, account.email)
        _appearance.value = SheetsAppearanceState(key, id, applying = true)
        try {
            check(premiumStatus.isPremium.value) { "PREMIUM_REQUIRED" }
            suspend fun verifyDestination() {
                val current = getLastSignedInAccount()
                check(current != null && key == SheetsLinkStore.getAccountPreferenceKey(current.id, current.email) &&
                    sheetsLinkStore.getSpreadsheetId(account) == id) { "WRONG_ACCOUNT" }
                verifyWriter(drive, id)
            }
            verifyDestination()
            SheetsAppearanceUpdater(sheets, id, { source ->
                try { SheetsRecoverySnapshot.save(java.io.File(context.noBackupFilesDir, com.gastos.storage.LedgerSlot.file("sheets-recovery")), key, source) }
                catch (error: java.io.IOException) { throw IllegalStateException("SHEETS_BACKUP_UNVERIFIED", error) }
            }, { verifyDestination() }).apply(locale, reset, profile,
                preferFiscalAliases = profile == SheetsFiscalProfile.GENERIC && previousProfile == SheetsFiscalProfile.ES_AUTONOMO)
            _appearance.value = SheetsAppearanceState(key, id)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            _appearance.value = SheetsAppearanceState(key, id)
            throw cancelled
        } catch (failure: Exception) {
            _appearance.value = SheetsAppearanceState(key, id, error = sheetsFailureCode(failure))
        } catch (_: OutOfMemoryError) {
            _appearance.value = SheetsAppearanceState(key, id, error = "SHEETS_APPEARANCE_MEMORY")
        }
    }

    internal suspend fun remoteLedger(): RemoteLedger =
        RemoteLedger(checkNotNull(fiscalProfile.ledgerMode()) { "SHEETS_OTHER_SPACE" })

    private fun checkAccount(account: DriveAccount) {
        val active = getLastSignedInAccount()
        check(active != null && active.id == account.id && active.email.equals(account.email, ignoreCase = true)) { "WRONG_ACCOUNT" }
    }

    private suspend fun writableProperties(drive: Drive, id: String, linked: Boolean): Map<String, String> {
        val file = SheetsWorkbookAccess.read(drive, id)
        check(file.ownedByMe == true && file.capabilities?.canEdit == true) { "SHEETS_LINK_UNAVAILABLE" }
        val old = file.appProperties.orEmpty()
        if (sheetsLinkStore.auditOnly) check(file.shared == false) { "SHEETS_OTHER_SPACE" }
        remoteLedger().checkWorkbook(old, linked, sheetsLinkStore.auditOnly)
        old[FINAI_SCHEMA_VERSION_PROPERTY]?.let {
            val version = it.toIntOrNull() ?: error("SHEETS_UNKNOWN_SCHEMA")
            check(version in 0..SheetsSchema.SCHEMA_VERSION) { "SHEETS_NEWER_SCHEMA" }
        }
        return old
    }

    suspend fun takeOverWriter(account: DriveAccount, id: String) = operationCoordinator.mutex.withLock {
        withContext(Dispatchers.IO) {
            checkAccount(account)
            val stored = sheetsLinkStore.getSpreadsheetId(account)
            val target = id.ifBlank { sheetsLinkStore.pendingWriter(account).orEmpty() }
            check(target.isNotBlank() && (target == stored || stored.isBlank() &&
                target == sheetsLinkStore.pendingWriter(account))) { "SHEETS_LINK_UNAVAILABLE" }
            val (_, drive) = services(account)
            val old = writableProperties(drive, target, stored == target)
            check(old[FINAI_SCHEMA_VERSION_PROPERTY]?.toIntOrNull() == SheetsSchema.SCHEMA_VERSION) { "SHEETS_SCHEMA_REQUIRED" }
            checkAccount(account)
            drive.files().update(target, DriveFile().setAppProperties(old + mapOf(
                "finaiWriterId" to sheetsLinkStore.writerId(), "finaiSpace" to remoteLedger().tag))).execute()
            verifyWriter(drive, target, linked = false)
            checkAccount(account)
            sheetsLinkStore.setSpreadsheetId(account, target)
        }
    }

    private suspend fun verifyWriter(drive: Drive, id: String, allowClaim: Boolean = false,
                                     linked: Boolean = sheetsLinkStore.lastDestination()?.second == id) {
        val old = writableProperties(drive, id, linked)
        val writer = old["finaiWriterId"]
        check(writer == sheetsLinkStore.writerId() || writer == null && allowClaim) { "SHEETS_OTHER_DEVICE" }
        val role = remoteLedger().tag
        if (writer == null || old["finaiSpace"] != role) {
            drive.files().update(id, DriveFile().setAppProperties(old + mapOf(
                "finaiWriterId" to sheetsLinkStore.writerId(), "finaiSpace" to role))).execute()
            check(writableProperties(drive, id, false)["finaiWriterId"] == sheetsLinkStore.writerId()) { "SHEETS_OTHER_DEVICE" }
        }
    }

    private fun createVerifiedCopy(sheets: Sheets, account: DriveAccount, id: String) {
        val source = sheets.spreadsheets().get(id).setIncludeGridData(true).setFields(SheetsRecoverySnapshot.FIELDS).execute()
        try {
            SheetsRecoverySnapshot.save(java.io.File(context.noBackupFilesDir, com.gastos.storage.LedgerSlot.file("sheets-recovery")),
                SheetsLinkStore.getAccountPreferenceKey(account.id, account.email), source)
        } catch (error: java.io.IOException) { throw IllegalStateException("SHEETS_BACKUP_UNVERIFIED", error) }
    }

    suspend fun recoverySnapshots(): List<SheetsRecoveryInfo> = withContext(Dispatchers.IO) {
        val account = getLastSignedInAccount() ?: error("AUTH_REQUIRED")
        val book = sheetsLinkStore.getSpreadsheetId(account).takeIf(String::isNotBlank) ?: error("AUTH_OR_LINK_REQUIRED")
        SheetsRecoverySnapshot.list(java.io.File(context.noBackupFilesDir, com.gastos.storage.LedgerSlot.file("sheets-recovery")),
            SheetsLinkStore.getAccountPreferenceKey(account.id, account.email), book)
            .map { SheetsRecoveryInfo(it.name, it.lastModified()) }
    }

    suspend fun previewRecovery(snapshot: SheetsRecoveryInfo): SheetsRecoveryPreview = operationCoordinator.mutex.withLock {
        withContext(Dispatchers.IO) {
            val account = getLastSignedInAccount() ?: error("AUTH_REQUIRED")
            val key = SheetsLinkStore.getAccountPreferenceKey(account.id, account.email)
            val book = sheetsLinkStore.getSpreadsheetId(account).takeIf(String::isNotBlank) ?: error("AUTH_OR_LINK_REQUIRED")
            val (sheets, drive) = services(account)
            val locale = recoveryLocale(drive, book)
            val profile = recoveryProfile(drive, book)
            val file = SheetsRecoverySnapshot.list(java.io.File(context.noBackupFilesDir, com.gastos.storage.LedgerSlot.file("sheets-recovery")), key, book)
                .singleOrNull { it.name == snapshot.fileName } ?: error("SHEETS_RECOVERY_UNAVAILABLE")
            val current = runInterruptible { sheets.spreadsheets().get(book).setIncludeGridData(true).setFields(SheetsRecoverySnapshot.FIELDS).execute() }
            val saved = SheetsRecoverySnapshot.read(file)
            val plan = SheetsRecoveryPlan.buildResolvingProfile(saved, current, locale, profile)
            SheetsRecoveryPreview(key, book, snapshot, SheetsRecoveryPlan.signature(current), plan.restoredRows, plan.removedRows)
        }
    }

    suspend fun restoreRecovery(preview: SheetsRecoveryPreview) = operationCoordinator.mutex.withLock {
        withContext(Dispatchers.IO) {
            val account = getLastSignedInAccount() ?: error("AUTH_REQUIRED")
            val key = SheetsLinkStore.getAccountPreferenceKey(account.id, account.email)
            check(key == preview.accountKey && sheetsLinkStore.getSpreadsheetId(account) == preview.workbookId) { "WRONG_ACCOUNT" }
            val (sheets, drive) = services(account)
            val locale = recoveryLocale(drive, preview.workbookId)
            val profile = recoveryProfile(drive, preview.workbookId)
            val directory = java.io.File(context.noBackupFilesDir, com.gastos.storage.LedgerSlot.file("sheets-recovery"))
            val file = SheetsRecoverySnapshot.list(directory, key, preview.workbookId)
                .singleOrNull { it.name == preview.snapshot.fileName } ?: error("SHEETS_RECOVERY_UNAVAILABLE")
            val saved = SheetsRecoverySnapshot.read(file)
            val current = runInterruptible { sheets.spreadsheets().get(preview.workbookId).setIncludeGridData(true).setFields(SheetsRecoverySnapshot.FIELDS).execute() }
            check(SheetsRecoveryPlan.signature(current) == preview.currentSignature) { "SHEETS_RECOVERY_CHANGED" }
            val plan = SheetsRecoveryPlan.buildResolvingProfile(saved, current, locale, profile)
            SheetsRecoverySnapshot.save(directory, key, current, protectFileName = file.name)
            verifyWriter(drive, preview.workbookId)
            check(getLastSignedInAccount()?.let { SheetsLinkStore.getAccountPreferenceKey(it.id, it.email) } == key) { "WRONG_ACCOUNT" }
            // Persist the pause before the request. A lost response cannot trigger a background overwrite.
            sheetsLinkStore.setRecoveryPaused(key, preview.workbookId, true)
            sheetsLinkStore.clearFingerprints(key, preview.workbookId)
            val token = java.util.UUID.randomUUID().toString()
            val marker = com.google.api.services.sheets.v4.model.DeveloperMetadata().setMetadataKey("finaiRecoveryCommit")
                .setMetadataValue(token).setVisibility("DOCUMENT")
                .setLocation(com.google.api.services.sheets.v4.model.DeveloperMetadataLocation().setSpreadsheet(true))
            val mark = if (current.developerMetadata.orEmpty().any { it.metadataKey == "finaiRecoveryCommit" })
                Request().setUpdateDeveloperMetadata(com.google.api.services.sheets.v4.model.UpdateDeveloperMetadataRequest()
                    .setDataFilters(listOf(com.google.api.services.sheets.v4.model.DataFilter().setDeveloperMetadataLookup(
                        com.google.api.services.sheets.v4.model.DeveloperMetadataLookup().setMetadataKey("finaiRecoveryCommit"))))
                    .setDeveloperMetadata(marker).setFields("metadataValue"))
            else Request().setCreateDeveloperMetadata(com.google.api.services.sheets.v4.model.CreateDeveloperMetadataRequest().setDeveloperMetadata(marker))
            try { runInterruptible { sheets.spreadsheets().batchUpdate(preview.workbookId,
                BatchUpdateSpreadsheetRequest().setRequests(plan.requests + mark)).execute() } }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (failure: Exception) {
                val applied = try { runInterruptible { sheets.spreadsheets().get(preview.workbookId).setIncludeGridData(false).execute() }
                    .developerMetadata.orEmpty().any { it.metadataKey == "finaiRecoveryCommit" && it.metadataValue == token } }
                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) { false }
                if (!applied) throw failure
            }
        }
    }

    private fun recoveryProfile(drive: Drive, book: String): SheetsFiscalProfile =
        SheetsFiscalProfile.fromValue(SheetsWorkbookAccess.read(drive, book).appProperties.orEmpty()["finaiFiscalProfile"])

    private suspend fun recoveryLocale(drive: Drive, book: String): SheetsSchema.LocaleCode {
        check(premiumStatus.isPremium.value) { "PREMIUM_REQUIRED" }
        val properties = SheetsWorkbookAccess.read(drive, book).appProperties.orEmpty()
        check(properties[FINAI_SCHEMA_VERSION_PROPERTY]?.toIntOrNull() == SheetsSchema.SCHEMA_VERSION) { "SHEETS_RECOVERY_INCOMPATIBLE" }
        verifyWriter(drive, book)
        return SheetsSchema.localeFromCode(properties[FINAI_SCHEMA_LOCALE_PROPERTY])
    }

    private fun services(account: DriveAccount): Pair<Sheets, Drive> {
        val credential = GoogleAccountCredential.usingOAuth2(context, listOf(DriveScopes.DRIVE_FILE)).setSelectedAccount(account.account)
        val initializer = com.google.api.client.http.HttpRequestInitializer { request ->
            credential.initialize(request)
            request.connectTimeout = 15_000
            request.readTimeout = 60_000
            request.numberOfRetries = 0 // The durable outbox re-reads remote identities before retrying.
        }
        return Sheets.Builder(NetHttpTransport(), GsonFactory.getDefaultInstance(), initializer).setApplicationName("FinAI").build() to
            Drive.Builder(NetHttpTransport(), GsonFactory.getDefaultInstance(), initializer).setApplicationName("FinAI").build()
    }

    private fun conversion(locale: SheetsSchema.LocaleCode) = SheetsSchema.ConversionSnapshot(currencyPreference.defaultCurrency.value, locale, exchangeRateProvider)

    /** Unlinked legacy files are ambiguous across installs. Never adopt one by name alone. */
    private suspend fun findReusableSpreadsheet(drive: Drive, legacyId: String, email: String): SpreadsheetResolution? {
        check(!sheetsLinkStore.auditOnly) { "SHEETS_LINK_UNAVAILABLE" }
        if (legacyId.isNotBlank()) {
            val file = SheetsWorkbookAccess.read(drive, legacyId)
            check(file.ownedByMe == true) { "SHEETS_LINK_UNAVAILABLE" }
            return SpreadsheetResolution(legacyId, adoptedLegacyId = true)
        }
        val candidates = listSpreadsheets(drive,
            "appProperties has { key='$FINAI_SHEET_PROPERTY' and value='$FINAI_SHEET_PROPERTY_VALUE' }")
        return selectNewestOwnedSpreadsheetId(candidates, email)?.let { SpreadsheetResolution(it) }
    }

    private suspend fun listSpreadsheets(drive: Drive, extraQuery: String): List<DriveFile> {
        val ledger = remoteLedger()
        return runInterruptible {
            val files = mutableListOf<DriveFile>()
            var page: String? = null
            do {
                val result = drive.files().list()
                .setSpaces("drive")
                .setQ("mimeType='$SPREADSHEET_MIME_TYPE' and trashed=false and $extraQuery")
                .setOrderBy("createdTime desc")
                .setPageSize(100)
                .setPageToken(page)
                .setFields("nextPageToken,files(id,createdTime,owners(emailAddress),appProperties)")
                .execute()
                files += result.files.orEmpty().filter { it.appProperties?.get("finaiBackupOf") == null &&
                    ledger.matches(it.appProperties) }
                page = result.nextPageToken
            } while (page != null)
            files
        }
    }

    private suspend fun markAsFinAiSpreadsheet(drive: Drive, spreadsheetId: String, locale: SheetsSchema.LocaleCode = SheetsSchema.LocaleCode.ES,
        profile: SheetsFiscalProfile = SheetsFiscalProfile.GENERIC) {
        val ledger = remoteLedger()
        runInterruptible {
            drive.files().update(
                spreadsheetId,
                DriveFile().setAppProperties(
                    drive.files().get(spreadsheetId).setFields("appProperties").execute().appProperties.orEmpty() + mapOf(
                        FINAI_SHEET_PROPERTY to FINAI_SHEET_PROPERTY_VALUE,
                        "finaiSpace" to ledger.tag,
                        FINAI_SCHEMA_VERSION_PROPERTY to SheetsSchema.SCHEMA_VERSION.toString(),
                        FINAI_SCHEMA_LOCALE_PROPERTY to locale.code,
                        FINAI_FISCAL_PROFILE_PROPERTY to profile.appValue,
                        "finaiInitializing" to "false"
                    )
                )
            )
                .setFields("id")
                .execute()
        }
    }

    private data class SpreadsheetResolution(
        val id: String,
        val adoptedLegacyId: Boolean = false
    )

    private fun resolveSchemaLocale(): SheetsSchema.LocaleCode {
        val configuration = context.resources.configuration
        val language = configuration.locales[0]?.language
        return SheetsSchema.localeFromCode(language)
    }

    private fun resolveSpreadsheetLocale(drive: Drive, sheets: Sheets, spreadsheetId: String): SheetsSchema.LocaleCode? {
        val file = drive.files().get(spreadsheetId).setFields("appProperties").execute()
        val metadata = sheets.spreadsheets().get(spreadsheetId).setIncludeGridData(false).execute()
        return SheetsSchema.detectLocale(file.appProperties, metadata.sheets.map { it.properties.title }, emptyList())
    }

}

internal fun selectNewestSpreadsheetId(files: List<DriveFile>): String? = files
    .asSequence()
    .filter { !it.id.isNullOrBlank() }
    .maxByOrNull { it.createdTime?.value ?: Long.MIN_VALUE }
    ?.id

internal fun selectNewestOwnedSpreadsheetId(files: List<DriveFile>, ownerEmail: String): String? =
    selectNewestSpreadsheetId(
        files.filter { file ->
            file.owners.orEmpty().any { owner ->
                owner.emailAddress.equals(ownerEmail, ignoreCase = true)
            }
        }
    )
