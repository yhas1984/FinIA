package com.gastos.feature.chatbot

/**
 * Decide si una petición del widget puede abrir cámara/picker/escáner. Si hay una captura,
 * un borrador pendiente, una respuesta de IA o un lanzador externo en curso, la petición se
 * descarta sin pisar el trabajo actual.
 */
internal fun canLaunchWidgetScan(
    hasCaptureContent: Boolean,
    isAiProcessing: Boolean,
    externalScanBusy: Boolean
): Boolean = !hasCaptureContent && !isAiProcessing && !externalScanBusy
