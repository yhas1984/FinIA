package com.gastos.local.database

import android.content.Context
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Crea una copia de respaldo local de `gastos_ingresos_db` (y `-wal`/`-shm` si existen)
 * antes de ejecutar una migración destructiva o de esquema hacia [targetVersion].
 *
 * No toca ni copia ficheros de secretos (DataStore, SharedPreferences, clave Gemini u OAuth).
 */
object PreMigrationDatabaseBackup {

    private val SQLITE_HEADER_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
    private const val SQLITE_HEADER_MIN_BYTES = 100
    private const val USER_VERSION_OFFSET = 60
    private const val SAFETY_MARGIN_BYTES = 1_048_576L // 1 MiB
    private const val MAX_BACKUPS = 3
    private const val BACKUP_DIR_NAME = "db_migration_backups"

    sealed interface BackupResult {
        data class Created(val backupDir: File, val sourceVersion: Int) : BackupResult
        data object NotNeeded : BackupResult
        data class SkippedInsufficientSpace(val requiredBytes: Long, val availableBytes: Long) : BackupResult
        data class Failed(val reason: String) : BackupResult
    }

    /**
     * Lee el campo `user_version` del encabezado SQLite3 (bytes 60..63 en big-endian).
     * Devuelve `null` si el archivo no existe, está truncado o tiene cabecera corrupta.
     */
    fun readSqliteUserVersion(dbFile: File): Int? {
        if (!dbFile.exists() || !dbFile.isFile || dbFile.length() < SQLITE_HEADER_MIN_BYTES) {
            return null
        }
        return runCatching {
            val header = ByteArray(SQLITE_HEADER_MIN_BYTES)
            dbFile.inputStream().use { input ->
                var offset = 0
                while (offset < header.size) {
                    val read = input.read(header, offset, header.size - offset)
                    if (read <= 0) return null
                    offset += read
                }
            }
            for (i in SQLITE_HEADER_MAGIC.indices) {
                if (header[i] != SQLITE_HEADER_MAGIC[i]) return null
            }
            ByteBuffer.wrap(header, USER_VERSION_OFFSET, 4)
                .order(ByteOrder.BIG_ENDIAN)
                .int
        }.getOrNull()
    }

    fun backupIfNeeded(
        context: Context,
        databaseName: String = AppDatabase.DATABASE_NAME,
        targetVersion: Int = AppDatabase.DATABASE_VERSION
    ): BackupResult {
        val dbFile = context.getDatabasePath(databaseName)
        val backupRoot = File(context.noBackupFilesDir, BACKUP_DIR_NAME)
        return backupIfNeeded(dbFile, backupRoot, targetVersion)
    }

    fun backupIfNeeded(
        dbFile: File,
        backupRoot: File,
        targetVersion: Int,
        nowMillis: Long = System.currentTimeMillis()
    ): BackupResult {
        if (!dbFile.exists()) return BackupResult.NotNeeded
        val sourceVersion = readSqliteUserVersion(dbFile)
            ?: return BackupResult.Failed("Invalid or unreadable SQLite header")
        if (sourceVersion >= targetVersion) return BackupResult.NotNeeded

        val sidecars = listOf("-wal", "-shm")
            .map { suffix -> File(dbFile.parentFile, dbFile.name + suffix) }
            .filter { it.exists() && it.isFile }
        val filesToCopy = listOf(dbFile) + sidecars
        val requiredBytes = filesToCopy.sumOf { it.length() }

        return try {
            if (!backupRoot.exists() && !backupRoot.mkdirs()) {
                return BackupResult.Failed("Cannot create backup root directory")
            }
            val availableBytes = backupRoot.usableSpace
            if (availableBytes > 0L && availableBytes < requiredBytes + SAFETY_MARGIN_BYTES) {
                return BackupResult.SkippedInsufficientSpace(requiredBytes, availableBytes)
            }

            val stagingDir = File(backupRoot, ".staging_${nowMillis}")
            if (stagingDir.exists()) stagingDir.deleteRecursively()
            if (!stagingDir.mkdirs()) {
                return BackupResult.Failed("Cannot create staging directory")
            }

            try {
                filesToCopy.forEach { src ->
                    val dst = File(stagingDir, src.name)
                    src.inputStream().use { input ->
                        dst.outputStream().use { output -> input.copyTo(output) }
                    }
                }
                val finalDir = File(backupRoot, "pre_v${targetVersion}_from_v${sourceVersion}_${nowMillis}")
                if (finalDir.exists()) finalDir.deleteRecursively()
                if (!stagingDir.renameTo(finalDir)) {
                    return BackupResult.Failed("Cannot finalize backup directory")
                }
                pruneOldBackups(backupRoot)
                BackupResult.Created(finalDir, sourceVersion)
            } catch (e: IOException) {
                stagingDir.deleteRecursively()
                BackupResult.Failed(e.message ?: "IOException during backup")
            }
        } catch (e: SecurityException) {
            BackupResult.Failed(e.message ?: "SecurityException during backup")
        }
    }

    /**
     * Restaura la copia de respaldo válida más reciente sobre [dbFile] (útil ante corrupción o
     * fallo de migración). Valida la cabecera SQLite3 del respaldo antes de sobrescribir.
     */
    fun restoreLatestBackup(
        dbFile: File,
        backupRoot: File
    ): Boolean {
        val candidates = listBackupDirs(backupRoot)
        for (dir in candidates) {
            val backupDb = File(dir, dbFile.name)
            if (readSqliteUserVersion(backupDb) == null) continue
            val parent = dbFile.parentFile ?: continue
            if (!parent.exists() && !parent.mkdirs()) return false

            return runCatching {
                listOf("-wal", "-shm").forEach { suffix ->
                    File(parent, dbFile.name + suffix).delete()
                }
                val tmpDb = File(parent, "${dbFile.name}.restore_tmp")
                backupDb.inputStream().use { input ->
                    tmpDb.outputStream().use { output -> input.copyTo(output) }
                }
                if (dbFile.exists()) dbFile.delete()
                if (!tmpDb.renameTo(dbFile)) {
                    tmpDb.delete()
                    return@runCatching false
                }
                listOf("-wal", "-shm").forEach { suffix ->
                    val backupSidecar = File(dir, dbFile.name + suffix)
                    if (backupSidecar.exists()) {
                        val dstSidecar = File(parent, dbFile.name + suffix)
                        backupSidecar.inputStream().use { input ->
                            dstSidecar.outputStream().use { output -> input.copyTo(output) }
                        }
                    }
                }
                true
            }.getOrDefault(false)
        }
        return false
    }

    fun listBackupDirs(backupRoot: File): List<File> {
        if (!backupRoot.exists() || !backupRoot.isDirectory) return emptyList()
        return backupRoot.listFiles()
            ?.filter { it.isDirectory && it.name.startsWith("pre_v") }
            ?.sortedByDescending { it.name }
            .orEmpty()
    }

    private fun pruneOldBackups(backupRoot: File) {
        listBackupDirs(backupRoot)
            .drop(MAX_BACKUPS)
            .forEach { it.deleteRecursively() }
    }
}
