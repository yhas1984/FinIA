package com.gastos.data.widget

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import com.gastos.domain.widget.WidgetPromoState
import com.gastos.domain.widget.WidgetPromoStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.widgetPromoDataStore: DataStore<Preferences> by preferencesDataStore(name = "finai_widget_promo")

/**
 * Persistencia del aviso del widget en su propio DataStore. Al vivir en el almacenamiento de la
 * app, sobrevive a rotaciones, muerte de proceso y actualizaciones: una vez mostrado no se vuelve
 * a ofrecer.
 */
@Singleton
class DataStoreWidgetPromoStore internal constructor(
    private val dataStore: DataStore<Preferences>
) : WidgetPromoStore {

    @Inject
    constructor(@ApplicationContext context: Context) : this(context.widgetPromoDataStore)

    private object Keys {
        val SCAN_COMPLETED = booleanPreferencesKey("scan_completed")
        val SHOWN = booleanPreferencesKey("promo_shown")
    }

    override val state: Flow<WidgetPromoState> = dataStore.data.map { prefs ->
        WidgetPromoState(
            scanCompleted = prefs[Keys.SCAN_COMPLETED] ?: false,
            shown = prefs[Keys.SHOWN] ?: false
        )
    }

    override suspend fun recordCaptureSaved() {
        dataStore.edit { prefs ->
            if (prefs[Keys.SHOWN] == true) return@edit
            prefs[Keys.SCAN_COMPLETED] = true
        }
    }

    override suspend fun markShown() {
        dataStore.edit { prefs ->
            prefs[Keys.SHOWN] = true
        }
    }
}
