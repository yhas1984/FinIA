package com.gastos.feature.backup

import com.gastos.extension.availableBackupBytes
import android.content.Context
import androidx.core.content.pm.PackageInfoCompat
import com.gastos.local.database.AppDatabase
import com.gastos.extension.SafeLog
import com.gastos.repository.BackupDataRepository
import com.gastos.repository.BackupSettingsProvider
import com.gastos.repository.RestorableSettings
import com.gastos.storage.InvoiceImageStorage
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

data class BackupRestoreResult(
    val preview: BackupPreview,
    val restoredImages: Int
)

@Singleton
class BackupArchiveService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dataRepository: BackupDataRepository,
    private val settingsProvider: BackupSettingsProvider,
    private val imageStorage: InvoiceImageStorage,
    private val keyStore: BackupKeyStore,
    private val restoreJournal: BackupRestoreJournal,
    private val remoteSyncOutbox: RemoteSyncOutboxRepository,
    private val imageCache: DriveImageCache,
    private val walletCapture: com.gastos.storage.WalletPaymentStore? = null,
    private val sheetsLinkStore: SheetsLinkStore? = null,
    private val sheetsOperations: SheetsOperationCoordinator? = null
) {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        explicitNulls = true
    }
    private val archiveMutex: Mutex = Mutex()

    fun isPasswordConfigured(): Boolean = keyStore.isConfigured()

    fun configurePassword(password: CharArray) {
        keyStore.configure(password)
    }

    suspend fun cleanupTemporaryFiles(createdBefore: Long) = withContext(Dispatchers.IO) {
        cleanupRestoreDirectories(createdBefore)
        context.cacheDir.listFiles()
            ?.filter {
                it.isFile &&
                    it.name.startsWith(CLOUD_RESTORE_FILE_PREFIX) &&
                    it.lastModified() < createdBefore
            }
            ?.forEach(File::delete)
    }

    suspend fun recoverInterruptedRestore() = withSheetsPaused {
        imageStorage.mutationMutex.withLock { recoverInterruptedRestoreLocked() }
    }

    private suspend fun <T> withSheetsPaused(block: suspend () -> T): T {
        val operations = sheetsOperations ?: return block()
        return operations.syncMutex.withLock { operations.localDeletionMutex.withLock { operations.mutex.withLock { block() } } }
    }

    private suspend fun recoverInterruptedRestoreLocked() = withContext(Dispatchers.IO) {
        val journal = restoreJournal.read()
        val committedRestoreId = dataRepository.committedRestoreId()
        if (journal == null) {
            if (committedRestoreId != null) {
                completeCommittedRestore(committedRestoreId, emptyList(), emptyList())
            } else if (imageStorage.hasRestoreSwapStarted()) {
                imageStorage.rollbackRestoreStage()
            }
            return@withContext
        }
        walletCapture?.setEnabled(false)
        val phase = runCatching { RestoreJournalPhase.valueOf(journal.phase) }.getOrNull() ?: run {
            restoreJournal.clear()
            return@withContext
        }
        val restoreId = journal.restoreId.takeIf(String::isNotBlank)
        val databaseCommitted = phase == RestoreJournalPhase.DB_RESTORED ||
            (restoreId != null && committedRestoreId == restoreId)
        when (phase) {
            RestoreJournalPhase.STAGED -> {
                if (journal.imagesChanged && imageStorage.hasRestoreSwapStarted()) {
                    imageStorage.rollbackRestoreStage()
                } else if (journal.imagesChanged) {
                    imageStorage.discardRestoreStage()
                }
                restoreJournal.clear()
            }
            RestoreJournalPhase.IMAGES_SWAPPED,
            RestoreJournalPhase.SETTINGS_RESTORED -> {
                if (databaseCommitted) {
                    completeCommittedRestore(
                        restoreId,
                        journal.sheetRowsToDelete,
                        emptyList(),
                        journal.imagesChanged
                    )
                } else {
                    if (journal.imagesChanged) imageStorage.rollbackRestoreStage()
                    settingsProvider.restoreSettings(journal.previousSettings.toDomain())
                    restoreJournal.clear()
                }
            }
            RestoreJournalPhase.DB_RESTORED -> {
                completeCommittedRestore(
                    restoreId,
                    journal.sheetRowsToDelete,
                    emptyList(),
                        journal.imagesChanged
                )
            }
        }
    }

    suspend fun createArchive(destination: File, mode: BackupMode = BackupMode.DATA_ONLY): BackupPreview = withContext(Dispatchers.IO) {
        archiveMutex.withLock {
            destination.parentFile?.mkdirs()
            destination.outputStream().use { output -> createArchiveLocked(output, mode) }
        }
    }

    suspend fun createArchive(output: OutputStream, mode: BackupMode = BackupMode.DATA_ONLY): BackupPreview = withContext(Dispatchers.IO) {
        archiveMutex.withLock { createArchiveLocked(output, mode) }
    }

    private suspend fun createArchiveLocked(output: OutputStream, mode: BackupMode): BackupPreview {
        val material = keyStore.requireMaterial()
        return try {
            val dataset = dataRepository.snapshot()
            val settings = settingsProvider.snapshotSettings()
            val createdAt = System.currentTimeMillis()
            var payload = dataset.toDto(createdAt, settings, imageStorage, mode)
            val imageSources = linkedMapOf<String, suspend () -> File>()
            if (mode == BackupMode.COMPLETE) {
                fun include(uuid: String, kind: String, local: String?, remote: String?, account: String?, hash: String?, mime: String?): String? {
                    if (local == null && remote == null) return null
                    val extension = if (mime == "application/pdf") "pdf" else "jpg"
                    val name = "${kind}_${uuid}.$extension"
                    require(isSafeImageFileName(name))
                    require(name !in imageSources) { "Duplicate document identity in backup" }
                    imageSources[name] = { imageCache.resolve(local, remote, account, hash) }
                    return name
                }
                payload = payload.copy(
                    invoices = payload.invoices.map { dto ->
                        val record = dataset.invoices.first { it.documentUuid == dto.documentUuid }
                        require(!dto.hadImage || record.imagenUri != null || record.driveFileId != null) { context.getString(R.string.backup_image_unrecoverable) }
                        dto.copy(imageFileName = include(record.documentUuid, "expense", record.imagenUri, record.driveFileId, record.driveAccountId, record.driveContentHash, record.sourceMimeType))
                    },
                    incomes = payload.incomes.map { dto ->
                        val record = dataset.incomes.first { it.documentUuid == dto.documentUuid }
                        require(!dto.hadImage || record.imagenUri != null || record.driveFileId != null) { context.getString(R.string.backup_image_unrecoverable) }
                        dto.copy(imageFileName = include(record.documentUuid, "income", record.imagenUri, record.driveFileId, record.driveAccountId, record.driveContentHash, record.sourceMimeType))
                    })
                require(imageSources.size < MAX_ENTRIES) { context.getString(R.string.backup_image_count_limit) }
            }
            val payloadBytes = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
            require(payloadBytes.size <= MAX_JSON_BYTES) { context.getString(R.string.backup_json_limit) }

            val appVersion = appVersion()
            val header = EncryptedBackupHeader(
                formatVersion = BACKUP_FORMAT_VERSION,
                mode = mode,
                createdAt = createdAt,
                appVersionName = appVersion.first,
                appVersionCode = appVersion.second,
                databaseVersion = AppDatabase.DATABASE_VERSION,
                invoiceCount = payload.invoices.size,
                productCount = payload.products.size,
                incomeCount = payload.incomes.size,
                imageCount = imageSources.size,
                kdfIterations = material.iterations,
                salt = BackupCrypto.encode(material.salt),
                keyIv = BackupCrypto.encode(material.keyIv),
                wrappedKey = BackupCrypto.encode(material.wrappedKey)
            )
            val headerBytes = json.encodeToString(header).toByteArray(Charsets.UTF_8)
            writeHeader(output, headerBytes)
            BackupPayloadCipher.createEncryptingStream(
                output = output,
                header = header,
                headerBytes = headerBytes,
                dataKey = material.dataKey
            ).use { encrypted ->
                ZipOutputStream(BufferedOutputStream(encrypted)).use { zip ->
                    zip.putNextEntry(ZipEntry(PAYLOAD_ENTRY))
                    zip.write(payloadBytes)
                    zip.closeEntry()
                    imageSources.forEach { (fileName, resolve) ->
                        currentCoroutineContext().ensureActive()
                        val file = resolve()
                        require(file.length() <= MAX_SINGLE_IMAGE_BYTES) { context.getString(R.string.backup_image_limit) }
                        zip.putNextEntry(ZipEntry("$IMAGES_PREFIX$fileName"))
                        file.inputStream().use { it.copyLimitedToCancellable(zip, MAX_SINGLE_IMAGE_BYTES) }
                        zip.closeEntry()
                    }
                }
            }
            header.toPreview()
        } finally {
            material.dataKey.fill(0)
        }
    }

    fun inspect(input: InputStream): BackupPreview = readHeader(input).header
        .also(::validateHeader)
        .toPreview()

    suspend fun restore(
        input: InputStream,
        password: CharArray,
        beginCommit: () -> Boolean = { true }
    ): BackupRestoreResult = restoreWithSheetsPreview(input, password, beginCommit) { false }

    suspend fun restoreWithSheetsPreview(
        input: InputStream,
        password: CharArray,
        beginCommit: () -> Boolean = { true },
        approveSheets: suspend (RestoreSheetsImpact) -> Boolean = { false }
    ): BackupRestoreResult =
        withContext(Dispatchers.IO) {
            withSheetsPaused {
                archiveMutex.withLock {
                    imageStorage.mutationMutex.withLock { restoreLocked(input, password, beginCommit, approveSheets) }
                }
            }
        }

    private suspend fun restoreLocked(
        input: InputStream,
        password: CharArray,
        beginCommit: () -> Boolean,
        approveSheets: suspend (RestoreSheetsImpact) -> Boolean
    ): BackupRestoreResult {
        val buffered = if (input is BufferedInputStream) input else BufferedInputStream(input)
        val parsedHeader = readHeader(buffered)
        val header = parsedHeader.header
        validateHeader(header)
        val dataKey = try {
            BackupCrypto.unwrapDataKey(header, password)
        } catch (error: Exception) {
            password.fill('\u0000')
            throw error
        }
        cleanupRestoreDirectories()
        val stagingDir = File(context.cacheDir, "backup_restore_${System.nanoTime()}")
        check(stagingDir.mkdirs()) { "No se pudo preparar la restauración." }
        return try {
            requireRestoreSpace(0)
            val restored = readEncryptedPayload(
                input = buffered,
                header = header,
                headerBytes = parsedHeader.bytes,
                dataKey = dataKey,
                stagingDir = stagingDir
            )
            val missingImages = restored.payload.imageFileNames - restored.images.keys
            require(header.mode == BackupMode.DATA_ONLY || missingImages.isEmpty()) { "El backup no contiene todas las imágenes declaradas." }
            val previousSettings = settingsProvider.snapshotSettings()
            val incomingRole = restored.payload.settings.ledgerRole
            require(incomingRole == null || previousSettings.ledgerRole == null || incomingRole == previousSettings.ledgerRole) {
                if (java.util.Locale.getDefault().language == "es") "Abre el espacio de origen para restaurar esta copia."
                else "Open the original space to restore this backup."
            }
            val previousDataset = dataRepository.snapshot()
            val restoreId = UUID.randomUUID().toString()
            val capturedDestination = sheetsLinkStore?.lastDestination()
            val proposedRows = restoreSheetRemovals(previousDataset, restored.payload.toDataset(emptyMap()), capturedDestination)
            val sheetRowsToDelete = if (proposedRows.isNotEmpty() && approveSheets(RestoreSheetsImpact(
                requireNotNull(proposedRows.first().accountId), requireNotNull(proposedRows.first().spreadsheetId),
                proposedRows.count { it.target == RemoteSyncTarget.EXPENSE_SHEETS.name },
                proposedRows.count { it.target == RemoteSyncTarget.INCOME_SHEETS.name }))) proposedRows else emptyList()
            check(sheetsLinkStore?.lastDestination() == capturedDestination) { "SHEETS_RECOVERY_CHANGED" }
            check(beginCommit()) { "Restauración cancelada." }
            walletCapture?.setEnabled(false)
            val remoteFilesToDelete = emptyList<RestoreJournalRemoteFile>()
            val imagesChanged = header.mode == BackupMode.COMPLETE
            if (imagesChanged) requireRestoreSpace(restored.images.values.sumOf(File::length))
            val restoredUris = if (imagesChanged) imageStorage.stageRestoreFiles(restored.images) else emptyMap()
            val dataset = restored.payload.toDataset(restoredUris).let { incoming ->
                if (imagesChanged) incoming else incoming.copy(
                    invoices = incoming.invoices.map { invoice ->
                        val local = previousDataset.invoices.firstOrNull { it.documentUuid == invoice.documentUuid }
                            ?.imagenUri?.takeIf { imageStorage.managedFile(it) != null }
                        val hadImage = restored.payload.invoices.first { it.documentUuid == invoice.documentUuid }.hadImage
                        invoice.copy(imagenUri = local, driveSyncError = if (hadImage && local == null && invoice.driveFileId == null) "MISSING_SOURCE" else invoice.driveSyncError)
                    },
                    incomes = incoming.incomes.map { income ->
                        val local = previousDataset.incomes.firstOrNull { it.documentUuid == income.documentUuid }
                            ?.imagenUri?.takeIf { imageStorage.managedFile(it) != null }
                        val hadImage = restored.payload.incomes.first { it.documentUuid == income.documentUuid }.hadImage
                        income.copy(imagenUri = local, driveSyncError = if (hadImage && local == null && income.driveFileId == null) "MISSING_SOURCE" else income.driveSyncError)
                    })
            }
            restoreJournal.write(
                phase = RestoreJournalPhase.STAGED,
                previousSettings = previousSettings,
                restoreId = restoreId,
                sheetRowsToDelete = sheetRowsToDelete,
                remoteFilesToDelete = remoteFilesToDelete,
                imagesChanged = imagesChanged
            )
            withContext(NonCancellable) {
                executeCommittedRestore(
                    header = header,
                    dataKey = dataKey,
                    previousSettings = previousSettings,
                    restored = restored,
                    restoredUris = restoredUris,
                    restoreId = restoreId,
                    sheetRowsToDelete = sheetRowsToDelete,
                    remoteFilesToDelete = remoteFilesToDelete,
                    imagesChanged = imagesChanged,
                    dataset = dataset
                )
            }
        } finally {
            stagingDir.deleteRecursively()
            dataKey.fill(0)
            password.fill('\u0000')
        }
    }

    private fun cleanupRestoreDirectories(createdBefore: Long = Long.MAX_VALUE) {
        context.cacheDir.listFiles()
            ?.filter {
                it.isDirectory &&
                    it.name.startsWith(RESTORE_DIRECTORY_PREFIX) &&
                    it.lastModified() < createdBefore
            }
            ?.forEach(File::deleteRecursively)
    }

    private suspend fun executeCommittedRestore(
        header: EncryptedBackupHeader,
        dataKey: ByteArray,
        previousSettings: RestorableSettings,
        restored: RestoredArchive,
        restoredUris: Map<String, String>,
        restoreId: String,
        sheetRowsToDelete: List<RestoreJournalSheetRow>,
        remoteFilesToDelete: List<RestoreJournalRemoteFile>,
        imagesChanged: Boolean,
        dataset: com.gastos.repository.BackupDataset
    ): BackupRestoreResult {
        var databaseCommitted = false
        try {
            if (imagesChanged) imageStorage.activateRestoreStage()
            restoreJournal.write(
                phase = RestoreJournalPhase.IMAGES_SWAPPED,
                previousSettings = previousSettings,
                restoreId = restoreId,
                sheetRowsToDelete = sheetRowsToDelete,
                remoteFilesToDelete = remoteFilesToDelete,
                imagesChanged = imagesChanged
            )
            walletCapture?.setEnabled(false)
            settingsProvider.restoreSettings(restored.payload.settings.toDomain())
            restoreJournal.write(
                phase = RestoreJournalPhase.SETTINGS_RESTORED,
                previousSettings = previousSettings,
                restoreId = restoreId,
                sheetRowsToDelete = sheetRowsToDelete,
                remoteFilesToDelete = remoteFilesToDelete,
                imagesChanged = imagesChanged
            )
            dataRepository.replaceAllWithRestoreMarker(dataset, restoreId)
            databaseCommitted = true
            restoreJournal.write(
                phase = RestoreJournalPhase.DB_RESTORED,
                previousSettings = previousSettings,
                restoreId = restoreId,
                sheetRowsToDelete = sheetRowsToDelete,
                remoteFilesToDelete = remoteFilesToDelete,
                imagesChanged = imagesChanged
            )
            remoteSyncOutbox.reconcile(
                dataset = dataset,
                sheetDeletes = sheetRowsToDelete.map { it.toRemoteSyncDelete() },
                driveDeletes = emptyList()
            )
            if (imagesChanged) imageStorage.finalizeRestoreStage()
            dataRepository.clearRestoreMarker(restoreId)
            restoreJournal.clear()
            runCatching { keyStore.remember(header, dataKey) }
                .onFailure { SafeLog.w(TAG, "No se pudo recordar la clave del backup restaurado", it) }
            return BackupRestoreResult(header.toPreview(), restoredUris.size)
        } catch (error: Exception) {
            if (databaseCommitted || dataRepository.committedRestoreId() == restoreId) {
                throw error
            }
            val imagesRestored = runCatching { if (imagesChanged) imageStorage.rollbackRestoreStage() }
                .onFailure(error::addSuppressed)
            val settingsRestored = runCatching { settingsProvider.restoreSettings(previousSettings) }
                .onFailure(error::addSuppressed)
            if (imagesRestored.isSuccess && settingsRestored.isSuccess) restoreJournal.clear()
            throw error
        }
    }

    private suspend fun completeCommittedRestore(
        restoreId: String?,
        sheetRowsToDelete: List<RestoreJournalSheetRow>,
        remoteFilesToDelete: List<RestoreJournalRemoteFile>,
        imagesChanged: Boolean = true
    ) {
        remoteSyncOutbox.reconcile(
            dataset = dataRepository.snapshot(),
            sheetDeletes = sheetRowsToDelete.map { it.toRemoteSyncDelete() },
            driveDeletes = emptyList()
        )
        if (imagesChanged) imageStorage.finalizeRestoreStage()
        walletCapture?.setEnabled(false)
        if (!restoreId.isNullOrBlank()) dataRepository.clearRestoreMarker(restoreId)
        restoreJournal.clear()
    }

    private fun RestoreJournalRemoteFile.toRemoteSyncDelete(): RemoteSyncDriveDelete =
        RemoteSyncDriveDelete(recordId = recordId, remoteFileId = remoteFileId)

    private fun RestoreJournalSheetRow.toRemoteSyncDelete(): RemoteSyncSheetDelete =
        RemoteSyncSheetDelete(target = RemoteSyncTarget.valueOf(target), recordId = recordId,
            documentUuid = documentUuid, accountId = accountId, spreadsheetId = spreadsheetId)

    private suspend fun readEncryptedPayload(
        input: InputStream,
        header: EncryptedBackupHeader,
        headerBytes: ByteArray,
        dataKey: ByteArray,
        stagingDir: File
    ): RestoredArchive {
        var payload: BackupPayloadDto? = null
        val images = mutableMapOf<String, File>()
        var entryCount = 0
        val legacyPayload = if (header.formatVersion == LEGACY_BACKUP_FORMAT_VERSION) {
            File(stagingDir, LEGACY_PAYLOAD_FILE).also { destination ->
                val restoreContext = currentCoroutineContext()
                destination.outputStream().use { output ->
                    BackupPayloadCipher.decryptLegacyTo(
                        input = input,
                        output = output,
                        header = header,
                        headerBytes = headerBytes,
                        dataKey = dataKey,
                        checkCancellation = { restoreContext.ensureActive(); requireRestoreSpace(0) }
                    )
                }
            }
        } else {
            null
        }
        val decrypted = legacyPayload?.inputStream() ?: BackupPayloadCipher.createDecryptingStream(
            input = input,
            header = header,
            headerBytes = headerBytes,
            dataKey = dataKey
        )
        ZipInputStream(BufferedInputStream(decrypted)).use { zip ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val entry = zip.nextEntry ?: break
                entryCount++
                require(entryCount <= MAX_ENTRIES) { "El backup contiene demasiados archivos." }
                require(!entry.isDirectory) { "El backup contiene una entrada no válida." }
                when {
                    entry.name == PAYLOAD_ENTRY -> {
                        require(payload == null) { "El backup contiene datos duplicados." }
                        val bytes = zip.readLimitedCancellable(MAX_JSON_BYTES)
                        payload = json.decodeFromString(bytes.toString(Charsets.UTF_8))
                    }
                    entry.name.startsWith(IMAGES_PREFIX) -> {
                        val fileName = entry.name.removePrefix(IMAGES_PREFIX)
                        require(isSafeImageFileName(fileName)) {
                            "Ruta de imagen no válida en el backup."
                        }
                        val destination = File(stagingDir, fileName)
                        require(fileName !in images) { "El backup contiene imágenes duplicadas." }
                        destination.outputStream().use { output ->
                            zip.copyLimitedToCancellable(output, MAX_SINGLE_IMAGE_BYTES)
                        }
                        images[fileName] = destination
                    }
                    else -> throw IllegalArgumentException("Entrada desconocida en el backup: ${entry.name}")
                }
                // Per-entry sizes, entry count and available storage bound extraction; there is
                // no arbitrary 300 MiB limit on a user's complete photo collection.
                requireRestoreSpace(0)
                zip.closeEntry()
            }
        }
        val decoded = requireNotNull(payload) { "El backup no contiene datos restaurables." }
        com.gastos.domain.model.AutomationValidation.validate(decoded.automation)
        require(decoded.formatVersion == header.formatVersion) { "Versión de backup incompatible." }
        require(header.mode != BackupMode.DATA_ONLY || (images.isEmpty() && decoded.imageFileNames.isEmpty())) { "La copia de datos contiene imágenes inesperadas." }
        require(images.size == header.imageCount) { "El número de imágenes del backup no coincide." }
        return RestoredArchive(decoded, images)
    }

    private fun writeHeader(output: OutputStream, bytes: ByteArray) {
        require(bytes.size <= MAX_HEADER_BYTES)
        DataOutputStream(output).apply {
            write(MAGIC)
            writeInt(bytes.size)
            write(bytes)
            flush()
        }
    }

    private fun readHeader(input: InputStream): ParsedHeader {
        val data = DataInputStream(input)
        val magic = ByteArray(MAGIC.size)
        data.readFully(magic)
        require(magic.contentEquals(MAGIC)) { "El archivo no es un backup de FinAI." }
        val size = data.readInt()
        require(size in 1..MAX_HEADER_BYTES) { "Cabecera de backup no válida." }
        val bytes = ByteArray(size)
        data.readFully(bytes)
        return ParsedHeader(
            header = json.decodeFromString(bytes.toString(Charsets.UTF_8)),
            bytes = bytes
        )
    }

    private fun validateHeader(header: EncryptedBackupHeader) {
        require(header.formatVersion in LEGACY_BACKUP_FORMAT_VERSION..BACKUP_FORMAT_VERSION) {
            "Este backup requiere una versión más reciente de FinAI."
        }
        if (header.formatVersion == LEGACY_BACKUP_FORMAT_VERSION) {
            require(!header.payloadIv.isNullOrBlank()) { "Cabecera de backup no válida." }
        }
        require(header.databaseVersion <= AppDatabase.DATABASE_VERSION) {
            "Este backup requiere una versión más reciente de FinAI."
        }
        require(header.invoiceCount >= 0 && header.productCount >= 0 && header.incomeCount >= 0)
        require(header.imageCount in 0..MAX_ENTRIES)
    }

    private fun appVersion(): Pair<String, Long> {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val name = info.versionName ?: "unknown"
        val code = PackageInfoCompat.getLongVersionCode(info)
        return name to code
    }

    private fun EncryptedBackupHeader.toPreview(): BackupPreview = BackupPreview(
        createdAt = createdAt,
        appVersionName = appVersionName,
        databaseVersion = databaseVersion,
        invoiceCount = invoiceCount,
        productCount = productCount,
        incomeCount = incomeCount,
        imageCount = imageCount,
        mode = mode
    )

    private data class RestoredArchive(
        val payload: BackupPayloadDto,
        val images: Map<String, File>
    )

    private data class ParsedHeader(
        val header: EncryptedBackupHeader,
        val bytes: ByteArray
    )

    private fun isSafeImageFileName(fileName: String): Boolean =
        fileName.length in 1..255 &&
            fileName != "." &&
            fileName != ".." &&
            SAFE_IMAGE_NAME.matches(fileName)

    private fun InputStream.readLimited(maxBytes: Long): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        copyLimitedTo(output, maxBytes)
        return output.toByteArray()
    }

    private suspend fun InputStream.readLimitedCancellable(maxBytes: Long): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        copyLimitedToCancellable(output, maxBytes)
        return output.toByteArray()
    }

    private fun InputStream.copyLimitedTo(output: OutputStream, maxBytes: Long): Long {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val count = read(buffer)
            if (count < 0) break
            total += count
            require(total <= maxBytes) { "Una entrada del backup supera el tamaño permitido." }
            output.write(buffer, 0, count)
        }
        return total
    }

    private suspend fun InputStream.copyLimitedToCancellable(output: OutputStream, maxBytes: Long): Long {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = read(buffer)
            if (count < 0) break
            total += count
            require(total <= maxBytes) { "Una entrada del backup supera el tamaño permitido." }
            if (output !is ZipOutputStream && total % (1024 * 1024) < count) requireRestoreSpace(0)
            output.write(buffer, 0, count)
        }
        return total
    }

    private fun requireRestoreSpace(additionalBytes: Long) {
        require(availableBackupBytes(context.filesDir) >= additionalBytes + STORAGE_RESERVE_BYTES) {
            context.getString(R.string.backup_storage_insufficient)
        }
    }

    private companion object {
        const val TAG = "BackupArchiveService"
        val MAGIC = "FINAIBK1".toByteArray(Charsets.US_ASCII)
        const val PAYLOAD_ENTRY = "backup.json"
        const val IMAGES_PREFIX = "images/"
        const val RESTORE_DIRECTORY_PREFIX = com.gastos.storage.UserLocalDataRegistry.CACHE_BACKUP_RESTORE_PREFIX
        const val CLOUD_RESTORE_FILE_PREFIX = com.gastos.storage.UserLocalDataRegistry.CACHE_CLOUD_RESTORE_PREFIX
        const val LEGACY_PAYLOAD_FILE = ".legacy_payload.zip"
        const val MAX_HEADER_BYTES = 64 * 1024
        const val MAX_JSON_BYTES = 25L * 1024 * 1024
        const val MAX_SINGLE_IMAGE_BYTES = 50L * 1024 * 1024
        const val STORAGE_RESERVE_BYTES = 64L * 1024 * 1024
        const val MAX_ENTRIES = 2_000
        val SAFE_IMAGE_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")
    }
}
