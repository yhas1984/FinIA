package com.gastos.di

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gastos.MainActivity
import com.gastos.feature.backup.SheetsAuditSession
import com.gastos.domain.model.*
import com.gastos.feature.backup.DriveAccount
import com.gastos.feature.backup.BackupMode
import com.gastos.repository.BackupDataset
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import org.junit.Rule
import dagger.hilt.android.EntryPointAccessors
import com.google.api.client.googleapis.extensions.android.gms.auth.GoogleAccountCredential
import com.google.api.client.http.ByteArrayContent
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import com.google.api.services.drive.Drive
import com.google.api.services.drive.DriveScopes
import com.google.api.services.drive.model.File as DriveFile
import com.google.api.services.sheets.v4.Sheets
import com.google.api.services.sheets.v4.model.ValueRange
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt in on the OAuth-registered debug package. Never reads the app's linked workbook. */
@RunWith(AndroidJUnit4::class)
class IndependentSheetsAuditTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun session(): SheetsAuditSession {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveSheetsAudit") == "true")
        check(context.packageName == "com.gastos.ingresos.dev")
        return SheetsAuditSession(context)
    }

    @Test fun reuseExistingGrant(): Unit = runBlocking {
        val session = session()
        if (InstrumentationRegistry.getArguments().getString("existingOnly") == "true") {
            session.reuseWorkbookGrant()
        } else {
            check(session.begin(selectAccount = false) == null) { "Google requires interaction on the device" }
        }
        check(session.export.isSignedIn())
    }

    @Test fun authorize(): Unit = runBlocking {
        val session = session()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            session.begin(selectAccount = true)?.let { pending ->
                val reply = CompletableDeferred<Intent?>()
                scenario.onActivity { activity ->
                    val launcher = activity.activityResultRegistry.register(
                        "qa-independent-drive", ActivityResultContracts.StartIntentSenderForResult()
                    ) { result -> reply.complete(result.data.takeIf { result.resultCode == Activity.RESULT_OK }) }
                    launcher.launch(IntentSenderRequest.Builder(pending).build())
                }
                val data = withTimeout(300_000) { reply.await() }
                session.finish(checkNotNull(data) { "Google authorization cancelled" })
            }
        }
        check(session.export.isSignedIn())
    }
    private fun credential(account: DriveAccount, scope: String) =
        GoogleAccountCredential.usingOAuth2(context, listOf(scope)).setSelectedAccount(account.account)

    private fun drive(account: DriveAccount, scope: String) = Drive.Builder(
        NetHttpTransport(), GsonFactory.getDefaultInstance(), credential(account, scope)
    ).setApplicationName("FinAI QA").build()

    @Test fun driveRoundTrip(): Unit = runBlocking(Dispatchers.IO) {
        val session = session()
        val account = checkNotNull(session.export.getLastSignedInAccount())
        val drive = drive(account, DriveScopes.DRIVE_APPDATA)
        val marker = UUID.randomUUID().toString()
        val app = EntryPointAccessors.fromApplication(context, LiveAccountTestEntryPoint::class.java)
        val archive = session.archive(app.images(), app.outbox(), app.cache())
        val password = UUID.randomUUID().toString().toCharArray()
        try { archive.configurePassword(password) } finally { password.fill(' ') }
        val buffer = ByteArrayOutputStream()
        val preview = archive.createArchive(buffer, BackupMode.DATA_ONLY)
        check(preview.invoiceCount == 1 && preview.incomeCount == 1 && preview.imageCount == 0)
        val content = buffer.toByteArray()
        val id = drive.files().generateIds().setCount(1).setSpace("appDataFolder").execute().ids.single()
        val meta = DriveFile().setId(id).setName("qa-$marker.finai").setParents(listOf("appDataFolder"))
            .setAppProperties(mapOf("finaiAudit" to marker, "finaiBackup" to "qa-$marker"))
        check(drive.files().create(meta, ByteArrayContent("application/octet-stream", content))
            .setFields("id").execute().id == id)
        try {
            val downloaded = session.download(archive, id, marker)
            try {
                check(downloaded.readBytes().contentEquals(content))
                check(downloaded.inputStream().use(archive::inspect) == preview)
            } finally { downloaded.delete() }
        } finally {
            val own = drive.files().get(id).setFields("appProperties,name").execute()
            check(own.appProperties["finaiAudit"] == marker && own.name == meta.name)
            drive.files().delete(id).execute()
            val remaining = drive.files().list().setSpaces("appDataFolder")
                .setQ("appProperties has { key='finaiAudit' and value='$marker' }").setFields("files(id)").execute()
            check(remaining.files.isEmpty())
        }
    }

    @Test fun workbook(): Unit = runBlocking(Dispatchers.IO) {
        val session = session()
        val account = checkNotNull(session.export.getLastSignedInAccount())
        val drive = drive(account, DriveScopes.DRIVE_FILE)
        val sheets = Sheets.Builder(NetHttpTransport(), GsonFactory.getDefaultInstance(),
            credential(account, DriveScopes.DRIVE_FILE)).setApplicationName("FinAI QA").build()
        val id = ownBook(drive, session, account)
        val output = java.io.File(context.filesDir, "qa_independent").apply { mkdirs() }
        java.io.File(output, "workbook-url.txt").writeText("https://docs.google.com/spreadsheets/d/$id/edit")
        val data = auditDataset()
        val expense = data.invoices.single()
        val product = data.products.single()
        val income = data.incomes.single()
        val tax = expense.taxes.single()
        repeat(2) { pass ->
            check(ownBook(drive, session, account) == id)
            val result = session.export.exportToSheets(account, listOf(expense), listOf(income),
                listOf(product), existingSpreadsheetId = id)
            check(result.second == id)
            check(session.export.appearance.value.error == null) { "Appearance pass failed" }
            if (pass == 0) {
                sheets.spreadsheets().values().update(id, "'Análisis personal'!B5",
                    ValueRange().setValues(listOf(listOf<Any>("=1+2")))).setValueInputOption("USER_ENTERED").execute()
            }
            verifyWorkbook(sheets, id, data)
        }
        check(ownBook(drive, session, account) == id)
        val snapshot = session.export.recoverySnapshots().first()
        val increased = income.copy(monto = 363.0, totalDevengado = 363.0, totalNeto = 363.0,
            taxes = listOf(tax.copy(base = 300.0, amount = 63.0)))
        val partial = expense.copy(vatDeductiblePct = 50, irpfDeductiblePct = 0)
        tapSync(session, account, id, BackupDataset(listOf(partial), listOf(product), listOf(increased),
            emptyList(), emptyList()))
        verifyWorkbook(sheets, id, data, income = 363.0, vat = 63.0, partial = true)
        val preview = session.export.previewRecovery(snapshot)
        check(preview.workbookId == id && preview.restoredRows >= 5)
        check(ownBook(drive, session, account) == id)
        session.export.restoreRecovery(preview)
        session.resumeAfterRecovery(account, id)
        verifyWorkbook(sheets, id, data)
        check(ownBook(drive, session, account) == id)
    }

    private suspend fun tapSync(session: SheetsAuditSession, account: DriveAccount, id: String,
        data: BackupDataset) = coroutineScope {
        val busy = mutableStateOf(false)
        val remaining = CompletableDeferred<Int>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme {
                        session.SyncButton(busy.value) {
                            busy.value = true
                            launch(Dispatchers.IO) {
                                try {
                                    remaining.complete(session.syncFromButton(account, id, data))
                                } catch (e: Exception) {
                                    remaining.completeExceptionally(e)
                                }
                            }
                        }
                    }
                }
            }
            compose.onNodeWithText(context.getString(com.gastos.feature.backup.R.string.sync_changes)).performClick()
            compose.onNodeWithText(context.getString(com.gastos.feature.backup.R.string.sheets_syncing_changes)).assertIsNotEnabled()
            check(withTimeout(120_000) { remaining.await() } == 0)
        }
    }

    private fun verifyWorkbook(sheets: Sheets, id: String, dataSet: BackupDataset, income: Double = 242.0, vat: Double = 42.0, partial: Boolean = false) {
        val expected = setOf("Facturas Recibidas", "Ingresos", "Productos", "Impuestos",
            "Trimestres", "Notas", "Resumen", "Análisis personal")
        val tabs = sheets.spreadsheets().get(id).setIncludeGridData(true)
            .setFields("sheets(properties(title,sheetId,gridProperties),basicFilter,charts(chartId),data(rowData(values(userEnteredValue,effectiveValue))))")
            .execute().sheets
        check(tabs.size == expected.size && tabs.map { it.properties.title }.toSet() == expected)
        val rows = tabs.associate { tab ->
            val title = tab.properties.title
            val data = tab.data.single().rowData.orEmpty()
            data.forEachIndexed { r, row ->
                row.getValues().orEmpty().forEachIndexed { c, cell ->
                    check(cell.effectiveValue?.errorValue == null) { "$title R${r + 1}C${c + 1} formula error" }
                }
            }
            if (title == "Resumen") check(tab.charts.orEmpty().size == 1) { "Unexpected chart count" }
            if (title != "Análisis personal" && title != "Resumen") {
                val filter = checkNotNull(tab.basicFilter?.range) { "$title missing filter" }
                check((filter.sheetId ?: 0) == tab.properties.sheetId) { "$title filter" }
                check((tab.properties.gridProperties.frozenRowCount ?: 0) > 0) { "$title header" }
                check(filter.endColumnIndex == data.first().getValues().size) { "$title filter width" }
            }
            if (title in setOf("Facturas Recibidas", "Ingresos", "Productos", "Impuestos")) {
                val occupied = data.count { row -> row.getValues().orEmpty().any { it.userEnteredValue != null } }
                check(occupied == if (title == "Impuestos") 3 else 2) { "$title unexpected rows: $occupied" }
            }
            title to data
        }
        // Sync preserves physical row positions. A deletion can leave empty rows before a live document.
        fun documentRow(title: String, uuid: String, header: String = "UUID"): Int {
            val sheet = rows.getValue(title)
            val column = sheet.first().getValues().indexOfFirst { it.effectiveValue?.stringValue == header }
            check(column >= 0) { "$title missing $header" }
            val matches = sheet.indices.filter { index ->
                index > 0 && sheet[index].getValues()?.getOrNull(column)?.effectiveValue?.stringValue == uuid
            }
            check(matches.size == 1) { "$title expected one matching $header, found ${matches.size}" }
            return matches.single() + 1
        }
        val expenseId = dataSet.invoices.single().documentUuid
        val incomeId = dataSet.incomes.single().documentUuid
        val expenseRow = documentRow("Facturas Recibidas", expenseId)
        val incomeRow = documentRow("Ingresos", incomeId)
        fun number(title: String, row: Int, column: Int, expectedValue: Double) {
            val value = rows.getValue(title).getOrNull(row - 1)?.getValues()?.getOrNull(column - 1)?.effectiveValue?.numberValue
            check(value != null && kotlin.math.abs(value - expectedValue) < 0.001) { "$title R${row}C$column" }
        }
        val deductible = if (partial) 10.5 else 21.0
        val expense = if (partial) 0.0 else 100.0
        val madrid = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Europe/Madrid"))
        val quarter = madrid.get(java.util.Calendar.MONTH) / 3 + 1
        val profit = (income - vat - expense) * if (quarter == 4) 0.90 else 0.95
        number("Facturas Recibidas", expenseRow, 11, 121.0)
        number("Facturas Recibidas", expenseRow, 34, quarter.toDouble())
        number("Facturas Recibidas", expenseRow, 36, if (partial) 50.0 else 100.0)
        number("Facturas Recibidas", expenseRow, 37, if (partial) 0.0 else 100.0)
        number("Facturas Recibidas", expenseRow, 38, deductible)
        number("Facturas Recibidas", expenseRow, 39, expense)
        number("Ingresos", incomeRow, 29, income - vat)
        number("Ingresos", incomeRow, 31, vat)
        number("Ingresos", incomeRow, 36, income - vat)
        val issued = rows.getValue("Ingresos")[incomeRow - 1].getValues()
        check(issued[32].effectiveValue.stringValue == "QA-CLIENTE")
        check(issued[33].effectiveValue.stringValue == "QA-V-2")
        check(issued[34].effectiveValue.stringValue == "Actividad")
        check(rows.getValue("Notas").flatMap { it.getValues().orEmpty() }
            .none { it.effectiveValue?.stringValue?.contains("pendiente de convalidación") == true })
        number("Ingresos", incomeRow, 3, income)
        number("Productos", documentRow("Productos", expenseId, "Document UUID"), 6, 121.0)
        number("Impuestos", documentRow("Impuestos", expenseId, "Documento UUID"), 8, 21.0)
        number("Impuestos", documentRow("Impuestos", incomeId, "Documento UUID"), 8, vat)
        listOf(121.0, income, income - 121.0, 0.0).forEachIndexed { i, amount ->
            number("Resumen", i + 4, 2, amount)
            check(rows.getValue("Resumen")[i + 3].getValues()[1].userEnteredValue.formulaValue != null)
        }
        number("Análisis personal", 5, 2, 3.0)
        check(rows.getValue("Análisis personal")[4].getValues()[1].userEnteredValue.formulaValue == "=1+2")
        val labels = rows.getValue("Notas").mapNotNull { it.getValues()?.firstOrNull()?.effectiveValue?.stringValue }
        check(labels.containsAll(listOf("Supuestos", "Periodo", "303", "130", "Aviso")))
        for ((key, amount) in listOf("IVA devengado (27)" to vat, "IVA deducible (45)" to deductible,
            "Resultado final (71)" to vat - deductible, "01 Ingresos de actividad" to income - vat,
            "03 Rendimiento neto" to profit, "19 Resultado final" to profit * 0.2)) {
            val index = rows.getValue("Trimestres").indexOfFirst {
                it.getValues()?.getOrNull(1)?.effectiveValue?.stringValue == key
            }
            check(index >= 0) { "Trimestres: $key" }
            number("Trimestres", index + 1, 3, amount)
        }
    }
}

/** The sole destination is selected by a private random nonce, never by file name or recency. */
internal fun ownBook(drive: Drive, session: SheetsAuditSession, account: DriveAccount): String {
    val marker = UUID.fromString(session.links.writerId()).toString()
    val name = "FinAI QA · " + marker.take(8)
    val mime = "application/vnd.google-apps.spreadsheet"
    val query = "trashed=false and mimeType='$mime' and appProperties has { key='finaiAudit' and value='$marker' }"
    val listed = drive.files().list().setSpaces("drive").setQ(query).setFields("nextPageToken,files(id)").execute()
    check(listed.nextPageToken == null && listed.files.size <= 1)
    val linked = session.links.getSpreadsheetId(account).takeIf { it.isNotBlank() }
    if (InstrumentationRegistry.getArguments().getString("existingOnly") == "true") {
        check(linked != null && listed.files.singleOrNull()?.id == linked) { "Expected the existing private QA book" }
    }
    val id = linked ?: listed.files.singleOrNull()?.id ?: run {
        check(session.links.pendingCreation(account) == null) { "Previous creation outcome unknown" }
        session.links.recordCreation(account, marker)
        // Exclude the workbook from automatic discovery even in older versions of the app.
        val metadata = DriveFile().setName(name).setMimeType(mime).setAppProperties(mapOf(
            "finaiAudit" to marker, "finaiBackupOf" to "qa-$marker",
            "finaiInitializing" to "true", "finaiSchemaLocale" to "es"
        ))
        checkNotNull(drive.files().create(metadata).setFields("id").execute().id)
    }
    check(listed.files.all { it.id == id })
    val file = drive.files().get(id)
        .setFields("name,mimeType,trashed,ownedByMe,shared,appProperties,capabilities(canEdit)").execute()
    check(file.ownedByMe == true && file.shared == false && file.capabilities.canEdit == true)
    check(file.name == name && file.mimeType == mime && file.trashed == false)
    check(file.appProperties["finaiAudit"] == marker && file.appProperties["finaiBackupOf"] == "qa-$marker")
    session.links.setSpreadsheetId(account, id)
    return id
}

internal fun auditDataset(): BackupDataset {
    val now = System.currentTimeMillis()
    val tax = DocumentTax("IVA", 21.0, 100.0, 21.0, TaxTreatment.TAXABLE)
    val expense = Invoice(id = 1, fecha = now, proveedor = "Proveedor QA", documentUuid = "be9549f9-d60b-49b0-80d6-ff50632d97ba",
        tipo = InvoiceType.GASTO, total = 121.0, baseImponible = 100.0, cuotaIva = 21.0,
        numeroFactura = "QA-1", taxes = listOf(tax), activityScope = FiscalActivity.BUSINESS,
        vatTreatment = TaxTreatment.TAXABLE, documentKind = InvoiceDocumentKind.COMPLETA,
        vatDeductible = VatDeductible.YES, withholdingState = WithholdingState.KNOWN)
    val product = Product(id = 1, invoiceId = 1, descripcion = "Material QA", precioUnitario = 121.0)
    val income = Income(id = 2, fecha = now, concepto = "Servicio QA", documentUuid = "fe0b0bac-3ea0-48f1-a37a-e5990610d242",
        monto = 242.0, totalDevengado = 242.0, totalNeto = 242.0, ivaPercent = 21.0,
        activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
        evidence = DocumentEvidence(ScannedDocument(kind = "factura_emitida", number = "QA-V-2", recipientTaxId = "QA-CLIENTE")),
        withholdingState = WithholdingState.KNOWN, taxes = listOf(tax.copy(base = 200.0, amount = 42.0)))

    return BackupDataset(listOf(expense), listOf(product), listOf(income), emptyList(), emptyList())
}
