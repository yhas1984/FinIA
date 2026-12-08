package com.gastos.local.database

import java.io.File
import java.io.IOException

/**
 * Borra las copias completas de SQLite que [PreMigrationDatabaseBackup] deja en
 * `noBackupFilesDir/db_migration_backups` antes de una migración.
 *
 * A diferencia del borrado de filas de Room, estas copias contienen movimientos,
 * facturas, productos y datos fiscales completos, así que deben desaparecer cuando
 * el usuario pide borrar los datos locales de este móvil.
 */
class MigrationBackupCleaner(
    private val backupRoot: File,
    private val deleteRecursively: (File) -> Boolean = { it.deleteRecursively() }
) {

    /** Idempotente. Lanza [IOException] si el directorio sigue existiendo tras el intento. */
    fun clear() {
        if (!backupRoot.exists()) return
        val deleted = deleteRecursively(backupRoot)
        if (!deleted || backupRoot.exists()) {
            throw IOException("No se pudieron borrar los respaldos de migración: ${backupRoot.name}")
        }
    }
}
