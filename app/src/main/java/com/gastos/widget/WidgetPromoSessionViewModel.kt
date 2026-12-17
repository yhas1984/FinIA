package com.gastos.widget

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/**
 * Estado de sesión del aviso del widget, ligado al ViewModel de la Activity:
 * - sobrevive a rotación y cambios de configuración (misma visita),
 * - se reinicia al morir el proceso, de modo que un arranque en frío nunca parte con señal de
 *   escaneo ni con la visita activa.
 * La persistencia de «escaneo completado» y «aviso mostrado» vive en [com.gastos.domain.widget.WidgetPromoStore].
 */
@HiltViewModel
class WidgetPromoSessionViewModel @Inject constructor() : ViewModel() {

    /** Señal de contexto de esta sesión: solo se activa al guardar un escaneo/foto en el chat. */
    var captureSavedInSession by mutableStateOf(false)
        private set

    /** La tarjeta está visible en la visita actual a Inicio (independiente del flag persistido). */
    var visibleInVisit by mutableStateOf(false)
        private set

    /** Variante de instrucciones manuales en esta visita (lanzador sin anclaje o petición fallida). */
    var fallbackInVisit by mutableStateOf(false)
        private set

    /** La tarjeta ha entrado realmente en composición en Inicio (no solo está pendiente arriba). */
    var displayedInVisit by mutableStateOf(false)
        private set

    fun onCaptureSaved() {
        captureSavedInSession = true
    }

    fun showOffer() {
        fallbackInVisit = false
        displayedInVisit = false
        visibleInVisit = true
    }

    fun showFallback() {
        fallbackInVisit = true
        displayedInVisit = false
        visibleInVisit = true
    }

    /** Marca que la tarjeta ya es visible en pantalla; consume la impresión y oculta el FAB. */
    fun onDisplayed() {
        displayedInVisit = true
    }

    /** Tras pulsar «Añadir a inicio» y fallar el anclaje, se muestra la variante de instrucciones. */
    fun switchToFallback() {
        fallbackInVisit = true
    }

    /** Sale de la visita a Inicio o se descarta/cierra la tarjeta. */
    fun clearVisit() {
        visibleInVisit = false
        fallbackInVisit = false
        displayedInVisit = false
    }
}
