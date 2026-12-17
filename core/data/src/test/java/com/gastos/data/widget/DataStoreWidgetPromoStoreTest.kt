package com.gastos.data.widget

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.gastos.domain.widget.WidgetPromoState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DataStoreWidgetPromoStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun CoroutineScope.newFile(name: String): File =
        File(tmp.newFolder(), "$name.preferences_pb")

    private fun CoroutineScope.store(name: String): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            scope = this,
            produceFile = { newFile(name) }
        )

    /** DataStore con su propio Job para poder cerrarlo y reabrirlo sobre el mismo fichero. */
    private fun openFile(file: File): Pair<DataStore<Preferences>, Job> {
        val job = Job()
        val dataStore = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(Dispatchers.IO + job),
            produceFile = { file }
        )
        return dataStore to job
    }

    @Test
    fun `initial state has no context signal and is not shown`() = runTest {
        val store = DataStoreWidgetPromoStore(store("initial"))
        val state = store.state.first()

        assertEquals(WidgetPromoState(scanCompleted = false, shown = false), state)
        assertFalse(state.canOffer)
    }

    @Test
    fun `first saved capture unlocks offering and survives process restart`() = runTest {
        val file = newFile("persisted")
        val (firstDataStore, firstJob) = openFile(file)
        val first = DataStoreWidgetPromoStore(firstDataStore)

        first.recordCaptureSaved()
        assertTrue(first.state.first().canOffer)
        firstJob.cancelAndJoin()

        // Nueva instancia sobre el mismo fichero: simula muerte de proceso o actualización.
        val (reopenedDataStore, reopenedJob) = openFile(file)
        val reopened = DataStoreWidgetPromoStore(reopenedDataStore)
        val state = reopened.state.first()
        assertTrue(state.scanCompleted)
        assertFalse(state.shown)
        assertTrue(state.canOffer)
        reopenedJob.cancelAndJoin()
    }

    @Test
    fun `shown promo never unlocks again even after more captures`() = runTest {
        val store = DataStoreWidgetPromoStore(store("shown"))

        store.recordCaptureSaved()
        store.markShown()
        val afterShown = store.state.first()
        assertTrue(afterShown.scanCompleted)
        assertTrue(afterShown.shown)
        assertFalse(afterShown.canOffer)

        store.recordCaptureSaved()
        assertFalse(store.state.first().canOffer)
    }

    @Test
    fun `shown state persists across reopen and ignores later captures`() = runTest {
        val file = newFile("shown_persisted")
        val (firstDataStore, firstJob) = openFile(file)
        val first = DataStoreWidgetPromoStore(firstDataStore)
        first.markShown()
        firstJob.cancelAndJoin()

        val (reopenedDataStore, reopenedJob) = openFile(file)
        val reopened = DataStoreWidgetPromoStore(reopenedDataStore)
        assertFalse(reopened.state.first().canOffer)
        reopened.recordCaptureSaved()
        val state = reopened.state.first()
        assertFalse(state.scanCompleted)
        assertTrue(state.shown)
        assertFalse(state.canOffer)
        reopenedJob.cancelAndJoin()
    }

    @Test
    fun `methods are idempotent`() = runTest {
        val store = DataStoreWidgetPromoStore(store("idempotent"))

        store.recordCaptureSaved()
        store.recordCaptureSaved()
        assertTrue(store.state.first().canOffer)

        store.markShown()
        store.markShown()
        val state = store.state.first()
        assertTrue(state.shown)
        assertFalse(state.canOffer)
    }

    @Test
    fun `persisted capture signal without shown keeps offering once`() = runTest {
        val dataStore = store("legacy")
        dataStore.edit { prefs ->
            prefs[booleanPreferencesKey("scan_completed")] = true
        }
        val store = DataStoreWidgetPromoStore(dataStore)
        val state = store.state.first()
        assertTrue(state.scanCompleted)
        assertFalse(state.shown)
        assertTrue(state.canOffer)
    }
}
