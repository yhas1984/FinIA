@file:Suppress("DEPRECATION")

package com.gastos.feature.backup

import android.content.Context
import android.content.SharedPreferences
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SheetsLinkStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val preferences: SharedPreferences =
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun writerId(): String = synchronized(this) {
        preferences.getString("writer_installation_id", null) ?: java.util.UUID.randomUUID().toString().also {
            check(preferences.edit().putString("writer_installation_id", it).commit()) { "Cannot persist writer identity" }
        }
    }

    fun getSpreadsheetId(account: GoogleSignInAccount): String {
        val id = preferences.getString(getAccountPreferenceKey(account.id, account.email), "").orEmpty()
        if (id.isNotBlank()) preferences.edit().putString("last_account_key", getAccountPreferenceKey(account.id, account.email))
            .putString("last_workbook", id).apply()
        return id
    }

    fun setSpreadsheetId(account: GoogleSignInAccount, spreadsheetId: String) {
        check(preferences.edit()
            .putString(getAccountPreferenceKey(account.id, account.email), spreadsheetId)
            .putString("last_account_key", getAccountPreferenceKey(account.id, account.email))
            .putString("last_workbook", spreadsheetId)
            .remove(creationKey(account))
            .commit()) { "Cannot persist Sheets link" }
    }

    private fun creationKey(account: GoogleSignInAccount): String = "creating:" + getAccountPreferenceKey(account.id, account.email)
    fun pendingCreation(account: GoogleSignInAccount): String? = preferences.getString(creationKey(account), null)
    fun recordCreation(account: GoogleSignInAccount, token: String?) {
        check(preferences.edit().putString(creationKey(account), token).commit()) { "Cannot persist Sheets creation" }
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
        val editor = preferences.edit()
        fingerprints.forEach { (uuid, fingerprint) ->
            val key = "synced:$account:$book:$uuid"
            if (fingerprint == null) editor.remove(key) else editor.putString(key, fingerprint)
        }
        check(editor.commit()) { "Cannot persist Sheets acknowledgement" }
    }

    fun fiscalSummaryFingerprint(account: String, book: String): String? =
        preferences.getString("fiscal-summary:$account:$book", null)

    fun recordFiscalSummaryFingerprint(account: String, book: String, fingerprint: String?) {
        val key = "fiscal-summary:$account:$book"
        val editor = preferences.edit()
        if (fingerprint == null) editor.remove(key) else editor.putString(key, fingerprint)
        check(editor.commit()) { "Cannot persist Sheets fiscal summary acknowledgement" }
    }

    fun clearFingerprints(account: String, book: String) {
        val editor = preferences.edit()
        preferences.all.keys.filter { it.startsWith("synced:$account:$book:") }.forEach(editor::remove)
        editor.remove("fiscal-summary:$account:$book")
        check(editor.commit()) { "Cannot reset Sheets acknowledgements" }
    }

    fun isRecoveryPaused(account: String, book: String): Boolean = preferences.getBoolean("recovery-paused:$account:$book", false)
    fun setRecoveryPaused(account: String, book: String, paused: Boolean) {
        check(preferences.edit().putBoolean("recovery-paused:$account:$book", paused).commit()) { "Cannot persist recovery state" }
    }

    fun getLegacySpreadsheetId(): String =
        preferences.getString(LEGACY_SPREADSHEET_ID_KEY, "").orEmpty()

    fun clearLegacySpreadsheetId() {
        preferences.edit().remove(LEGACY_SPREADSHEET_ID_KEY).apply()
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
