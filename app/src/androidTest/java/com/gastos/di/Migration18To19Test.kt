package com.gastos.di

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gastos.domain.model.InvoiceType
import com.gastos.local.database.AppDatabase
import com.gastos.local.database.PreMigrationDatabaseBackup
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class Migration18To19Test {

    private lateinit var context: Context
    private val databaseName = "migration-18-19-test"
    private val schemaAsset = "com.gastos.local.database.AppDatabase/18.json"
    private lateinit var backupRoot: File

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(databaseName)
        backupRoot = File(context.cacheDir, "test_migration_backups_${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        context.deleteDatabase(databaseName)
        backupRoot.deleteRecursively()
    }

    private fun createV18Database(inserts: List<String>) {
        val testAssets = InstrumentationRegistry.getInstrumentation().context.assets
        val json = testAssets.open(schemaAsset).bufferedReader().use { it.readText() }
        val database = JSONObject(json).getJSONObject("database")
        val entities = database.getJSONArray("entities")

        context.openOrCreateDatabase(databaseName, Context.MODE_PRIVATE, null).use { db ->
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) {
                    db.execSQL(
                        indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table)
                    )
                }
            }
            inserts.forEach { db.execSQL(it) }
            db.version = 18
        }
    }

    private fun openMigrated(): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, databaseName)
            .addMigrations(*MIGRACIONES_DE_APP)
            .build()

    @Test
    fun migratesLegacyIngresoRowsDeduplicatingByDocumentUuidAndPreservingGasto() = runBlocking {
        val sharedUuid = "uuid-shared-income"
        val legacyUuid = "uuid-legacy-income-1"
        val gastoUuid = "uuid-gasto-1"

        createV18Database(
            listOf(
                """
                INSERT INTO invoices (
                    documentUuid, fecha, proveedor, tipo, categoria, moneda, total,
                    baseImponible, cuotaIva, ivaPercent, irpfPercent, paisCodigo,
                    numeroFactura, nifEmisor, notas, createdAt, updatedAt
                ) VALUES (
                    '$gastoUuid', 1700000000000, 'Proveedor Gasto', 'GASTO', 'Oficina', 'EUR', 121.0,
                    100.0, 21.0, 21.0, 0.0, 'ES', 'F-1', 'B00000001', 'Nota gasto', 1000, 1000
                )
                """.trimIndent(),
                """
                INSERT INTO incomes (
                    documentUuid, fecha, concepto, monto, totalDevengado, totalNeto,
                    moneda, fuente, ivaPercent, irpfPercent, notas, createdAt, updatedAt
                ) VALUES (
                    '$sharedUuid', 1700000100000, 'Ingreso Nativo', 500.0, 0.0, 0.0,
                    'EUR', 'Cliente Nativo', 21.0, 15.0, 'Nativo existente', 2000, 2000
                )
                """.trimIndent(),
                """
                INSERT INTO invoices (
                    documentUuid, fecha, proveedor, tipo, categoria, moneda, total,
                    baseImponible, cuotaIva, ivaPercent, irpfPercent, paisCodigo,
                    numeroFactura, nifEmisor, notas, createdAt, updatedAt
                ) VALUES (
                    '$sharedUuid', 1700000100000, 'Ingreso Duplicado', 'INGRESO', 'Servicios', 'EUR', 500.0,
                    NULL, NULL, 21.0, 15.0, 'ES', 'F-DUP', 'B99999999', 'Duplicado', 2000, 2000
                )
                """.trimIndent(),
                """
                INSERT INTO invoices (
                    id, documentUuid, fecha, proveedor, tipo, categoria, moneda, total,
                    baseImponible, cuotaIva, ivaPercent, irpfPercent, paisCodigo,
                    numeroFactura, nifEmisor, notas, createdAt, updatedAt
                ) VALUES (
                    42, '$legacyUuid', 1700000200000, 'Cliente Legacy', 'INGRESO', 'Consultoría', 'EUR', 1060.0,
                    1000.0, 210.0, 21.0, 15.0, 'ES', 'FE-2026-1', 'B12345678', 'Legacy emitida', 3000, 3000
                )
                """.trimIndent(),
                """
                INSERT INTO products (
                    invoiceId, descripcion, cantidad, precioUnitario, subtotal, ivaPercent, ivaAmount, createdAt
                ) VALUES (
                    42, 'Servicio de auditoría', 1.0, 1000.0, 1000.0, 21.0, 210.0, 3000
                )
                """.trimIndent()
            )
        )

        val dbFile = context.getDatabasePath(databaseName)
        val backupResult = PreMigrationDatabaseBackup.backupIfNeeded(dbFile, backupRoot, targetVersion = 19)
        assertTrue(backupResult is PreMigrationDatabaseBackup.BackupResult.Created)

        val db = openMigrated()
        try {
            val allInvoices = db.invoiceDao().getAllInvoices().first()
            assertEquals(1, allInvoices.size)
            assertEquals(gastoUuid, allInvoices.single().documentUuid)
            assertEquals(InvoiceType.GASTO, allInvoices.single().tipo)
            assertTrue(db.productDao().getProductsByInvoiceId(42).first().isEmpty())

            val allIncomes = db.incomeDao().getAllIncomes().first()
            assertEquals(2, allIncomes.size)
            assertEquals(1, allIncomes.count { it.documentUuid == sharedUuid })
            val native = allIncomes.first { it.documentUuid == sharedUuid }
            assertEquals("Ingreso Nativo", native.concepto)

            val migrated = allIncomes.first { it.documentUuid == legacyUuid }
            assertEquals("Cliente Legacy", migrated.concepto)
            assertEquals(1060.0, migrated.monto, 0.001)
            assertEquals(21.0, migrated.ivaPercent ?: 0.0, 0.001)
            assertEquals(15.0, migrated.irpfPercent, 0.001)
            assertEquals("Consultoría", migrated.categoria)
            assertTrue(migrated.notas?.contains("Legacy emitida") == true)
            assertTrue(migrated.notas?.contains("Líneas migradas de la factura original:") == true)
            assertTrue(migrated.notas?.contains("- Servicio de auditoría x1.0 (1000.0 EUR)") == true)
            assertTrue(migrated.evidenceJson?.contains("B12345678") == true)
        } finally {
            db.close()
        }
    }

    @Test
    fun recoversCorruptedDatabaseFromPreMigrationBackupAndMigratesToV19() = runBlocking {
        createV18Database(
            listOf(
                """
                INSERT INTO invoices (
                    documentUuid, fecha, proveedor, tipo, moneda, total, ivaPercent, irpfPercent,
                    paisCodigo, createdAt, updatedAt
                ) VALUES (
                    'uuid-recover-1', 1700000300000, 'Cliente Recuperado', 'INGRESO', 'EUR', 242.0, 21.0, 0.0,
                    'ES', 4000, 4000
                )
                """.trimIndent()
            )
        )

        val dbFile = context.getDatabasePath(databaseName)
        val backup = PreMigrationDatabaseBackup.backupIfNeeded(dbFile, backupRoot, targetVersion = 19)
        assertTrue(backup is PreMigrationDatabaseBackup.BackupResult.Created)

        // Corrupt database file and open via RecoveringOpenHelperFactory (production recovery path)
        dbFile.writeText("CORRUPTED_SQLITE_FILE")

        val db = Room.databaseBuilder(context, AppDatabase::class.java, databaseName)
            .openHelperFactory(
                PreMigrationDatabaseBackup.RecoveringOpenHelperFactory(
                    dbFile = dbFile,
                    backupRoot = backupRoot,
                    targetVersion = 19
                )
            )
            .addMigrations(*MIGRACIONES_DE_APP)
            .build()
        try {
            assertEquals(0, db.invoiceDao().getAllInvoices().first().size)
            val incomes = db.incomeDao().getAllIncomes().first()
            assertEquals(1, incomes.size)
            assertEquals("uuid-recover-1", incomes.single().documentUuid)
            assertEquals(242.0, incomes.single().monto, 0.001)
        } finally {
            db.close()
        }
    }
}
