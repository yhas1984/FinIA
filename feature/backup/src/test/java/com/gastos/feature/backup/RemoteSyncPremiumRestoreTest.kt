package com.gastos.feature.backup

import com.gastos.repository.PremiumStatusProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSyncPremiumRestoreTest {

    @Test
    fun `restored lifetime pro makes shouldDefer false`() {
        val premium = MutableStateFlow(false)
        val provider = object : PremiumStatusProvider {
            override val isPremium = premium
        }
        val signedIn = mockk<SheetsExportService> { every { isSignedIn() } returns true }
        val state = RemoteSyncStateImpl(provider, signedIn)

        assertTrue(state.shouldDefer())
        premium.value = true
        assertFalse(state.shouldDefer())
    }

    @Test
    fun `restored pro processes the pending sheets outbox without reinstalling`() = runTest {
        val premium = MutableStateFlow(true)
        val provider = object : PremiumStatusProvider {
            override val isPremium = premium
        }
        val signedIn = mockk<SheetsExportService> { every { isSignedIn() } returns true }
        val sheet = RemoteSyncOutboxEntity(
            targetKey = "sheet",
            target = RemoteSyncTarget.EXPENSE_SHEETS,
            recordId = 2,
            action = RemoteSyncAction.UPSERT
        )
        val outbox = mockk<RemoteSyncOutboxRepository>(relaxed = true)
        coEvery { outbox.pending() } returns listOf(sheet)
        coEvery { outbox.isCurrent(any()) } returns true
        val sheets = mockk<SheetsSyncManager> {
            coEvery { process(any()) } returns true
            coEvery { processBatch(any()) } returns emptySet()
        }
        val worker = RemoteSyncWorker(
            mockk<android.content.Context>(relaxed = true),
            mockk(relaxed = true) { every { inputData } returns androidx.work.Data.EMPTY },
            outbox,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            sheets,
            RemoteSyncStateImpl(provider, signedIn)
        )

        worker.doWork()

        coVerify { outbox.delete(sheet) }
    }
}
