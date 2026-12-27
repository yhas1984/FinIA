package com.gastos.feature.backup

import io.mockk.unmockkStatic
import io.mockk.mockkStatic
import org.junit.After
import org.junit.Before
import com.gastos.extension.availableBackupBytes
import android.content.Context
import com.gastos.repository.BackupDataset
import com.gastos.repository.BackupDataRepository
import com.gastos.repository.BackupSettingsProvider
import com.gastos.storage.InvoiceImageStorage
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class LegacyBackupRestoreTest {
    @Before
    fun provideStorageSpace() {
        mockkStatic(::availableBackupBytes)
        every { availableBackupBytes(any()) } returns 2L * 1024 * 1024 * 1024
    }

    @After
    fun resetStorageSpace() {
        unmockkStatic(::availableBackupBytes)
    }

    private val json: Json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        explicitNulls = true
    }

    @Test
    fun `service restores a complete v1 archive`() = runTest {
        val cacheDirectory = Files.createTempDirectory("finai-v1-restore").toFile()
        val context: Context = mockk {
            every { cacheDir } returns cacheDirectory
            every { filesDir } returns cacheDirectory
            every { packageName } returns "com.gastos.ingresos"
        }
        val dataRepository: BackupDataRepository = mockk {
            coEvery { snapshot() } returns BackupDataset(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
            coEvery { replaceAllWithRestoreMarker(any(), any()) } just Runs
            coEvery { committedRestoreId() } returns null
            coEvery { clearRestoreMarker(any()) } just Runs
        }
        val settingsProvider: BackupSettingsProvider = mockk {
            coEvery { snapshotSettings() } returns com.gastos.repository.RestorableSettings()
            coEvery { restoreSettings(any()) } just Runs
        }
        val imageStorage: InvoiceImageStorage = mockk {
            every { mutationMutex } returns kotlinx.coroutines.sync.Mutex()
            coEvery { stageRestoreFiles(emptyMap()) } returns emptyMap()
            every { activateRestoreStage() } just Runs
            every { rollbackRestoreStage() } just Runs
            every { finalizeRestoreStage() } just Runs
        }
        val keyStore: BackupKeyStore = mockk {
            every { remember(any(), any()) } just Runs
        }
        val restoreJournal: BackupRestoreJournal = mockk {
            every { write(any(), any(), any(), any(), any(), any()) } just Runs
            every { clear() } just Runs
            every { read() } returns null
        }
        val remoteSyncOutbox: RemoteSyncOutboxRepository = mockk {
            coEvery { reconcile(any(), any(), any()) } just Runs
        }
        val service = BackupArchiveService(
            context,
            dataRepository,
            settingsProvider,
            imageStorage,
            keyStore,
            restoreJournal,
            remoteSyncOutbox,
            mockk(relaxed = true)
        )
        val password: CharArray = "frase-segura-v1".toCharArray()
        val archive: ByteArray = createLegacyArchive(password.copyOf())

        val result: BackupRestoreResult = service.restore(
            ByteArrayInputStream(archive),
            password.copyOf()
        )

        assertEquals(0, result.restoredImages)
        coVerify(exactly = 1) { dataRepository.replaceAllWithRestoreMarker(match { it.invoices.isEmpty() }, any()) }
        coVerify(exactly = 1) { settingsProvider.restoreSettings(any()) }
        verify(exactly = 1) { keyStore.remember(any(), any()) }
        cacheDirectory.deleteRecursively()
    }

    private fun createLegacyArchive(password: CharArray): ByteArray {
        val material: BackupKeyMaterial = BackupCrypto.createKeyMaterial(password)
        val payloadIv: ByteArray = BackupCrypto.randomIv()
        val header = EncryptedBackupHeader(
            formatVersion = LEGACY_BACKUP_FORMAT_VERSION,
            createdAt = 1L,
            appVersionName = "1.2.0",
            appVersionCode = 7L,
            databaseVersion = 1,
            invoiceCount = 0,
            productCount = 0,
            incomeCount = 0,
            imageCount = 0,
            kdfIterations = material.iterations,
            salt = BackupCrypto.encode(material.salt),
            keyIv = BackupCrypto.encode(material.keyIv),
            wrappedKey = BackupCrypto.encode(material.wrappedKey),
            payloadIv = BackupCrypto.encode(payloadIv)
        )
        val payload = BackupPayloadDto(
            formatVersion = LEGACY_BACKUP_FORMAT_VERSION,
            createdAt = 1L,
            invoices = emptyList(),
            products = emptyList(),
            incomes = emptyList(),
            fiscalConfigs = emptyList(),
            chatMessages = emptyList(),
            settings = RestorableSettingsDto("", "EUR", "ES", "system")
        )
        val headerBytes: ByteArray = json.encodeToString(header).toByteArray()
        val output = ByteArrayOutputStream()
        DataOutputStream(output).apply {
            write("FINAIBK1".toByteArray(Charsets.US_ASCII))
            writeInt(headerBytes.size)
            write(headerBytes)
            flush()
        }
        BackupPayloadCipher.createEncryptingStream(output, header, headerBytes, material.dataKey).use { encrypted ->
            ZipOutputStream(encrypted).use { zip ->
                zip.putNextEntry(ZipEntry("backup.json"))
                zip.write(json.encodeToString(payload).toByteArray())
                zip.closeEntry()
            }
        }
        material.dataKey.fill(0)
        password.fill('\u0000')
        return output.toByteArray()
    }
}
