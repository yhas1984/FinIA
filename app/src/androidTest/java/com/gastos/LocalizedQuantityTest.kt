package com.gastos

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gastos.common.R as CommonR
import com.gastos.feature.backup.R as BackupR
import com.gastos.feature.chatbot.R as ChatR
import com.gastos.feature.dashboard.R as DashboardR
import com.gastos.feature.settings.R as SettingsR
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalizedQuantityTest {
    @Test fun spanishQuantities() = checkQuantities(Locale.forLanguageTag("es-ES"), spanish = true)
    @Test fun englishQuantities() = checkQuantities(Locale.US, spanish = false)

    private fun checkQuantities(locale: Locale, spanish: Boolean) {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val configuration = Configuration(app.resources.configuration).apply { setLocale(locale) }
        val resources = app.createConfigurationContext(configuration).resources
        for (n in 0..2) {
            fun check(id: Int, es: String, en: String, vararg args: Any) {
                val text = resources.getQuantityString(id, n, *args)
                val word = (if (spanish) es else en).split('|')[if (n == 1) 0 else 1]
                assertTrue("$locale, $n, $word in $text", Regex("""\b$n $word\b""").containsMatchIn(text))
            }
            check(CommonR.plurals.movements_result_count, "movimiento|movimientos", "transaction|transactions", 0, n)
            check(BackupR.plurals.drive_backups_deleted, "copia|copias", "backup|backups", n)
            check(ChatR.plurals.chatbot_report_count_purchases, "compra|compras", "purchase|purchases", n)
            check(ChatR.plurals.chatbot_report_count_transactions, "transacción|transacciones", "transaction|transactions", n)
            check(ChatR.plurals.chatbot_report_income_count, "transacción|transacciones", "transaction|transactions", n)
            check(ChatR.plurals.chatbot_report_more_variants, "variante|variantes", "more variant|more variants", n)
            check(ChatR.plurals.chatbot_report_more_stores, "comercio|comercios", "more store|more stores", n)
            check(ChatR.plurals.chatbot_report_total_products, "producto|productos", "product|products", n, "EUR")
            check(ChatR.plurals.chatbot_item_count, "unidad|unidades", "unit|units", n.toString())
            check(ChatR.plurals.chatbot_ranking_line, "movimiento|movimientos", "transaction|transactions", 1, "A", "EUR", n)
            check(DashboardR.plurals.limit_partial, "movimiento|movimientos", "transaction|transactions", n)
            check(DashboardR.plurals.count_movements_format, "movimiento|movimientos", "transaction|transactions", n, "EUR")
            check(SettingsR.plurals.settings_exchange_rates_status, "moneda|monedas", "currency|currencies", n, "12/12")
        }
        val summary = resources.getString(BackupR.string.restore_summary_localized, 1, 0, 3, 2)
        assertEquals(
            if (spanish) "Facturas (1) · Productos (0) · Ingresos (3) · Imágenes (2)"
            else "Invoices (1) · Products (0) · Income entries (3) · Images (2)",
            summary
        )
    }
}
