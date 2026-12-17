package com.gastos.domain.widget

import kotlinx.coroutines.flow.Flow

/**
 * Estado persistente del aviso que promueve el widget «Escanear documento» en Inicio.
 *
 * - [scanCompleted]: el usuario ya completó al menos un escaneo/gasto con foto mientras el aviso
 *   seguía pendiente. Es la señal de contexto para ofrecerlo cuando vuelve a Inicio.
 * - [shown]: el aviso ya se mostró una vez (se marca como mostrada al aparecer). Si se ignora, se
 *   cancela el diálogo del lanzador o se pulsa «Ahora no», no vuelve a mostrarse nunca, ni tras
 *   actualizar la app. Si el widget ya estaba colocado no se marca: la impresión no se gasta.
 */
data class WidgetPromoState(
    val scanCompleted: Boolean = false,
    val shown: Boolean = false
) {
    /** Hay una señal de contexto real y el aviso aún no se ha mostrado. */
    val canOffer: Boolean get() = scanCompleted && !shown
}

interface WidgetPromoStore {
    val state: Flow<WidgetPromoState>

    /** Registra que el usuario completó un escaneo o gasto con foto (idempotente). */
    suspend fun recordCaptureSaved()

    /** Marca el aviso como mostrado para que sea una sola impresión (idempotente). */
    suspend fun markShown()
}
