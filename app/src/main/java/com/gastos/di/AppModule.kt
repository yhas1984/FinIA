package com.gastos.di

import android.content.Context
import android.content.SharedPreferences
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.gastos.local.dao.*
import com.gastos.local.database.AppDatabase
import com.gastos.feature.backup.RemoteSyncOutboxDatabase
import com.gastos.feature.backup.RemoteSyncOutboxDao
import com.gastos.feature.backup.RemoteSyncState
import com.gastos.feature.backup.RemoteSyncStateImpl
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE incomes ADD COLUMN totalDevengado REAL NOT NULL DEFAULT 0.0")
        db.execSQL("ALTER TABLE incomes ADD COLUMN totalNeto REAL NOT NULL DEFAULT 0.0")
    }
}

/**
 * Migration 2 → 3: reconstruye la tabla `products` para que coincida con
 * el esquema v3 exportado:
 *
 *   - Se ELIMINA la columna `categoriaId` (las categorías se retiraron del
 *     modelo en v3) y la FK que apuntaba a `categories`.
 *   - Se AÑADE products.invoiceId → invoices.id  ON DELETE CASCADE
 *     (borrar una factura borra sus productos).
 *   - Se eliminan las tablas retiradas `categories` y `exchange_rates`.
 *
 * SQLite no permite ALTER TABLE ADD/DROP FOREIGN KEY ni DROP COLUMN hasta
 * versiones recientes, así que se usa el patrón create-copy-drop-rename.
 * El DDL es exactamente el del esquema v3 exportado (schema JSON), de lo
 * contrario la validación de Room fallaría al abrir la base de datos.
 */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `products_new` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `invoiceId` INTEGER NOT NULL,
                `descripcion` TEXT NOT NULL,
                `cantidad` REAL NOT NULL,
                `precioUnitario` REAL NOT NULL,
                `subtotal` REAL NOT NULL,
                `ivaPercent` REAL NOT NULL,
                `ivaAmount` REAL NOT NULL,
                `createdAt` INTEGER NOT NULL,
                FOREIGN KEY(`invoiceId`) REFERENCES `invoices`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        // Copia explícita de columnas: la v2 tenía `categoriaId`, que en v3
        // ya no existe; un SELECT * rompería el INSERT.
        db.execSQL(
            """
            INSERT INTO `products_new` (`id`, `invoiceId`, `descripcion`, `cantidad`, `precioUnitario`, `subtotal`, `ivaPercent`, `ivaAmount`, `createdAt`)
            SELECT `id`, `invoiceId`, `descripcion`, `cantidad`, `precioUnitario`, `subtotal`, `ivaPercent`, `ivaAmount`, `createdAt` FROM `products`
            """.trimIndent()
        )
        db.execSQL("DROP TABLE `products`")
        db.execSQL("ALTER TABLE `products_new` RENAME TO `products`")
        // El nombre del índice debe ser el que Room espera (index_products_invoiceId).
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_products_invoiceId` ON `products`(`invoiceId`)")

        // Tablas retiradas del modelo en v3. Room no valida tablas extra,
        // pero las eliminamos para no arrastrar esquema muerto.
        db.execSQL("DROP TABLE IF EXISTS `categories`")
        db.execSQL("DROP TABLE IF EXISTS `exchange_rates`")
    }
}

/**
 * Migration 3 → 4: limpieza de la "v3 antigua".
 *
 * En su día el esquema pasó a v3 todavía CON `categories`, `exchange_rates`
 * y `products.categoriaId` (FK a categories). Más tarde se retiraron del
 * modelo PERO sin subir el número de versión, por lo que los dispositivos
 * que ya tenían esa "v3 antigua" quedaron con un identity_hash distinto al
 * de la v3 actual y Room aborta al abrir la BD ("Room cannot verify the
 * data integrity").
 *
 * Esta migración rehace `products` sin `categoriaId`/FK a categories y
 * elimina las tablas muertas, igual que MIGRATION_2_3. Es idempotente:
 * también funciona si el dispositivo ya tiene la "v3 nueva" (el INSERT
 * explícito no referencia `categoriaId` y los DROP usan IF EXISTS), por lo
 * que cubre ambos estados posibles de una v3 previa.
 */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `products_new` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `invoiceId` INTEGER NOT NULL,
                `descripcion` TEXT NOT NULL,
                `cantidad` REAL NOT NULL,
                `precioUnitario` REAL NOT NULL,
                `subtotal` REAL NOT NULL,
                `ivaPercent` REAL NOT NULL,
                `ivaAmount` REAL NOT NULL,
                `createdAt` INTEGER NOT NULL,
                FOREIGN KEY(`invoiceId`) REFERENCES `invoices`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO `products_new` (`id`, `invoiceId`, `descripcion`, `cantidad`, `precioUnitario`, `subtotal`, `ivaPercent`, `ivaAmount`, `createdAt`)
            SELECT `id`, `invoiceId`, `descripcion`, `cantidad`, `precioUnitario`, `subtotal`, `ivaPercent`, `ivaAmount`, `createdAt` FROM `products`
            """.trimIndent()
        )
        db.execSQL("DROP TABLE `products`")
        db.execSQL("ALTER TABLE `products_new` RENAME TO `products`")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_products_invoiceId` ON `products`(`invoiceId`)")

        db.execSQL("DROP TABLE IF EXISTS `categories`")
        db.execSQL("DROP TABLE IF EXISTS `exchange_rates`")
    }
}

/**
 * Migration 4 → 5: mueve los ingresos legacy que aún vivían en `invoices`
 * a su tabla definitiva. Las líneas asociadas se conservan como texto en
 * notas antes de borrar la factura. Las líneas se eliminan explícitamente
 * porque SQLite puede tener las FK desactivadas durante una migración manual.
 */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            INSERT INTO `incomes` (
                `fecha`, `concepto`, `monto`, `totalDevengado`, `totalNeto`,
                `moneda`, `fuente`, `ivaPercent`, `irpfPercent`, `imagenUri`,
                `notas`, `createdAt`, `updatedAt`
            )
            SELECT
                i.`fecha`, i.`proveedor`, i.`total`, i.`total`, i.`total`,
                i.`moneda`, i.`proveedor`, i.`ivaPercent`, i.`irpfPercent`,
                i.`imagenUri`,
                CASE
                    WHEN EXISTS (SELECT 1 FROM `products` p WHERE p.`invoiceId` = i.`id`)
                    THEN
                        CASE
                            WHEN i.`notas` IS NULL OR TRIM(i.`notas`) = '' THEN ''
                            ELSE i.`notas` || CHAR(10) || CHAR(10)
                        END ||
                        'Líneas migradas de la factura original:' || CHAR(10) ||
                        (SELECT GROUP_CONCAT(
                            '- ' || p.`descripcion` || ' x' || p.`cantidad` ||
                            ' (' || p.`subtotal` || ' ' || i.`moneda` || ')',
                            CHAR(10)
                        ) FROM `products` p WHERE p.`invoiceId` = i.`id`)
                    ELSE i.`notas`
                END,
                i.`createdAt`, i.`updatedAt`
            FROM `invoices` i
            WHERE i.`tipo` = 'INGRESO'
            """.trimIndent()
        )
        db.execSQL(
            """
            DELETE FROM `products`
            WHERE `invoiceId` IN (
                SELECT `id` FROM `invoices` WHERE `tipo` = 'INGRESO'
            )
            """.trimIndent()
        )
        db.execSQL("DELETE FROM `invoices` WHERE `tipo` = 'INGRESO'")
    }
}

/**
 * Migration 5 -> 6: metadatos de la copia Premium de cada factura en Drive.
 * Las filas existentes no se marcan como pendientes para evitar un backfill.
 */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE invoices ADD COLUMN driveFileId TEXT")
        db.execSQL("ALTER TABLE invoices ADD COLUMN driveWebViewLink TEXT")
        db.execSQL("ALTER TABLE invoices ADD COLUMN driveUploadPending INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `chat_messages` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `role` TEXT NOT NULL,
                `visibleText` TEXT NOT NULL,
                `contextText` TEXT,
                `includeInContext` INTEGER NOT NULL DEFAULT 1,
                `createdAt` INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }
}

val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE invoices ADD COLUMN categoria TEXT")
        db.execSQL("ALTER TABLE incomes ADD COLUMN categoria TEXT")
    }
}

val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE invoices ADD COLUMN subcategoria TEXT")
        db.execSQL("ALTER TABLE incomes ADD COLUMN subcategoria TEXT")
    }
}

val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE invoices ADD COLUMN numeroFactura TEXT")
        db.execSQL("ALTER TABLE invoices ADD COLUMN baseImponible REAL")
        db.execSQL("ALTER TABLE invoices ADD COLUMN cuotaIva REAL")
    }
}

val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `restore_markers` (
                `id` INTEGER NOT NULL,
                `restoreId` TEXT NOT NULL,
                `committedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )
    }
}

val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE products ADD COLUMN pricesIncludeTax INTEGER NOT NULL DEFAULT 1")
        listOf("invoices", "incomes").forEach { table ->
            db.execSQL("ALTER TABLE $table ADD COLUMN evidenceJson TEXT")
            db.execSQL("ALTER TABLE $table ADD COLUMN documentKey TEXT")
            db.execSQL("ALTER TABLE $table ADD COLUMN sourceSha256 TEXT")
            db.execSQL("CREATE INDEX index_${table}_documentKey ON $table(documentKey)")
            db.execSQL("CREATE INDEX index_${table}_sourceSha256 ON $table(sourceSha256)")
        }
        // Historical identities are read from actual stored fields. No historic row is merged.
        db.execSQL("CREATE TABLE IF NOT EXISTS document_drafts (uuid TEXT NOT NULL PRIMARY KEY, sourceSha256 TEXT NOT NULL, imageUri TEXT NOT NULL, evidenceJson TEXT, status TEXT NOT NULL, error TEXT, createdAt INTEGER NOT NULL)")
        db.execSQL("CREATE UNIQUE INDEX index_document_drafts_sourceSha256 ON document_drafts(sourceSha256)")
    }
}

val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        for (table in listOf("invoices", "incomes")) {
            db.execSQL("ALTER TABLE $table ADD COLUMN documentUuid TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE $table ADD COLUMN driveAccountId TEXT")
            db.execSQL("ALTER TABLE $table ADD COLUMN driveContentHash TEXT")
            db.execSQL("ALTER TABLE $table ADD COLUMN driveSyncError TEXT")
            db.query("SELECT id FROM $table").use { cursor ->
                while (cursor.moveToNext()) {
                    db.execSQL("UPDATE $table SET documentUuid = ? WHERE id = ?",
                        arrayOf<Any>(java.util.UUID.randomUUID().toString(), cursor.getLong(0)))
                }
            }
            db.execSQL("CREATE UNIQUE INDEX index_${table}_documentUuid ON $table(documentUuid)")
        }
        db.execSQL("ALTER TABLE incomes ADD COLUMN driveFileId TEXT")
        db.execSQL("ALTER TABLE incomes ADD COLUMN driveWebViewLink TEXT")
        db.execSQL("ALTER TABLE incomes ADD COLUMN driveUploadPending INTEGER NOT NULL DEFAULT 0")
        db.execSQL("UPDATE incomes SET driveUploadPending = 1 WHERE imagenUri IS NOT NULL AND imagenUri != ''")
    }
}

val MIGRATION_REMOTE_SYNC_OUTBOX_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE remote_sync_outbox ADD COLUMN operationId TEXT NOT NULL DEFAULT ''")
    }
}

val MIGRATION_REMOTE_SYNC_OUTBOX_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE remote_sync_outbox ADD COLUMN remoteFileId TEXT")
    }
}

val MIGRATION_REMOTE_SYNC_OUTBOX_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE remote_sync_outbox ADD COLUMN spreadsheetId TEXT")
        db.execSQL("DELETE FROM remote_sync_outbox WHERE action = 'DELETE' AND target IN ('EXPENSE_SHEETS', 'INCOME_SHEETS')")
    }
}

val MIGRATION_REMOTE_SYNC_OUTBOX_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE remote_sync_outbox ADD COLUMN documentUuid TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE remote_sync_outbox ADD COLUMN accountId TEXT")
        db.execSQL("ALTER TABLE remote_sync_outbox ADD COLUMN deleteConsent INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE remote_sync_outbox ADD COLUMN status TEXT NOT NULL DEFAULT 'PENDING'")
        db.execSQL("ALTER TABLE remote_sync_outbox ADD COLUMN attempts INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE remote_sync_outbox ADD COLUMN nextAttemptAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE remote_sync_outbox ADD COLUMN lastError TEXT")
        db.execSQL("DELETE FROM remote_sync_outbox WHERE target = 'INVOICE_DRIVE' AND action = 'DELETE'")
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RemoteSyncBindingsModule {
    @Binds
    abstract fun bindRemoteSyncScheduler(queue: com.gastos.feature.backup.RemoteSyncQueue): com.gastos.feature.backup.RemoteSyncScheduler

    @Binds
    abstract fun bindRemoteSyncState(state: RemoteSyncStateImpl): RemoteSyncState
}

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    // The deletion receipt depends on the disk write succeeding. The KTX editor returns Unit.
    private fun clearPreferencesForDeletion(editor: SharedPreferences.Editor): Boolean {
        editor.clear()
        return editor.commit()
    }


    @Provides
    @Singleton
    fun provideMigrationBackupCleaner(
        @ApplicationContext context: Context
    ): com.gastos.local.database.MigrationBackupCleaner =
        com.gastos.local.database.MigrationBackupCleaner(
            com.gastos.local.database.PreMigrationDatabaseBackup.backupRoot(context)
        )

    @Provides
    @Singleton
    fun provideAccountLocalStateCleaner(
        walletPaymentStore: com.gastos.storage.WalletPaymentStore,
        billingManager: com.gastos.feature.settings.BillingManager
    ): com.gastos.feature.settings.AccountLocalStateCleaner =
        object : com.gastos.feature.settings.AccountLocalStateCleaner {
            override suspend fun clearWalletCapture(): Boolean =
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    walletPaymentStore.clearForAccountDeletion()
                }

            override suspend fun clearBillingState(): Boolean =
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    billingManager.clearForAccountDeletion()
                }
        }

    @Provides
    @Singleton
    fun provideGoogleSessionSignOut(
        service: com.gastos.feature.backup.SheetsExportService
    ): com.gastos.repository.GoogleSessionSignOut = service

    @Provides
    @Singleton
    fun provideUserStorageCleaner(
        @ApplicationContext context: Context
    ): com.gastos.storage.UserStorageCleaner {
        val filesDir = context.filesDir
        val noBackupDir = context.noBackupFilesDir
        val cacheDir = context.cacheDir
        val registry = com.gastos.storage.UserLocalDataRegistry
        return com.gastos.storage.UserStorageCleaner(
            directories = listOf(
                // Snapshots completos del libro y archivo pendiente de subir a Drive.
                File(noBackupDir, "sheets-recovery"),
                File(noBackupDir, "cloud-upload"),
                // Imágenes de facturas y staging de restauración.
                File(filesDir, "invoice_images"),
                File(filesDir, "invoice_images.restore_new"),
                File(filesDir, "invoice_images.restore_old"),
                // Capturas y PDFs de borradores de documentos.
                File(filesDir, "document_drafts"),
                // Exportaciones financieras y cámaras temporales.
                File(filesDir, "exports"),
                File(cacheDir, "report_exports"),
                File(cacheDir, "camera")
            ).flatMap { listOf(it, File(it.parentFile, "second_" + it.name)) },
            files = listOf(
                File(filesDir, "invoice_images.restore_swap"),
                File(filesDir, "backup_restore_journal.json")
            ).flatMap { listOf(it, File(it.parentFile, "second_" + it.name)) },
            cacheRoot = cacheDir,
            cachePrefixes = registry.cachePrefixes + "second_drive_images",
            sharedPreferencesNames = registry.sharedPreferencesNames + registry.sharedPreferencesNames.map { "second_$it" },
            clearSharedPreferences = { name ->
                if (name == registry.ENCRYPTED_BILLING_PREFERENCES) {
                    // Lo borra BillingManager con EncryptedSharedPreferences; abrirlo aquí como
                    // SharedPreferences normal corrompería el archivo cifrado.
                    true
                } else {
                    clearPreferencesForDeletion(context.getSharedPreferences(name, Context.MODE_PRIVATE).edit())
                }
            }
        )
    }

    @Provides
    @Singleton
    fun provideLocalDatabaseCleaner(
        database: AppDatabase,
        outboxDatabase: RemoteSyncOutboxDatabase
    ): LocalDatabaseCleaner = LocalDatabaseCleaner(
        clearMain = { database.clearAllTables() },
        clearOutbox = { outboxDatabase.clearAllTables() },
        compactMain = { truncateWal(database) },
        compactOutbox = { truncateWal(outboxDatabase) }
    )

    @Provides
    @Singleton
    fun provideLocalDataCleaner(
        @ApplicationContext context: Context,
        settingsRepository: com.gastos.feature.settings.SettingsRepository,
        migrationBackupCleaner: com.gastos.local.database.MigrationBackupCleaner,
        userStorageCleaner: com.gastos.storage.UserStorageCleaner,
        localDatabaseCleaner: LocalDatabaseCleaner
    ): com.gastos.repository.LocalDataCleaner =
        AppLocalDataCleaner(
            clearDatabases = { localDatabaseCleaner.clear() },
            clearSettings = { settingsRepository.clearSensitiveUserData() },
            clearMigrationBackups = { migrationBackupCleaner.clear() },
            clearUserFiles = {
                userStorageCleaner.clear()
                val inactive = com.gastos.storage.LedgerSlot.current.other
                listOf(AppDatabase.DATABASE_NAME, "finai_remote_sync.db").forEach { name ->
                    val path = inactive.nameFor(name)
                    check(!context.getDatabasePath(path).exists() || context.deleteDatabase(path))
                }
                check(File(context.noBackupFilesDir, inactive.nameFor("db_migration_backups")).deleteRecursively())
                check(context.deleteSharedPreferences(inactive.nameFor("finai_backup_keys")))
            }
        )

    /** Compacta la BD y trunca el WAL para que no queden restos de filas borradas. */
    private fun truncateWal(database: androidx.room.RoomDatabase) {
        database.openHelper.writableDatabase.execSQL("VACUUM")
        database.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").close()
    }

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase {
        val prepareResult = com.gastos.local.database.PreMigrationDatabaseBackup.prepareForOpen(
            context = context,
            databaseName = com.gastos.storage.LedgerSlot.file(AppDatabase.DATABASE_NAME),
            targetVersion = AppDatabase.DATABASE_VERSION
        )
        val hasFreshBackup = prepareResult is com.gastos.local.database.PreMigrationDatabaseBackup.BackupResult.Created
        val recoveredBeforeOpen = prepareResult is com.gastos.local.database.PreMigrationDatabaseBackup.BackupResult.Recovered
        val dbFile = context.getDatabasePath(com.gastos.storage.LedgerSlot.file(AppDatabase.DATABASE_NAME))
        val backupRoot = com.gastos.local.database.PreMigrationDatabaseBackup.backupRoot(context)
        return Room.databaseBuilder(
            context,
            AppDatabase::class.java,
            com.gastos.storage.LedgerSlot.file(AppDatabase.DATABASE_NAME)
        )
            .openHelperFactory(
                com.gastos.local.database.PreMigrationDatabaseBackup.RecoveringOpenHelperFactory(
                    dbFile = dbFile,
                    backupRoot = backupRoot,
                    targetVersion = AppDatabase.DATABASE_VERSION,
                    hasFreshPreMigrationBackup = hasFreshBackup,
                    recoveredBeforeOpen = recoveredBeforeOpen
                )
            )
            .addMigrations(*MIGRACIONES_DE_APP)
            .build()
    }

    @Provides
    @Singleton
    fun provideInvoiceDao(database: AppDatabase): InvoiceDao = database.invoiceDao()

    @Provides
    @Singleton
    fun provideProductDao(database: AppDatabase): ProductDao = database.productDao()

    @Provides
    @Singleton
    fun provideIncomeDao(database: AppDatabase): IncomeDao = database.incomeDao()



    @Provides
    @Singleton
    fun provideCountryFiscalConfigDao(database: AppDatabase): CountryFiscalConfigDao = database.countryFiscalConfigDao()

    @Provides
    @Singleton
    fun provideChatMessageDao(database: AppDatabase): ChatMessageDao = database.chatMessageDao()

    @Provides
    @Singleton
    fun provideBackupDao(database: AppDatabase): BackupDao = database.backupDao()

    @Provides
    @Singleton
    fun provideRemoteSyncOutboxDatabase(@ApplicationContext context: Context): RemoteSyncOutboxDatabase =
        Room.databaseBuilder(context, RemoteSyncOutboxDatabase::class.java, com.gastos.storage.LedgerSlot.file("finai_remote_sync.db"))
            .addMigrations(MIGRATION_REMOTE_SYNC_OUTBOX_1_2, MIGRATION_REMOTE_SYNC_OUTBOX_2_3, MIGRATION_REMOTE_SYNC_OUTBOX_3_4, MIGRATION_REMOTE_SYNC_OUTBOX_4_5)
            .build()

    @Provides
    fun provideRemoteSyncOutboxDao(database: RemoteSyncOutboxDatabase): RemoteSyncOutboxDao = database.dao()
}
