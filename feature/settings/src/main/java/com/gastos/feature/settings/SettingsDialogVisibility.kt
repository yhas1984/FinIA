package com.gastos.feature.settings

/** Resume si Ajustes mantiene abierto algún diálogo que deba posponer la reseña in-app. */
internal fun settingsHasOpenDialog(
    apiKeyDialog: Boolean,
    notificationPrePrompt: Boolean,
    deleteApiKeyConfirmation: Boolean,
    accountDialog: Boolean
): Boolean = apiKeyDialog || notificationPrePrompt || deleteApiKeyConfirmation || accountDialog

/** Diálogos propios de la sección Cuenta dentro de Ajustes. */
internal fun accountHasOpenDialog(
    deleteAccountDialog: Boolean,
    reauthDialog: Boolean,
    recoverDeviceDialog: Boolean
): Boolean = deleteAccountDialog || reauthDialog || recoverDeviceDialog
