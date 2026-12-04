package com.gastos.di

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gastos.local.database.AppDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Migration19To20Test {
    private lateinit var context: Context
    private val databaseName = "migration-19-20-test"
    private val schemaAsset = "com.gastos.local.database.AppDatabase/19.json"

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(databaseName)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(databaseName)
    }

    private fun createV19Database() {
        val testAssets = InstrumentationRegistry.getInstrumentation().context.assets
        val json = testAssets.open(schemaAsset).bufferedReader().use { it.readText() }
        val entities = JSONObject(json).getJSONObject("database").getJSONArray("entities")
        context.openOrCreateDatabase(databaseName, Context.MODE_PRIVATE, null).use { db ->
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) {
                    db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            db.execSQL("""
                INSERT INTO invoices (documentUuid, fecha, proveedor, tipo, moneda, total, ivaPercent, irpfPercent, paisCodigo, createdAt, updatedAt)
                VALUES ('migration-invoice', 1700000000000, 'Proveedor', 'GASTO', 'EUR', 121.0, 21.0, 0.0, 'ES', 1, 1)
            """.trimIndent())
            db.execSQL("""
                INSERT INTO incomes (documentUuid, fecha, concepto, monto, totalDevengado, totalNeto, moneda, ivaPercent, irpfPercent, createdAt, updatedAt)
                VALUES ('migration-income', 1700000000000, 'Cliente', 121.0, 0.0, 0.0, 'EUR', 21.0, 0.0, 1, 1)
            """.trimIndent())
            db.version = 19
        }
    }

    @Test
    fun migratesFiscalClassificationAsUnknown() = runBlocking {
        createV19Database()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, databaseName)
            .addMigrations(*MIGRACIONES_DE_APP)
            .build()
        try {
            val invoice = db.invoiceDao().getAllInvoices().first().single()
            assertEquals("UNKNOWN", invoice.activityScope)
            assertEquals("UNKNOWN", invoice.vatTreatment)
            assertEquals("UNKNOWN", invoice.withholdingState)
            assertEquals("UNKNOWN", invoice.vatDeductible)
            val income = db.incomeDao().getAllIncomes().first().single()
            assertEquals("UNKNOWN", income.activityScope)
            assertEquals("UNKNOWN", income.vatTreatment)
            assertEquals("UNKNOWN", income.withholdingState)
        } finally {
            db.close()
        }
    }
}
