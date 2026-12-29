package com.gastos.feature.backup

import androidx.core.content.edit
import com.gastos.extension.commitChanges
import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SheetsLinkStore @Inject constructor(
    @ApplicationContext context: Context
) {
    internal var auditOnly: Boolean = false

    internal fun pendingWriter(account: DriveAccount): String? =
        preferences.getString("writer:" + getAccountPreferenceKey(account.id, account.email), null)

    internal fun rememberWriter(account: DriveAccount, id: String?) {
        check(preferences.commitChanges { putString("writer:" + getAccountPreferenceKey(account.id, account.email), id) })
    }

    private val preferences: SharedPreferences =
        context.getSharedPreferences(com.gastos.storage.LedgerSlot.file(PREFERENCES_NAME), Context.MODE_PRIVATE)

    // Read both fields under the same lock so a concurrent account change cannot mix them.
    @Synchronized
    internal fun authorizedAccount(): DriveAccount? {
        val id = preferences.getString("authorized_google_id", null)?.takeIf(String::isNotBlank) ?: return null
        val email = preferences.getString("authorized_google_email", null)?.takeIf(String::isNotBlank) ?: return null
        return DriveAccount(id, email)
    }

    @Synchronized
    internal fun selectAuthorizedAccount(account: DriveAccount?) {
        preferences.edit {
            if (account == null) {
                remove("authorized_google_id")
                remove("authorized_google_email")
            } else {
                putString("authorized_google_id", account.id)
                putString("authorized_google_email", account.email)
            }
        }
    }

    fun writerId(): String = synchronized(this) {
        preferences.getString("writer_installation_id", null) ?: java.util.UUID.randomUUID().toString().also {
            check(preferences.commitChanges { putString("writer_installation_id", it) }) { "Cannot persist writer identity" }
        }
    }

    fun getSpreadsheetId(account: DriveAccount): String {
        val id = preferences.getString(getAccountPreferenceKey(account.id, account.email), "").orEmpty()
        if (id.isNotBlank()) preferences.edit {
            putString("last_account_key", getAccountPreferenceKey(account.id, account.email))
            putString("last_workbook", id)
        }
        return id
    }

    fun setSpreadsheetId(account: DriveAccount, spreadsheetId: String) {
        check(preferences.commitChanges {
            putString(getAccountPreferenceKey(account.id, account.email), spreadsheetId)
            putString("last_account_key", getAccountPreferenceKey(account.id, account.email))
            putString("last_workbook", spreadsheetId)
            remove("writer:" + getAccountPreferenceKey(account.id, account.email))
            remove(creationKey(account))
        }) { "Cannot persist Sheets link" }
    }

    private fun creationKey(account: DriveAccount): String = "creating:" + getAccountPreferenceKey(account.id, account.email)
    fun pendingCreation(account: DriveAccount): String? = preferences.getString(creationKey(account), null)
    fun recordCreation(account: DriveAccount, token: String?) {
        check(preferences.commitChanges { putString(creationKey(account), token) }) { "Cannot persist Sheets creation" }
    }

    fun lastDestination(): Pair<String, String>? {
        val account = preferences.getString("last_account_key", null) ?: return null
        val book = preferences.getString("last_workbook", null)?.takeIf(String::isNotBlank) ?: return null
        return account to book
    }

    fun fingerprint(account: String, book: String, uuid: String): String? =
        preferences.getString("synced:$account:$book:$uuid", null)

    fun recordFingerprint(account: String, book: String, uuid: String, fingerprint: String?) {
        recordFingerprints(account, book, mapOf(uuid to fingerprint))
    }

    fun recordFingerprints(account: String, book: String, fingerprints: Map<String, String?>) {
        check(preferences.commitChanges {
            fingerprints.forEach { (uuid, fingerprint) ->
                val key = "synced:$account:$book:$uuid"
                if (fingerprint == null) remove(key) else putString(key, fingerprint)
            }
        }) { "Cannot persist Sheets acknowledgement" }
    }

    fun fiscalSummaryFingerprint(account: String, book: String): String? =
        preferences.getString("fiscal-summary:$account:$book", null)

    fun recordFiscalSummaryFingerprint(account: String, book: String, fingerprint: String?) {
        val key = "fiscal-summary:$account:$book"
        check(preferences.commitChanges {
            if (fingerprint == null) remove(key) else putString(key, fingerprint)
        }) { "Cannot persist Sheets fiscal summary acknowledgement" }
    }

    fun clearFingerprints(account: String, book: String) {
        check(preferences.commitChanges {
            preferences.all.keys.filter { it.startsWith("synced:$account:$book:") }.forEach { remove(it) }
            remove("fiscal-summary:$account:$book")
        }) { "Cannot reset Sheets acknowledgements" }
    }

    fun isRecoveryPaused(account: String, book: String): Boolean = preferences.getBoolean("recovery-paused:$account:$book", false)
    fun setRecoveryPaused(account: String, book: String, paused: Boolean) {
        check(preferences.commitChanges { putBoolean("recovery-paused:$account:$book", paused) }) { "Cannot persist recovery state" }
    }

    fun getLegacySpreadsheetId(): String =
        preferences.getString(LEGACY_SPREADSHEET_ID_KEY, "").orEmpty()

    fun clearLegacySpreadsheetId() {
        preferences.edit { remove(LEGACY_SPREADSHEET_ID_KEY) }
    }

    companion object {
        const val PREFERENCES_NAME = com.gastos.storage.UserLocalDataRegistry.SHEETS_SYNC_PREFERENCES
        private const val ACCOUNT_SPREADSHEET_ID_PREFIX = "spreadsheet_id_account_"
        private const val LEGACY_SPREADSHEET_ID_KEY = "spreadsheet_id"

        internal fun getAccountPreferenceKey(accountId: String?, email: String?): String {
            val stableAccountId = accountId?.takeIf(String::isNotBlank)
                ?: email?.trim()?.lowercase(Locale.ROOT)?.takeIf(String::isNotBlank)
                ?: error("La cuenta Google no tiene un identificador estable")
            return "$ACCOUNT_SPREADSHEET_ID_PREFIX$stableAccountId"
        }
    }
}
