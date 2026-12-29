package com.gastos.local.database

import com.gastos.extension.availableBackupBytes
import android.content.Context
import android.util.Log
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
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
        data object Recovered : BackupResult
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
        val backupRoot = File(context.noBackupFilesDir, com.gastos.storage.LedgerSlot.file(BACKUP_DIR_NAME))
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
            val availableBytes = availableBackupBytes(backupRoot)
            if (availableBytes < requiredBytes + SAFETY_MARGIN_BYTES) {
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

    fun backupRoot(context: Context): File = File(context.noBackupFilesDir, com.gastos.storage.LedgerSlot.file(BACKUP_DIR_NAME))

    fun prepareForOpen(
        context: Context,
        databaseName: String = AppDatabase.DATABASE_NAME,
        targetVersion: Int = AppDatabase.DATABASE_VERSION
    ): BackupResult {
        val dbFile = context.getDatabasePath(databaseName)
        val root = backupRoot(context)
        val result = prepareForOpen(dbFile, root, targetVersion)
        when (result) {
            is BackupResult.Created ->
                Log.i("PreMigrationBackup", "Created pre-v$targetVersion backup from v${result.sourceVersion}")
            BackupResult.Recovered ->
                Log.w("PreMigrationBackup", "Recovered corrupted database from backup before open")
            is BackupResult.SkippedInsufficientSpace ->
                Log.w("PreMigrationBackup", "Skipped backup: needed=${result.requiredBytes}, available=${result.availableBytes}")
            is BackupResult.Failed ->
                Log.w("PreMigrationBackup", "Pre-migration backup/prepare failed: ${result.reason}")
            BackupResult.NotNeeded -> Unit
        }
        return result
    }

    /**
     * Prepara [dbFile] antes de abrir Room: si está corrupto (cabecera inválida), intenta una
     * única recuperación desde el respaldo más reciente; si es válido y su versión es menor que
     * [targetVersion], crea el respaldo previo.
     */
    fun prepareForOpen(
        dbFile: File,
        backupRoot: File,
        targetVersion: Int,
        nowMillis: Long = System.currentTimeMillis(),
        deletePreviousOnSuccess: Boolean = false
    ): BackupResult {
        if (dbFile.exists() && readSqliteUserVersion(dbFile) == null) {
            val recovered = recoverOnceFromBackup(
                dbFile = dbFile,
                backupRoot = backupRoot,
                targetVersion = targetVersion,
                deletePreviousOnSuccess = deletePreviousOnSuccess
            )
            return if (recovered) {
                BackupResult.Recovered
            } else {
                BackupResult.Failed("Corrupted database and recovery unavailable or already attempted")
            }
        }
        return backupIfNeeded(dbFile, backupRoot, targetVersion, nowMillis)
    }

    /**
     * Intenta restaurar el respaldo más reciente como máximo una vez por [targetVersion]
     * usando un marcador anti-bucle en [backupRoot].
     */
    fun recoverOnceFromBackup(
        dbFile: File,
        backupRoot: File,
        targetVersion: Int,
        deletePreviousOnSuccess: Boolean = true
    ): Boolean {
        if (!backupRoot.exists() && !backupRoot.mkdirs()) return false
        val marker = recoveryMarkerFile(backupRoot, targetVersion)
        if (marker.exists()) return false
        // Without the marker another open could repeatedly restore the same backup.
        if (runCatching { marker.writeText(System.currentTimeMillis().toString()) }.isFailure) return false
        return restoreLatestBackup(
            dbFile = dbFile,
            backupRoot = backupRoot,
            deletePreviousOnSuccess = deletePreviousOnSuccess
        )
    }

    fun clearRecoveryMarker(backupRoot: File, targetVersion: Int) {
        recoveryMarkerFile(backupRoot, targetVersion).delete()
    }

    fun hasRecoveryMarker(backupRoot: File, targetVersion: Int): Boolean =
        recoveryMarkerFile(backupRoot, targetVersion).exists()

    fun corruptBackupFile(dbFile: File): File =
        File(dbFile.parentFile, "${dbFile.name}.corrupt_bak")

    fun corruptSidecarFile(dbFile: File, suffix: String): File =
        File(dbFile.parentFile, "${dbFile.name}.corrupt_bak$suffix")

    fun discardCorruptBackup(dbFile: File) {
        corruptBackupFile(dbFile).delete()
        listOf("-wal", "-shm").forEach { suffix ->
            corruptSidecarFile(dbFile, suffix).delete()
        }
    }

    private fun restoreCorruptBackup(dbFile: File) {
        val corrupt = corruptBackupFile(dbFile)
        if (!corrupt.exists()) return
        if (dbFile.exists() && readSqliteUserVersion(dbFile) != null && readSqliteUserVersion(corrupt) == null) {
            return
        }
        val parent = dbFile.parentFile ?: return
        if (dbFile.exists()) dbFile.delete()
        corrupt.renameTo(dbFile)
        listOf("-wal", "-shm").forEach { suffix ->
            val currentSidecar = File(parent, dbFile.name + suffix)
            if (currentSidecar.exists()) currentSidecar.delete()
            val corruptSidecar = corruptSidecarFile(dbFile, suffix)
            if (corruptSidecar.exists()) {
                corruptSidecar.renameTo(currentSidecar)
            }
        }
    }

    private fun recoveryMarkerFile(backupRoot: File, targetVersion: Int): File =
        File(backupRoot, ".recovery_attempted_v$targetVersion")

    /**
     * Restaura la copia de respaldo válida más reciente sobre [dbFile] (útil ante corrupción o
     * fallo de migración). Valida la cabecera SQLite3 del respaldo antes de sobrescribir y
     * conserva el archivo original en un temporal `.corrupt_bak` hasta que el rename tenga éxito
     * (y hasta que el reintento de apertura tenga éxito si [deletePreviousOnSuccess] es false).
     */
    fun restoreLatestBackup(
        dbFile: File,
        backupRoot: File,
        deletePreviousOnSuccess: Boolean = true,
        renameTmpToTarget: (File, File) -> Boolean = { src, dst -> src.renameTo(dst) }
    ): Boolean {
        val candidates = listBackupDirs(backupRoot)
        for (dir in candidates) {
            val backupDb = File(dir, dbFile.name)
            if (readSqliteUserVersion(backupDb) == null) continue
            val parent = dbFile.parentFile ?: continue
            if (!parent.exists() && !parent.mkdirs()) return false

            return runCatching {
                val tmpDb = File(parent, "${dbFile.name}.restore_tmp")
                if (tmpDb.exists()) tmpDb.delete()
                backupDb.inputStream().use { input ->
                    tmpDb.outputStream().use { output -> input.copyTo(output) }
                }

                val corruptBackup = corruptBackupFile(dbFile)
                val preserveExistingCorrupt = corruptBackup.exists()
                val previousHolder = if (preserveExistingCorrupt) {
                    File(parent, "${dbFile.name}.swap_tmp").also { if (it.exists()) it.delete() }
                } else {
                    corruptBackup
                }

                val hadOriginal = dbFile.exists()
                if (hadOriginal && !dbFile.renameTo(previousHolder)) {
                    tmpDb.delete()
                    return@runCatching false
                }
                val movedSidecars = mutableListOf<String>()
                listOf("-wal", "-shm").forEach { suffix ->
                    val srcSidecar = File(parent, dbFile.name + suffix)
                    if (srcSidecar.exists()) {
                        val dstSidecar = if (preserveExistingCorrupt) {
                            File(parent, "${dbFile.name}.swap_tmp$suffix").also { if (it.exists()) it.delete() }
                        } else {
                            corruptSidecarFile(dbFile, suffix).also { if (it.exists()) it.delete() }
                        }
                        if (srcSidecar.renameTo(dstSidecar)) {
                            movedSidecars += suffix
                        }
                    }
                }

                if (!renameTmpToTarget(tmpDb, dbFile)) {
                    if (hadOriginal && previousHolder.exists()) {
                        previousHolder.renameTo(dbFile)
                    }
                    movedSidecars.forEach { suffix ->
                        val savedSidecar = if (preserveExistingCorrupt) {
                            File(parent, "${dbFile.name}.swap_tmp$suffix")
                        } else {
                            corruptSidecarFile(dbFile, suffix)
                        }
                        if (savedSidecar.exists()) {
                            savedSidecar.renameTo(File(parent, dbFile.name + suffix))
                        }
                    }
                    return@runCatching false
                }

                listOf("-wal", "-shm").forEach { suffix ->
                    val dstSidecar = File(parent, dbFile.name + suffix)
                    if (dstSidecar.exists()) dstSidecar.delete()
                    val backupSidecar = File(dir, dbFile.name + suffix)
                    if (backupSidecar.exists()) {
                        backupSidecar.inputStream().use { input ->
                            dstSidecar.outputStream().use { output -> input.copyTo(output) }
                        }
                    }
                }
                if (preserveExistingCorrupt) {
                    previousHolder.delete()
                    movedSidecars.forEach { suffix ->
                        File(parent, "${dbFile.name}.swap_tmp$suffix").delete()
                    }
                } else if (deletePreviousOnSuccess) {
                    discardCorruptBackup(dbFile)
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

    /**
     * Envuelve el [SupportSQLiteOpenHelper.Factory] para intentar una única recuperación desde el
     * respaldo previo (con marcador anti-bucle) si falla la apertura o migración de la BD.
     */
    class RecoveringOpenHelperFactory(
        private val dbFile: File,
        private val backupRoot: File,
        private val targetVersion: Int,
        private val hasFreshPreMigrationBackup: Boolean = true,
        private val recoveredBeforeOpen: Boolean = false,
        private val delegate: SupportSQLiteOpenHelper.Factory = FrameworkSQLiteOpenHelperFactory()
    ) : SupportSQLiteOpenHelper.Factory {
        override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper {
            val inner = delegate.create(configuration)
            return object : SupportSQLiteOpenHelper by inner {
                override val writableDatabase: SupportSQLiteDatabase
                    get() = openWithRecovery { inner.writableDatabase }

                override val readableDatabase: SupportSQLiteDatabase
                    get() = openWithRecovery { inner.readableDatabase }

                private fun openWithRecovery(open: () -> SupportSQLiteDatabase): SupportSQLiteDatabase {
                    val versionBeforeOpen = if (dbFile.exists()) readSqliteUserVersion(dbFile) else null
                    val recoveredDuringOpenPreCheck = if (dbFile.exists() && versionBeforeOpen == null) {
                        recoverOnceFromBackup(
                            dbFile = dbFile,
                            backupRoot = backupRoot,
                            targetVersion = targetVersion,
                            deletePreviousOnSuccess = false
                        )
                    } else {
                        false
                    }
                    val hasPersistedCorruptBackup = corruptBackupFile(dbFile).let {
                        it.exists() && readSqliteUserVersion(it) == null
                    }
                    val keepBackupOnOpenError = recoveredBeforeOpen || recoveredDuringOpenPreCheck || hasPersistedCorruptBackup
                    return try {
                        open().also {
                            discardCorruptBackup(dbFile)
                            clearRecoveryMarker(backupRoot, targetVersion)
                        }
                    } catch (firstError: Exception) {
                        if (!shouldRecoverOnError(versionBeforeOpen, firstError)) {
                            if (keepBackupOnOpenError) {
                                clearRecoveryMarker(backupRoot, targetVersion)
                            } else if (corruptBackupFile(dbFile).exists()) {
                                restoreCorruptBackup(dbFile)
                            }
                            throw firstError
                        }
                        if (!recoverOnceFromBackup(
                                dbFile = dbFile,
                                backupRoot = backupRoot,
                                targetVersion = targetVersion,
                                deletePreviousOnSuccess = false
                            )
                        ) {
                            if (!keepBackupOnOpenError && corruptBackupFile(dbFile).exists()) {
                                restoreCorruptBackup(dbFile)
                            }
                            throw firstError
                        }
                        try {
                            open().also {
                                discardCorruptBackup(dbFile)
                                clearRecoveryMarker(backupRoot, targetVersion)
                            }
                        } catch (retryError: Exception) {
                            if (!keepBackupOnOpenError) {
                                restoreCorruptBackup(dbFile)
                            }
                            throw retryError
                        }
                    }
                }

                private fun shouldRecoverOnError(versionBeforeOpen: Int?, error: Exception): Boolean {
                    if (error is android.database.sqlite.SQLiteDatabaseCorruptException) return true
                    val currentVersion = if (dbFile.exists()) readSqliteUserVersion(dbFile) else null
                    if (dbFile.exists() && currentVersion == null) return true
                    // Nunca sobrescribir una BD ya migrada a >= targetVersion ante un error transitorio
                    if (currentVersion != null && currentVersion >= targetVersion) return false
                    if (!hasFreshPreMigrationBackup) return false
                    return (currentVersion != null && currentVersion < targetVersion) ||
                        (versionBeforeOpen != null && versionBeforeOpen < targetVersion)
                }
            }
        }
    }
}
