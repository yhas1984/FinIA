@file:Suppress("DEPRECATION")
package com.gastos.di

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import com.gastos.R
import com.gastos.feature.backup.SheetsAuditSession
import com.gastos.repository.BackupDataset
import com.gastos.storage.LedgerSlot
import com.gastos.widget.QuickScanWidget4x1Provider
import com.gastos.widget.QuickScanWidgetProvider
import com.google.api.client.googleapis.extensions.android.gms.auth.GoogleAccountCredential
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import com.google.api.services.drive.Drive
import com.google.api.services.drive.DriveScopes
import com.google.api.services.sheets.v4.Sheets
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import org.junit.Test

/** Separate opt-in audit for the Dev package. No remote writes or account selection. */
class ReadOnlyAudit {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private fun report(value: String) {
        instrumentation.sendStatus(2, Bundle().apply { putString("audit",value) })
    }

    @Test fun sheets() {
        check(context.packageName == "com.gastos.ingresos.dev")
        check(LedgerSlot.current == LedgerSlot.ORIGINAL)
        val session = SheetsAuditSession(context)
        val account = checkNotNull(session.export.getLastSignedInAccount())
        val prefs = session.context.getSharedPreferences("finai_sheets_sync", Context.MODE_PRIVATE)
        val token = UUID.fromString(checkNotNull(prefs.getString("writer_installation_id", null))).toString()
        val key = "spreadsheet_id_account_" + account.id
        val id = checkNotNull(prefs.getString(key, null))
        check(id.isNotBlank() && session.links.lastDestination() == (key to id))
        val credential = GoogleAccountCredential.usingOAuth2(context, listOf(DriveScopes.DRIVE_FILE))
            .setSelectedAccount(account.account)
        val drive = Drive.Builder(NetHttpTransport(), GsonFactory.getDefaultInstance(), credential)
            .setApplicationName("FinAI QA").build()
        val mime = "application/vnd.google-apps.spreadsheet"
        val query = "trashed=false and mimeType='$mime' and appProperties has { key='finaiAudit' and value='$token' }"
        val listed = drive.files().list().setSpaces("drive").setQ(query).setFields("nextPageToken,files(id)").execute()
        check(listed.nextPageToken == null && listed.files.single().id == id)
        val metadata = drive.files().get(id)
            .setFields("name,mimeType,trashed,ownedByMe,shared,appProperties,capabilities(canEdit)").execute()
        check(metadata.name == "FinAI QA · " + token.take(8) && metadata.mimeType == mime)
        check(metadata.shared == false && metadata.ownedByMe == true && metadata.trashed == false)
        check(metadata.appProperties["finaiAudit"] == token && metadata.appProperties["finaiBackupOf"] == "qa-$token")
        report("private=true owner=true unique=true editable=" + metadata.capabilities.canEdit)
        val api = Sheets.Builder(NetHttpTransport(), GsonFactory.getDefaultInstance(), credential)
            .setApplicationName("FinAI QA").build()
        verifyWorkbook(api, id, auditDataset())
    }

    @Test fun widgets() {
        check(context.packageName == "com.gastos.ingresos.dev")
        instrumentation.runOnMainSync {
            val manager = AppWidgetManager.getInstance(context)
            val providers = manager.installedProviders.filter { it.provider.packageName == context.packageName }
            report("providers=" + providers.size + " pinSupported=" + manager.isRequestPinAppWidgetSupported)
            val density = context.resources.displayMetrics.density
            val labels = listOf(R.id.widget_label_camera, R.id.widget_label_document)
            val actions = listOf(R.id.widget_action_camera, R.id.widget_action_document)
            for ((width, height) in listOf(110 to 40, 110 to 56, 160 to 56, 176 to 72, 250 to 40, 360 to 56)) {
                val provider = if (width < 200) QuickScanWidgetProvider() else QuickScanWidget4x1Provider()
                val options = Bundle().apply {
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,width)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,height)
                }
                for (language in listOf("es","en")) {
                    val config = Configuration(context.resources.configuration)
                    config.setLocale(Locale.forLanguageTag(language))
                    val host = context.createConfigurationContext(config)
                    val views = provider.buildRemoteViews(host,options)
                    val root = views.apply(host,FrameLayout(host))
                    fun exact(dp: Int) = View.MeasureSpec.makeMeasureSpec((dp * density).roundToInt(),View.MeasureSpec.EXACTLY)
                    root.measure(exact(width),exact(height))
                    root.layout(0,0,root.measuredWidth,root.measuredHeight)
                    val details = labels.mapIndexed { i,id ->
                        val label = root.findViewById<TextView>(id)
                        val action = root.findViewById<View>(actions[i])
                        val layout = checkNotNull(label.layout)
                        val h = label.height - label.compoundPaddingTop - label.compoundPaddingBottom
                        val clipped = layout.height > h || (0 until layout.lineCount).any {
                            layout.getEllipsisCount(it) > 0 || layout.getLineWidth(it) > label.width + 0.5f
                        }
                        check(action.hasOnClickListeners() && !action.contentDescription.isNullOrBlank())
                        "${label.text}/${(label.textSize / density * 10).roundToInt()/10.0}dp/clip=$clipped/tap=${(action.width/density).roundToInt()}x${(action.height/density).roundToInt()}"
                    }
                    check(details.none { "clip=true" in it })
                    report("${width}x$height app=$language " + details.joinToString(" "))
                }
            }
        }
    }

    // Frozen assertions from IndependentSheetsAuditTest.verifyWorkbook for the QA baseline.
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
            val cells = data.flatMap { it.getValues().orEmpty() }
            val formulas = cells.count { it.userEnteredValue?.formulaValue != null }
            val errors = cells.count { it.effectiveValue?.errorValue != null }
            val occupied = data.count { row -> row.getValues().orEmpty().any { it.userEnteredValue != null } }
            report("$title rows=$occupied formulas=$formulas errors=$errors filter=${tab.basicFilter != null} frozen=${tab.properties.gridProperties.frozenRowCount ?: 0} charts=${tab.charts.orEmpty().size}")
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
