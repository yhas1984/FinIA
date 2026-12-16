package com.gastos.feature.backup

/** Resume si Datos mantiene abierto algún diálogo que deba posponer la reseña in-app. */
internal fun backupHasOpenDialog(
    reportDialog: Boolean,
    sheetsRecoveryDialog: Boolean,
    sheetsRecoveryPreviewDialog: Boolean,
    confirmSheetsAction: Boolean,
    premiumVerificationPrompt: Boolean,
    proDataPrompt: Boolean,
    pendingRestore: Boolean,
    passwordSetup: Boolean,
    deleteCloudConfirmation: Boolean
): Boolean =
    reportDialog ||
        sheetsRecoveryDialog ||
        sheetsRecoveryPreviewDialog ||
        confirmSheetsAction ||
        premiumVerificationPrompt ||
        proDataPrompt ||
        pendingRestore ||
        passwordSetup ||
        deleteCloudConfirmation
