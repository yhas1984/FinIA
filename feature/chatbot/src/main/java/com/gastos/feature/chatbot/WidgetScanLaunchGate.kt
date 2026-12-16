package com.gastos.feature.chatbot

/**
 * Decide si una petición del widget puede abrir cámara/picker/escáner. Si hay una captura,
 * un borrador pendiente, una respuesta de IA o un lanzador externo en curso, la petición se
 * descarta sin pisar el trabajo actual.
 */
internal fun canLaunchWidgetScan(
    hasCaptureContent: Boolean,
    isAiProcessing: Boolean,
    externalScanBusy: Boolean,
    hasPendingImport: Boolean = false
): Boolean = !hasCaptureContent && !hasPendingImport && !isAiProcessing && !externalScanBusy

/** `isProcessing` cubre también la restauración inicial del historial; solo bloquea una respuesta real. */
internal fun isAiResponseInFlight(isProcessing: Boolean, isRestoringHistory: Boolean): Boolean =
    isProcessing && !isRestoringHistory
