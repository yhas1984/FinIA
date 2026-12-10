package com.gastos.feature.settings

/**
 * Gate mínimo del primer uso de IA (B1, EEE): sin clave propia y sin confirmar que la clave
 * tiene facturación activa, no se guarda ni se activa Gemini. La app sigue funcionando en manual.
 */
fun canSaveGeminiKey(apiKey: String, billingConsent: Boolean): Boolean =
    apiKey.isNotBlank() && billingConsent
