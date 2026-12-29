package com.gastos.feature.backup

import com.google.api.client.googleapis.json.GoogleJsonResponseException
import com.google.api.services.drive.Drive
import com.google.api.services.drive.model.File
import java.util.UUID

/** A timed-out create is an unknown outcome: discover its marker, never blindly create again. */
internal class SheetsWorkbookCreation(private val drive: Drive, private val ledger: RemoteLedger? = null) {
    fun create(pendingToken: String?, discardMissing: Boolean = false, recordToken: (String?) -> Unit): String {
        // A durable token means the previous attempt may have created the file even when the
        // response was lost. Adopt that exact file; only an explicit user confirmation may clear
        // a token that Drive no longer returns, and that confirmation re-checks it first.
        if (pendingToken != null) {
            val existing = find(pendingToken)
            if (existing != null) {
                // Adoption is final: do not leave a stale token that a later rebuild could reuse.
                if (ledger == null) recordToken(null)
                return existing
            }
            if (!discardMissing) throw IllegalStateException("SHEETS_CREATION_PENDING")
            // A create started by another process can still finish just after this check.
            // The confirmation asks the user to verify Drive before clearing; nothing is deleted.
            recordToken(null)
        }
        val token: String = UUID.randomUUID().toString()
        recordToken(token)
        try {
            return requireNotNull(drive.files().create(File().setName(when (ledger?.mode) {
                    com.gastos.domain.model.UserProfileMode.AUTONOMO -> "FinAI · Autónomo"
                    com.gastos.domain.model.UserProfileMode.NEGOCIO -> com.gastos.domain.model.DisplayRegion.text("FinAI · Negocio", "FinAI · Business")
                    else -> "FinAI"
                })
                .setMimeType(SPREADSHEET_MIME_TYPE)
                .setAppProperties(mapOf("finaiSpace" to (ledger?.tag ?: com.gastos.storage.LedgerSlot.current.name), "finaiSpreadsheet" to "true", "finaiCreationToken" to token, "finaiInitializing" to "true")))
                .setFields("id").execute().id)
        } catch (error: Exception) {
            // Only an explicit API rejection proves the create did not happen. Auth/network
            // failures and 429 are ambiguous: keep the token so the next attempt adopts the file.
            if (error is GoogleJsonResponseException && error.statusCode in setOf(400, 401, 403, 404))
                recordToken(null)
            throw error
        }
    }

    private fun find(token: String): String? {
        val files = drive.files().list()
            .setQ("mimeType='$SPREADSHEET_MIME_TYPE' and trashed=false and " +
                "appProperties has { key='finaiCreationToken' and value='$token' }")
            .setFields("files(id,mimeType,trashed)")
            .execute()
            .files
            .orEmpty()
            .filter { it.trashed != true && it.mimeType == SPREADSHEET_MIME_TYPE }
        check(files.size <= 1) { "SHEETS_AMBIGUOUS_CREATION" }
        return files.singleOrNull()?.id
    }

    private companion object {
        const val SPREADSHEET_MIME_TYPE = "application/vnd.google-apps.spreadsheet"
    }
}
