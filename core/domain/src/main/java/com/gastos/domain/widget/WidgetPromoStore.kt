package com.gastos.domain.widget

import kotlinx.coroutines.flow.Flow

/**
 * Estado persistente del aviso que promueve el widget «Escanear documento» en Inicio.
 *
 * - [scanCompleted]: el usuario ya completó al menos un escaneo/gasto con foto mientras el aviso
 *   seguía pendiente. Es la señal de contexto para ofrecerlo cuando vuelve a Inicio.
 * - [resolved]: el aviso se descartó, se pidió anclar el widget o ya había un widget colocado.
 *   Una vez resuelto no vuelve a ofrecerse, ni siquiera tras actualizar la app.
 */
data class WidgetPromoState(
    val scanCompleted: Boolean = false,
    val resolved: Boolean = false
) {
    /** Hay una señal de contexto real y el aviso aún no se ha gestionado. */
    val canOffer: Boolean get() = scanCompleted && !resolved
}

interface WidgetPromoStore {
    val state: Flow<WidgetPromoState>

    /** Registra que el usuario completó un escaneo o gasto con foto (idempotente). */
    suspend fun recordCaptureSaved()

    /** Marca el aviso como gestionado para no volver a mostrarlo nunca (idempotente). */
    suspend fun markResolved()
}
