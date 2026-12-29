package com.gastos.di

import androidx.test.platform.app.InstrumentationRegistry
import com.gastos.domain.model.UserProfileMode
import com.gastos.feature.backup.SheetsAuditSession
import com.gastos.repository.BackupDataset
import com.gastos.repository.RestorableSettings
import com.google.api.client.googleapis.extensions.android.gms.auth.GoogleAccountCredential
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import com.google.api.services.drive.DriveScopes
import com.google.api.services.drive.model.File as DriveFile
import com.google.api.services.sheets.v4.Sheets
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Two private working copies of the independent workbook. Never select a production link. */
class LiveSpaceIsolationTest : OptionalDeviceTest() {
    @Test fun personalAndBusinessRoundTrip(): Unit = runBlocking(Dispatchers.IO) {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("liveSpaceCopies") == "true" && args.getString("existingOnly") == "true" &&
            args.getString("liveSheetsAudit") == "true")
        testApp(InstrumentationRegistry.getInstrumentation().targetContext)
        val source = checkNotNull(isolated)
        val before = source.snapshots().snapshot()
        val version = source.driveApi.files().get(source.book).setFields("version").execute().version
        withBook(source, UserProfileMode.PARTICULAR) { personal ->
            withBook(source, UserProfileMode.NEGOCIO) { business ->
                check(personal.book != business.book)
                val p = prepare(personal, false)
                val b = prepare(business, true)
                verifySheet(personal, p)
                verifySheet(business, b)
                checkCloud(personal, business, p, false)
                checkCloud(business, personal, b, true)
                check(personal.snapshots().snapshot() == p && business.snapshots().snapshot() == b)
                verifySheet(personal, p)
                verifySheet(business, b)
            }
        }
        source.verifyDestination()
        check(source.driveApi.files().get(source.book).setFields("version").execute().version == version)
        check(source.snapshots().snapshot() == before)
    }

    private suspend fun withBook(source: IndependentLedger, role: UserProfileMode, run: suspend (IndependentLedger) -> Unit) {
        source.verifyDestination()
        source.session.withCopySession(role) { child ->
            val api = source.driveApi
            val marker = UUID.fromString(child.links.writerId()).toString()
            val name = "FinAI QA · " + marker.take(8)
            val properties = api.files().get(source.book).setFields("appProperties").execute().appProperties +
                mapOf("finaiAudit" to marker, "finaiBackupOf" to "qa-$marker", "finaiWriterId" to marker,
                    "finaiSpace" to role.name, "finaiSpaceTest" to marker)
            val id = api.files().copy(source.book, DriveFile().setName(name).setAppProperties(properties))
                .setFields("id").execute().id
            check(!id.isNullOrBlank() && id != source.book)
            fun verifyCopy() {
                val file = api.files().get(id).setFields("name,appProperties,shared,ownedByMe").execute()
                check(file.name == name && file.shared == false && file.ownedByMe == true)
                check(file.appProperties["finaiSpaceTest"] == marker && file.appProperties["finaiAudit"] == marker)
            }
            try {
                verifyCopy()
                child.links.setSpreadsheetId(source.account, id)
                IndependentLedger(child).use { ledger ->
                    ledger.verifyDestination()
                    try { run(ledger) } finally { ledger.cleanJourney(emptySet()) }
                }
            } finally {
                verifyCopy()
                api.files().delete(id).execute()
            }
        }
    }

    private suspend fun prepare(app: IndependentLedger, business: Boolean): BackupDataset {
        val role = if (business) UserProfileMode.NEGOCIO else UserProfileMode.PARTICULAR
        val currency = if (business) "USD" else "VES"
        val budget = if (business) 130.0 else 425.0
        app.settings().restoreSettings(RestorableSettings(defaultCountry = "VE", defaultCountryChosen = true,
            defaultCurrency = currency, ledgerRole = role.name, businessName = if (business) "Café Caracas" else null,
            monthlyBudget = budget, budgetsByCurrency = mapOf(currency to budget)))
        app.snapshots().replaceAll(spaceDataset(business))
        val data = app.snapshots().snapshot()
        checkSpaceDataset(data, business)
        app.export()
        verifySheet(app, data)
        // The second export takes a real recovery snapshot of the first set of rows.
        val changed = data.copy(invoices = listOf(data.invoices.single().copy(proveedor = "QA changed")))
        app.snapshots().replaceAll(changed)
        app.export()
        verifySheet(app, changed)
        val service = app.sheets()
        val preview = service.previewRecovery(service.recoverySnapshots().first())
        check(preview.workbookId == app.book && preview.restoredRows >= 3)
        service.restoreRecovery(preview)
        app.session.resumeAfterRecovery(app.account, app.book)
        verifySheet(app, data)
        app.snapshots().replaceAll(data)
        return data
    }

    private fun verifySheet(app: IndependentLedger, expected: BackupDataset) {
        val credential = GoogleAccountCredential.usingOAuth2(app.context, listOf(DriveScopes.DRIVE_FILE))
            .setSelectedAccount(app.account.account)
        val sheets = Sheets.Builder(NetHttpTransport(), GsonFactory.getDefaultInstance(), credential)
            .setApplicationName("FinAI QA").build()
        val ranges = listOf("Facturas Recibidas", "Ingresos", "Productos").map { "'$it'!A:Z" }
        val tables = sheets.spreadsheets().values().batchGet(app.book).setRanges(ranges)
            .setValueRenderOption("UNFORMATTED_VALUE").execute().valueRanges
        fun row(index: Int, uuid: String, key: String = "UUID"): List<Any> {
            val rows = tables[index].getValues()
            val col = rows.first().indexOf(key)
            check(col >= 0)
            return rows.drop(1).single { !it.getOrNull(col)?.toString().isNullOrBlank() }
                .also { check(it[col] == uuid) }
        }
        val expense = expected.invoices.single()
        val income = expected.incomes.single()
        val item = expected.products.single()
        val receipt = row(0, expense.documentUuid)
        check(receipt[4] == expense.proveedor && (receipt[10] as Number).toDouble() == expense.total && receipt[11] == expense.moneda)
        check((row(1, income.documentUuid)[2] as Number).toDouble() == income.monto)
        val product = row(2, "${expense.documentUuid}:product:${item.id}", "Product UUID")
        check(product[0] == item.descripcion && product[7] == expense.documentUuid && product[12] == expense.moneda)
    }

    private suspend fun checkCloud(app: IndependentLedger, other: IndependentLedger, data: BackupDataset, business: Boolean) {
        val cloud = app.session.isolatedCloud(app.archive, app.cloudNamespace)
        val otherCloud = other.session.isolatedCloud(other.archive, other.cloudNamespace)
        val otherData = other.snapshots().snapshot()
        val otherSettings = other.settings().snapshotSettings()
        val settings = app.settings().snapshotSettings()
        val password = UUID.randomUUID().toString().toCharArray()
        try {
            app.archive.configurePassword(password.copyOf())
            val file = cloud.createBackup()
            check(cloud.listBackups().single().fileId == file.fileId)
            check(otherCloud.listBackups().none { it.fileId == file.fileId })
            val denied = runCatching { otherCloud.downloadBackup(file.fileId) }.exceptionOrNull()
            check(denied is IllegalStateException && denied.message == "SHEETS_OTHER_SPACE")
            val local = cloud.downloadBackup(file.fileId)
            try {
                // Even with the correct password the wrong ledger cannot import the file.
                val rejected = runCatching {
                    local.inputStream().use { other.archive.restore(it, password.copyOf()) }
                }.exceptionOrNull()
                check(rejected is IllegalArgumentException && rejected.message in listOf(
                    "Abre el espacio de origen para restaurar esta copia.", "Open the original space to restore this backup."))
                app.snapshots().replaceAll(BackupDataset(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()))
                app.settings().restoreSettings(settings.copy(businessName = null, monthlyBudget = null, budgetsByCurrency = emptyMap()))
                local.inputStream().use { app.archive.restore(it, password.copyOf()) }
                checkSpaceDataset(app.snapshots().snapshot(), business)
                check(app.snapshots().snapshot() == data && app.settings().snapshotSettings() == settings)
            } finally { local.delete() }
        } finally { password.fill(' ') }
        check(other.snapshots().snapshot() == otherData && other.settings().snapshotSettings() == otherSettings)

        // Simulate a stale cross-link only on this private copy. The exporter must fail before writing.
        app.session.links.setSpreadsheetId(app.account, other.book)
        try {
            val result = runCatching {
                app.sheets().exportToSheets(app.account, data.invoices, data.incomes, data.products, other.book)
            }
            check(result.exceptionOrNull()?.message == "SHEETS_OTHER_SPACE")
        } finally { app.session.links.setSpreadsheetId(app.account, app.book) }
        app.verifyDestination()
        other.verifyDestination()
    }
}
