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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Migration20To21Test {
    private lateinit var context: Context
    private val databaseName = "migration-20-21-test"
    private val schemaAsset = "com.gastos.local.database.AppDatabase/20.json"

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(databaseName)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(databaseName)
    }

    private fun createV20Database() {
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
                VALUES ('migration-20-invoice', 1700000000000, 'Proveedor', 'GASTO', 'EUR', 121.0, 21.0, 0.0, 'ES', 1, 1)
            """.trimIndent())
            db.execSQL("""
                INSERT INTO invoices (documentUuid, fecha, proveedor, tipo, categoria, subcategoria, moneda, total, ivaPercent, irpfPercent, paisCodigo, createdAt, updatedAt)
                VALUES ('migration-20-vehicle', 1700000000000, 'Gasolinera', 'GASTO', 'Transporte', 'Combustible', 'EUR', 60.5, 21.0, 0.0, 'ES', 1, 1)
            """.trimIndent())
            db.execSQL("""
                INSERT INTO incomes (documentUuid, fecha, concepto, monto, totalDevengado, totalNeto, moneda, ivaPercent, irpfPercent, createdAt, updatedAt)
                VALUES ('migration-20-income', 1700000000000, 'Cliente', 121.0, 0.0, 0.0, 'EUR', 21.0, 15.0, 1, 1)
            """.trimIndent())
            db.execSQL("""
                INSERT INTO incomes (documentUuid, fecha, concepto, monto, totalDevengado, totalNeto, moneda, ivaPercent, irpfPercent, evidenceJson, createdAt, updatedAt)
                VALUES ('migration-20-income-with-base', 1700000000000, 'Cliente con base', 121.0, 0.0, 0.0, 'EUR', 21.0, 15.0, '{"document":{"taxBase":100.0}}', 1, 1)
            """.trimIndent())
            db.version = 20
        }
    }

    @Test
    fun migratesDocumentKindPercentagesAndBaseReview() = runBlocking {
        createV20Database()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, databaseName)
            .addMigrations(*MIGRACIONES_DE_APP)
            .build()
        try {
            val invoices = db.invoiceDao().getAllInvoices().first()
            val invoice = invoices.single { it.documentUuid == "migration-20-invoice" }
            assertEquals("UNKNOWN", invoice.documentKind)
            assertEquals(100, invoice.vatDeductiblePct)
            assertEquals(100, invoice.irpfDeductiblePct)
            val vehicle = invoices.single { it.documentUuid == "migration-20-vehicle" }
            assertEquals("UNKNOWN", vehicle.documentKind)
            assertEquals(50, vehicle.vatDeductiblePct)
            assertEquals(0, vehicle.irpfDeductiblePct)
            val incomes = db.incomeDao().getAllIncomes().first().sortedBy { it.documentUuid }
            // Un ingreso antiguo con IVA/IRPF pero sin base fiscal no se interpreta por «monto».
            val withoutBase = incomes.single { it.documentUuid == "migration-20-income" }
            assertTrue(withoutBase.needsBaseReview)
            // Si la evidencia ya guardaba la base, no hay nada que revisar.
            val withBase = incomes.single { it.documentUuid == "migration-20-income-with-base" }
            assertEquals(false, withBase.needsBaseReview)
        } finally {
            db.close()
        }
    }
}
