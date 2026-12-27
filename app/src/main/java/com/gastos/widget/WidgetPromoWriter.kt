package com.gastos.widget

import com.gastos.domain.widget.WidgetPromoStore
import com.gastos.extension.runBestEffort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persistencia del aviso del widget desde un ámbito de aplicación: las escrituras no se cancelan
 * si la Activity se destruye justo al guardar un escaneo, mostrarse la tarjeta o descartarla.
 */
@Singleton
class WidgetPromoWriter internal constructor(
    private val store: WidgetPromoStore,
    private val scope: CoroutineScope
) {
    @Inject
    constructor(store: WidgetPromoStore) : this(
        store = store,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    )

    fun recordCaptureSaved() {
        scope.launch { runBestEffort("Record capture") { store.recordCaptureSaved() } }
    }

    fun markShown() {
        scope.launch { runBestEffort("Record widget prompt") { store.markShown() } }
    }
}
