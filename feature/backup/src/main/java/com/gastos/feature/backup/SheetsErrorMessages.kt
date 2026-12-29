package com.gastos.feature.backup

import android.content.Context

internal fun sheetsFailureCode(error: Exception): String {
    val code = error.message?.substringBefore(':')
    if (code?.startsWith("SHEETS_") == true || code in setOf("AUTH_REQUIRED", "WRONG_ACCOUNT", "PREMIUM_REQUIRED", "AUTH_OR_LINK_REQUIRED")) return code!!
    return GoogleApiErrorClassifier.classify(error,
        GoogleApiErrorContext("sheets", "OFFLINE", "SERVER_UNAVAILABLE", "PERMISSION_OR_QUOTA", "SYNC_FAILED")).category.name
}

internal fun sheetsErrorMessage(context: Context, code: String?): String? {
    if (code == null) return null
    if (code.startsWith("SHEETS_EXTRA_SHEET_CONTENT|")) {
        return context.getString(R.string.sheets_error_extra_sheet_content, code.substringAfter('|'))
    }
    return context.getString(when {
        code == "SHEETS_RECOVERY_PAUSED" -> R.string.sheets_recovery_pause
        code == "SHEETS_RECOVERY_CHANGED" -> R.string.sheets_recovery_changed
        code.startsWith("SHEETS_RECOVERY_") -> R.string.sheets_recovery_unavailable
        code == "SHEETS_APPEARANCE_MEMORY" -> R.string.sheets_error_appearance_memory
        code.startsWith("SHEETS_OTHER_SPACE") -> R.string.other_ledger
        code.startsWith("SHEETS_OTHER_DEVICE") -> R.string.sheets_error_other_device
        code.startsWith("SHEETS_NEWER_SCHEMA") || code.startsWith("SHEETS_UNKNOWN_SCHEMA") || code.startsWith("SHEETS_APPEARANCE_NEWER") || code.startsWith("SHEETS_APPEARANCE_UNKNOWN") -> R.string.sheets_error_version
        code == "SHEETS_AMBIGUOUS_CREATION" -> R.string.sheets_error_ambiguous_creation
        code.startsWith("SHEETS_LEGACY_") || code.startsWith("SHEETS_AMBIGUOUS") || code.startsWith("SHEETS_SHEET_TITLE_CONFLICT") || code.startsWith("SHEETS_APPEARANCE_AMBIGUOUS") || code.startsWith("SHEETS_APPEARANCE_HEADERS") || code.startsWith("SHEETS_DUPLICATE") -> R.string.sheets_error_identity
        code.startsWith("SHEETS_BACKUP") -> R.string.sheets_error_safety_copy
        code == "SHEETS_CREATION_PENDING" -> R.string.sheets_error_creation_pending
        code == "SHEETS_LINK_UNAVAILABLE" -> R.string.sheets_error_link_unavailable
        code == "SHEETS_LINK_TRASHED" -> R.string.sheets_error_link_trashed
        code in setOf("AUTH_OR_LINK_REQUIRED","WRONG_ACCOUNT","AUTH_RECOVERABLE","AUTH_PERMANENT","AUTH_REQUIRED") -> R.string.sheets_error_account
        code in setOf("NETWORK","OFFLINE","TRANSIENT","REMOTE_UNAVAILABLE") -> R.string.sheets_error_network
        else -> R.string.sheets_error_generic
    })
}
