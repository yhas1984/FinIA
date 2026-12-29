package com.gastos.feature.settings

import android.content.Context
import com.gastos.storage.LedgerSlot
import com.gastos.domain.model.DisplayRegion
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import com.gastos.repository.CurrencyPreference
import com.gastos.repository.BackupSettingsProvider
import com.gastos.repository.DashboardLayout
import com.gastos.repository.DashboardLayoutPreference
import com.gastos.repository.FloatingButtonEdge
import com.gastos.repository.FloatingButtonIds
import com.gastos.repository.FloatingButtonPosition
import com.gastos.repository.FloatingButtonPositionPreference
import com.gastos.repository.RestorableSettings
import kotlinx.coroutines.flow.first
import com.gastos.domain.model.ProfileMode
import com.gastos.domain.model.SpanishFiscalSetup
import com.gastos.domain.model.UserProfileMode
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "finai_settings")

const val BUSINESS_NAME_LIMIT: Int = 60

data class AppSettings(
    val budget: Double? = null,
    val geminiApiKey: String = "",
    val systemInstructions: String = "",
    val defaultCurrency: String = "EUR",
    val defaultCountry: String = "ES",
    /** true solo si el usuario eligió país; las instalaciones antiguas conservan ES sin marcar. */
    val defaultCountryChosen: Boolean = false,
    /** País resuelto por Play; null si Play no respondió. */
    val playCountry: String? = null,
    val darkMode: String = "system",
    val isPro: Boolean = false,
    val remindersEnabled: Boolean = false,
    val remindersPerDay: Int = 1,
    val userProfileMode: UserProfileMode? = null,
    val businessName: String? = null,
    val otherSpaceMode: UserProfileMode? = null,
    val otherBusinessName: String? = null,
    val profileMode: ProfileMode = ProfileMode.AUTONOMO,
    val onboardingSeen: Boolean = false,
    /** Aviso de primera vez del FAB de Inicio; solo se muestra en el tema 2.0. */
    val assistantFabOnboardingSeen: Boolean = false,
    val firstExpenseSavedShown: Boolean = false,
    val firstIncomeSavedShown: Boolean = false,
    val pendingPaywall: Boolean = false,
    val paywallShown: Boolean = false,
    val firstExportCompleted: Boolean = false,
    val calendarRowEnabled: Boolean = true,
    val proWaitlistEmail: String? = null,
    val geminiConsentV1: Boolean = false,
    val geminiConsentAcceptedAt: String? = null,
    /** Situación fiscal declarada. Vacía (confirmedAt null) = libro genérico. */
    val fiscalSetup: SpanishFiscalSetup = SpanishFiscalSetup()
)

@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val secureStorage: SecureStorage
) : CurrencyPreference, com.gastos.repository.FiscalCountryPreference,
    com.gastos.repository.ManualEntryDefaultsProvider,
    BackupSettingsProvider,
    DashboardLayoutPreference,
    FloatingButtonPositionPreference,
    com.gastos.repository.UserProfileModePreference,
    com.gastos.repository.FiscalProfilePreference,
    com.gastos.repository.AiConsentProvider {

    /** Legacy Personal installations stored ES even before a region was ever chosen. */
    private fun effectiveCountry(prefs: Preferences): String {
        val stored = prefs[Keys.DEFAULT_COUNTRY] ?: "ES"
        if (prefs[Keys.DEFAULT_COUNTRY_CHOSEN] == true || stored != "ES" ||
            UserProfileMode.fromStored(prefs[Keys.USER_PROFILE_MODE]) != UserProfileMode.PARTICULAR) return stored
        return prefs[Keys.PLAY_COUNTRY]?.takeIf { it in java.util.Locale.getISOCountries() } ?: stored
    }

    private fun effectiveMode(prefs: Preferences): UserProfileMode? {
        val mode = UserProfileMode.fromStored(prefs[Keys.USER_PROFILE_MODE])
        return if (mode == UserProfileMode.AUTONOMO &&
            !DisplayRegion.canWorkIn(prefs[Keys.DEFAULT_COUNTRY] ?: "ES")) UserProfileMode.PARTICULAR else mode
    }

    /** Only initialize an empty slot. An existing ledger always retains its identity and region. */
    suspend fun openOtherSpace(businessName: String? = null): Boolean {
        val destination = LedgerSlot.current.other
        var ready = false
        context.dataStore.edit { prefs ->
            val mode = effectiveMode(prefs) ?: return@edit
            val country = effectiveCountry(prefs)
            val roleKey = stringPreferencesKey(destination.nameFor("user_profile_mode"))
            val countryKey = stringPreferencesKey(destination.nameFor("default_country"))
            val currencyKey = stringPreferencesKey(destination.nameFor("default_currency"))
            val existing = UserProfileMode.fromStored(prefs[roleKey])
            if (prefs[roleKey] == null) {
                val target = if (mode == UserProfileMode.PARTICULAR) UserProfileMode.workFor(country)
                    else UserProfileMode.PARTICULAR
                prefs[roleKey] = target.name
                prefs[countryKey] = country
                prefs[booleanPreferencesKey(destination.nameFor("default_country_chosen"))] = true
                prefs[currencyKey] = prefs[Keys.DEFAULT_CURRENCY] ?: DisplayRegion.currencyFor(country) ?: "EUR"
                if (target == UserProfileMode.NEGOCIO) {
                    prefs.setBusinessName(destination, businessName)
                }
            } else {
                if (existing == null || !existing.allowsCountry(prefs[countryKey] ?: "ES")) return@edit
                if ((existing == UserProfileMode.PARTICULAR) == (mode == UserProfileMode.PARTICULAR)) return@edit
            }
            prefs[Keys.USER_PROFILE_MODE] = mode.name
            prefs[booleanPreferencesKey(destination.nameFor("onboarding_seen"))] = true
            ready = true
        }
        return ready && kotlinx.coroutines.withContext(Dispatchers.IO) { LedgerSlot.selectForNextLaunch(context) }
    }

    private fun MutablePreferences.setBusinessName(slot: LedgerSlot, value: String?) {
        val key = stringPreferencesKey(slot.nameFor("business_name"))
        val name = value?.trim().orEmpty()
        require(name.length <= BUSINESS_NAME_LIMIT && name.none(Char::isISOControl))
        if (name.isBlank()) remove(key) else this[key] = name
    }

    suspend fun renameBusiness(name: String) {
        context.dataStore.edit { prefs ->
            check(effectiveMode(prefs) == UserProfileMode.NEGOCIO)
            prefs.setBusinessName(LedgerSlot.current, name)
        }
    }

    suspend fun startSpace(mode: UserProfileMode, country: String, currency: String, businessName: String? = null) {
        require(country in java.util.Locale.getISOCountries() && currency in com.gastos.domain.model.SUPPORTED_CURRENCIES)
        require(mode.allowsCountry(country))
        context.dataStore.edit { prefs ->
            check(prefs[Keys.USER_PROFILE_MODE] == null)
            prefs[Keys.DEFAULT_COUNTRY] = country
            prefs[Keys.DEFAULT_COUNTRY_CHOSEN] = true
            prefs[Keys.DEFAULT_CURRENCY] = currency
            prefs[Keys.USER_PROFILE_MODE] = mode.name
            if (mode == UserProfileMode.NEGOCIO) prefs.setBusinessName(LedgerSlot.current, businessName)
            prefs[Keys.ONBOARDING_SEEN] = true
        }
    }

    override suspend fun manualEntryDefaults(): com.gastos.repository.ManualEntryDefaults {
        val preferences = context.dataStore.data.first()
        val userMode = effectiveMode(preferences)
        val mode = userMode?.toProfileMode() ?: ProfileMode.AUTONOMO
        return com.gastos.repository.ManualEntryDefaults(
            currency = preferences[Keys.DEFAULT_CURRENCY] ?: "EUR",
            country = effectiveCountry(preferences),
            profileMode = mode
        )
    }

    // Scope propio para stateIn (el repo es un @Singleton a nivel app).
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private object Keys {
        val SYSTEM_INSTRUCTIONS = stringPreferencesKey(LedgerSlot.file("system_instructions"))
        val DEFAULT_CURRENCY = stringPreferencesKey(LedgerSlot.file("default_currency"))
        val DEFAULT_COUNTRY = stringPreferencesKey(LedgerSlot.file("default_country"))
        val DEFAULT_COUNTRY_CHOSEN = booleanPreferencesKey(LedgerSlot.file("default_country_chosen"))
        val PLAY_COUNTRY = stringPreferencesKey("play_country")
        val DARK_MODE = stringPreferencesKey("dark_mode")
        val DASHBOARD_WIDGET_ORDER = stringPreferencesKey(LedgerSlot.file("dashboard_widget_order"))
        val DASHBOARD_HIDDEN_WIDGETS = stringPreferencesKey(LedgerSlot.file("dashboard_hidden_widgets"))
        val FLOATING_BUTTON_POSITIONS = stringPreferencesKey("floating_button_positions")
        val REMINDERS_ENABLED = booleanPreferencesKey("reminders_enabled")
        val REMINDERS_PER_DAY = intPreferencesKey("reminders_per_day")
        val USER_PROFILE_MODE = stringPreferencesKey(LedgerSlot.file("user_profile_mode"))
        val BUSINESS_NAME = stringPreferencesKey(LedgerSlot.file("business_name"))
        val OTHER_MODE = stringPreferencesKey(LedgerSlot.current.other.nameFor("user_profile_mode"))
        val OTHER_NAME = stringPreferencesKey(LedgerSlot.current.other.nameFor("business_name"))
        val ONBOARDING_SEEN = booleanPreferencesKey(LedgerSlot.file("onboarding_seen"))
        val ASSISTANT_FAB_ONBOARDING_SEEN = booleanPreferencesKey("assistant_fab_onboarding_seen")
        val ASSISTANT_FAB_ONBOARDING_MIGRATED = booleanPreferencesKey("assistant_fab_onboarding_migrated")
        val FIRST_EXPENSE_SAVED_SHOWN = booleanPreferencesKey(LedgerSlot.file("first_expense_saved_shown"))
        val FIRST_INCOME_SAVED_SHOWN = booleanPreferencesKey(LedgerSlot.file("first_income_saved_shown"))
        val PENDING_PAYWALL = booleanPreferencesKey("pending_paywall")
        val PAYWALL_SHOWN = booleanPreferencesKey("paywall_shown")
        val FIRST_EXPORT_COMPLETED = booleanPreferencesKey(LedgerSlot.file("first_export_completed"))
        val CALENDAR_ROW_ENABLED = booleanPreferencesKey(LedgerSlot.file("calendar_row_enabled"))
        val PRO_WAITLIST_EMAIL = stringPreferencesKey("pro_waitlist_email")
        val GEMINI_CONSENT_V1 = booleanPreferencesKey("gemini_consent_v1")
        val GEMINI_CONSENT_ACCEPTED_AT = stringPreferencesKey("gemini_consent_accepted_at")
        val FISCAL_SETUP_JSON = stringPreferencesKey(LedgerSlot.file("fiscal_setup_json"))
        val FISCAL_SETUP_NOTICE_SEEN = booleanPreferencesKey(LedgerSlot.file("fiscal_setup_notice_seen"))
    }

    /**
     * Flujo combinado: datos no sensibles de DataStore + datos sensibles
     * de EncryptedSharedPreferences (SecureStorage).
     *
     * La API key se observa con [SecureStorage.observeString] (NO con un
     * flow one-shot) para que al guardarla se re-emita al instante y el
     * AIService se reconfigure sin reiniciar la app.
     */
    val settings: Flow<AppSettings> = combine(
        context.dataStore.data,
        secureStorage.observeString(SecureStorage.KEY_GEMINI_API_KEY)
    ) { preferences, geminiKey ->
        val hiddenRaw = (preferences[Keys.DASHBOARD_HIDDEN_WIDGETS] ?: "").split(",").filter { it.isNotBlank() }.toSet()
        val calendarVisibleDefault = "calendar" !in hiddenRaw
        AppSettings(
            budget = preferences[budgetKey(preferences[Keys.DEFAULT_CURRENCY] ?: "EUR")],
            geminiApiKey = geminiKey,
            systemInstructions = preferences[Keys.SYSTEM_INSTRUCTIONS] ?: "",
            defaultCurrency = preferences[Keys.DEFAULT_CURRENCY] ?: "EUR",
            defaultCountry = effectiveCountry(preferences),
            defaultCountryChosen = preferences[Keys.DEFAULT_COUNTRY_CHOSEN] ?: false,
            playCountry = preferences[Keys.PLAY_COUNTRY]?.takeIf { it.isNotBlank() },
            darkMode = preferences[Keys.DARK_MODE] ?: "system",
            remindersEnabled = preferences[Keys.REMINDERS_ENABLED] ?: false,
            remindersPerDay = (preferences[Keys.REMINDERS_PER_DAY] ?: 1).coerceIn(1, 2),
            userProfileMode = effectiveMode(preferences),
            businessName = preferences[Keys.BUSINESS_NAME].takeIf { effectiveMode(preferences) == UserProfileMode.NEGOCIO },
            otherSpaceMode = UserProfileMode.fromStored(preferences[Keys.OTHER_MODE]),
            otherBusinessName = preferences[Keys.OTHER_NAME],
            profileMode = effectiveMode(preferences)?.toProfileMode()
                ?: ProfileMode.AUTONOMO,
            onboardingSeen = preferences[Keys.ONBOARDING_SEEN] ?: false,
            assistantFabOnboardingSeen = preferences[Keys.ASSISTANT_FAB_ONBOARDING_SEEN] ?: false,
            firstExpenseSavedShown = preferences[Keys.FIRST_EXPENSE_SAVED_SHOWN] ?: false,
            firstIncomeSavedShown = preferences[Keys.FIRST_INCOME_SAVED_SHOWN] ?: false,
            pendingPaywall = preferences[Keys.PENDING_PAYWALL] ?: false,
            paywallShown = preferences[Keys.PAYWALL_SHOWN] ?: false,
            firstExportCompleted = preferences[Keys.FIRST_EXPORT_COMPLETED] ?: false,
            calendarRowEnabled = preferences[Keys.CALENDAR_ROW_ENABLED] ?: calendarVisibleDefault,
            proWaitlistEmail = preferences[Keys.PRO_WAITLIST_EMAIL],
            geminiConsentV1 = preferences[Keys.GEMINI_CONSENT_V1] ?: false,
            geminiConsentAcceptedAt = preferences[Keys.GEMINI_CONSENT_ACCEPTED_AT],
            fiscalSetup = readFiscalSetup(preferences[Keys.FISCAL_SETUP_JSON])
        )
    }

    /**
     * Moneda por defecto como StateFlow (reactivo y con .value síncrono)
     * para que otros módulos conviertan importes vía [CurrencyPreference].
     * Debe ir DESPUÉS de `settings` (orden de inicialización de Kotlin).
     */
    override val defaultCurrency: kotlinx.coroutines.flow.StateFlow<String> =
        settings.map { it.defaultCurrency }
            .stateIn(repoScope, SharingStarted.Eagerly, "EUR")

    /**
     * País fiscal por defecto como StateFlow, por el mismo motivo que la moneda: el informe de IVA
     * debe recalcularse solo cuando el usuario cambia de país, sin salir y volver a entrar.
     */
    override val defaultCountry: kotlinx.coroutines.flow.StateFlow<String> =
        settings.map { it.defaultCountry }
            .stateIn(repoScope, SharingStarted.Eagerly, "ES")

    override val fiscalProfile: kotlinx.coroutines.flow.StateFlow<String> =
        settings.map { current ->
            com.gastos.repository.FiscalProfilePreference.value(
                profile = current.userProfileMode,
                setup = current.fiscalSetup
            )
        // Only the first emission is UNKNOWN: it preserves the workbook's stored profile until
        // DataStore and the explicit fiscal setup have resolved.
        }.stateIn(repoScope, SharingStarted.Eagerly, "UNKNOWN")

    override val fiscalSetup: kotlinx.coroutines.flow.StateFlow<SpanishFiscalSetup> =
        settings.map { it.fiscalSetup }
            .stateIn(repoScope, SharingStarted.Eagerly, SpanishFiscalSetup())

    override suspend fun saveFiscalSetup(setup: SpanishFiscalSetup) {
        context.dataStore.edit { preferences ->
            val annual = setup.withHistoryFrom(readFiscalSetup(preferences[Keys.FISCAL_SETUP_JSON]))
            preferences[Keys.FISCAL_SETUP_JSON] = fiscalSetupJson.encodeToString(SpanishFiscalSetup.serializer(), annual)
        }
    }

    /** Aviso único tras actualizar: se marca la primera vez que se muestra. */
    override suspend fun fiscalSetupNoticeSeen(): Boolean =
        context.dataStore.data.first()[Keys.FISCAL_SETUP_NOTICE_SEEN] ?: false

    override suspend fun markFiscalSetupNoticeSeen() {
        context.dataStore.edit { it[Keys.FISCAL_SETUP_NOTICE_SEEN] = true }
    }

    override val userProfileMode: kotlinx.coroutines.flow.StateFlow<UserProfileMode?> =
        settings.map { it.userProfileMode }
            .stateIn(repoScope, SharingStarted.Eagerly, null)

    suspend fun updateProWaitlistEmail(email: String) {
        context.dataStore.edit { it[Keys.PRO_WAITLIST_EMAIL] = email }
    }

    override suspend fun hasConsent(): Boolean =
        context.dataStore.data.first()[Keys.GEMINI_CONSENT_V1] ?: false

    override suspend fun setConsent(accepted: Boolean) {
        context.dataStore.edit { preferences ->
            if (accepted) {
                preferences[Keys.GEMINI_CONSENT_V1] = true
                preferences[Keys.GEMINI_CONSENT_ACCEPTED_AT] = java.time.Instant.now().toString()
            } else {
                preferences.remove(Keys.GEMINI_CONSENT_V1)
                preferences.remove(Keys.GEMINI_CONSENT_ACCEPTED_AT)
            }
        }
    }

    suspend fun updateGeminiApiKey(apiKey: String) {
        secureStorage.putString(SecureStorage.KEY_GEMINI_API_KEY, apiKey)
    }

    /**
     * Borrado local solicitado al eliminar cuenta: clave BYOK, instrucciones, consentimiento
     * de IA, perfil/fiscalidad, lista de espera, moneda, país, tema, recordatorios, onboarding
     * y posición del FAB. No toca datos del sistema ni archivos externos al sandbox.
     */
    suspend fun clearSensitiveUserData() {
        secureStorage.remove(SecureStorage.KEY_GEMINI_API_KEY)
        context.dataStore.edit { preferences ->
            preferences.asMap().keys.filter { it.name.startsWith("second_") || it.name.startsWith("monthly_budget_") }.forEach { preferences.remove(it) }
            listOf("user_profile_mode", "default_country", "default_currency", "system_instructions",
                "fiscal_setup_json").forEach { preferences.remove(stringPreferencesKey(it)) }
            preferences.remove(Keys.SYSTEM_INSTRUCTIONS)
            preferences.remove(Keys.GEMINI_CONSENT_V1)
            preferences.remove(Keys.GEMINI_CONSENT_ACCEPTED_AT)
            preferences.remove(Keys.USER_PROFILE_MODE)
            preferences.remove(Keys.FISCAL_SETUP_JSON)
            preferences.remove(Keys.FISCAL_SETUP_NOTICE_SEEN)
            preferences.remove(Keys.PRO_WAITLIST_EMAIL)
            preferences.remove(Keys.PLAY_COUNTRY)
            preferences.remove(Keys.DEFAULT_COUNTRY_CHOSEN)
            preferences.remove(Keys.DEFAULT_COUNTRY)
            preferences.remove(Keys.DEFAULT_CURRENCY)
            preferences.remove(Keys.DARK_MODE)
            preferences.remove(Keys.REMINDERS_ENABLED)
            preferences.remove(Keys.REMINDERS_PER_DAY)
            preferences.remove(Keys.ONBOARDING_SEEN)
            preferences.remove(Keys.ASSISTANT_FAB_ONBOARDING_SEEN)
            preferences.remove(Keys.ASSISTANT_FAB_ONBOARDING_MIGRATED)
            preferences.remove(Keys.FLOATING_BUTTON_POSITIONS)
        }
    }

    suspend fun updateSystemInstructions(instructions: String) {
        context.dataStore.edit { preferences ->
            preferences[Keys.SYSTEM_INSTRUCTIONS] = instructions
        }
    }

    private fun budgetKey(currency: String) = doublePreferencesKey(LedgerSlot.file("monthly_budget_$currency"))

    suspend fun saveBudget(currency: String, amount: Double?) {
        require(amount == null || amount.isFinite() && amount > 0)
        context.dataStore.edit { prefs ->
            if (amount == null) prefs.remove(budgetKey(currency)) else prefs[budgetKey(currency)] = amount
        }
    }

    suspend fun updateDefaultCurrency(currency: String) {
        context.dataStore.edit { preferences ->
            preferences[Keys.DEFAULT_CURRENCY] = currency
        }
    }

    suspend fun updateDefaultCountry(country: String) {
        require(country in java.util.Locale.getISOCountries())
        context.dataStore.edit { preferences ->
            if (effectiveMode(preferences)?.allowsCountry(country) == false) return@edit
            effectiveMode(preferences)?.let { preferences[Keys.USER_PROFILE_MODE] = it.name }
            preferences[Keys.DEFAULT_COUNTRY] = country
            preferences[Keys.DEFAULT_COUNTRY_CHOSEN] = true
        }
    }

    /** Play country resolved by the silent gate; null means Play did not answer. */
    suspend fun updatePlayCountry(country: String?) {
        context.dataStore.edit { preferences ->
            val normalized = country?.trim()?.uppercase()?.takeIf { it.isNotBlank() }
            if (normalized == null) preferences.remove(Keys.PLAY_COUNTRY)
            else preferences[Keys.PLAY_COUNTRY] = normalized
        }
    }

    suspend fun updateDarkMode(mode: String) {
        context.dataStore.edit { preferences ->
            preferences[Keys.DARK_MODE] = mode
        }
    }

    suspend fun updateRemindersEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[Keys.REMINDERS_ENABLED] = enabled
        }
    }

    suspend fun updateRemindersPerDay(count: Int) {
        val normalized = count.coerceIn(1, 2)
        context.dataStore.edit { preferences ->
            preferences[Keys.REMINDERS_PER_DAY] = normalized
        }
    }

    suspend fun updateUserProfileMode(mode: UserProfileMode) {
        context.dataStore.edit { preferences ->
            preferences[Keys.USER_PROFILE_MODE] = mode.name
        }
    }

    suspend fun updateProfileMode(mode: ProfileMode) {
        val mapped = when (mode) {
            ProfileMode.PERSONAL -> UserProfileMode.PARTICULAR
            ProfileMode.AUTONOMO -> UserProfileMode.AUTONOMO
        }
        updateUserProfileMode(mapped)
    }

    suspend fun markOnboardingSeen() {
        context.dataStore.edit { preferences ->
            preferences[Keys.ONBOARDING_SEEN] = true
        }
    }

    /** Aviso único del FAB del asistente; no se repite por instalación. */
    suspend fun markAssistantFabOnboardingSeen() {
        context.dataStore.edit { preferences ->
            preferences[Keys.ASSISTANT_FAB_ONBOARDING_SEEN] = true
        }
    }

    /**
     * Instalaciones existentes (ya onboarded) no reciben el aviso nuevo: si el FAB se movió,
     * la burbuja fija no apuntaría a él. Las instalaciones nuevas sí lo ven una vez.
     */
    suspend fun migrateAssistantFabOnboarding() {
        context.dataStore.edit { preferences ->
            if (preferences[Keys.ASSISTANT_FAB_ONBOARDING_MIGRATED] == true) return@edit
            if (preferences[Keys.ONBOARDING_SEEN] == true) {
                preferences[Keys.ASSISTANT_FAB_ONBOARDING_SEEN] = true
            }
            preferences[Keys.ASSISTANT_FAB_ONBOARDING_MIGRATED] = true
        }
    }

    suspend fun markFirstExpenseSavedShown() {
        context.dataStore.edit { preferences ->
            preferences[Keys.FIRST_EXPENSE_SAVED_SHOWN] = true
        }
    }

    suspend fun markFirstIncomeSavedShown() {
        context.dataStore.edit { preferences ->
            preferences[Keys.FIRST_INCOME_SAVED_SHOWN] = true
        }
    }

    suspend fun setPendingPaywall(pending: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[Keys.PENDING_PAYWALL] = pending
        }
    }

    suspend fun markPaywallShown() {
        context.dataStore.edit { preferences ->
            preferences[Keys.PENDING_PAYWALL] = false
            preferences[Keys.PAYWALL_SHOWN] = true
        }
    }

    suspend fun markFirstExportCompleted() {
        context.dataStore.edit { preferences ->
            preferences[Keys.FIRST_EXPORT_COMPLETED] = true
        }
    }

    suspend fun updateCalendarRowEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[Keys.CALENDAR_ROW_ENABLED] = enabled
        }
    }

    // ---- Distribución del Dashboard ----

    override val dashboardLayout: Flow<DashboardLayout> = context.dataStore.data.map { preferences ->
        DashboardLayout(
            widgetOrder = (preferences[Keys.DASHBOARD_WIDGET_ORDER] ?: "")
                .split(",").filter { it.isNotBlank() },
            hiddenWidgets = (preferences[Keys.DASHBOARD_HIDDEN_WIDGETS] ?: "")
                .split(",").filter { it.isNotBlank() }.toSet()
        )
    }

    override suspend fun updateDashboardLayout(layout: DashboardLayout) {
        context.dataStore.edit { preferences ->
            if (layout.widgetOrder.isEmpty()) {
                preferences.remove(Keys.DASHBOARD_WIDGET_ORDER)
            } else {
                preferences[Keys.DASHBOARD_WIDGET_ORDER] = layout.widgetOrder.joinToString(",")
            }
            if (layout.hiddenWidgets.isEmpty()) {
                preferences.remove(Keys.DASHBOARD_HIDDEN_WIDGETS)
            } else {
                preferences[Keys.DASHBOARD_HIDDEN_WIDGETS] = layout.hiddenWidgets.joinToString(",")
            }
        }
    }

    // ---- Posiciones de botones flotantes ----

    override val floatingButtonPositions: Flow<Map<String, FloatingButtonPosition>> =
        context.dataStore.data.map { preferences ->
            decodeFloatingButtonPositions(preferences[Keys.FLOATING_BUTTON_POSITIONS].orEmpty())
        }

    override suspend fun updateFloatingButtonPosition(id: String, position: FloatingButtonPosition) {
        if (id !in FloatingButtonIds.all) return
        context.dataStore.edit { preferences ->
            val current = decodeFloatingButtonPositions(
                preferences[Keys.FLOATING_BUTTON_POSITIONS].orEmpty()
            )
            preferences[Keys.FLOATING_BUTTON_POSITIONS] = encodeFloatingButtonPositions(
                current + (id to position.normalized())
            )
        }
    }

    override suspend fun replaceFloatingButtonPositions(
        positions: Map<String, FloatingButtonPosition>
    ) {
        context.dataStore.edit { preferences ->
            val encoded = encodeFloatingButtonPositions(positions)
            if (encoded.isEmpty()) {
                preferences.remove(Keys.FLOATING_BUTTON_POSITIONS)
            } else {
                preferences[Keys.FLOATING_BUTTON_POSITIONS] = encoded
            }
        }
    }

    override suspend fun ledgerMode(): UserProfileMode? = effectiveMode(context.dataStore.data.first())

    override suspend fun snapshotSettings(): RestorableSettings {
        val current = settings.first()
        val snapshot = context.dataStore.data.first()
        val budgets = com.gastos.domain.model.SUPPORTED_CURRENCIES.mapNotNull { code ->
            snapshot[budgetKey(code)]?.let { code to it }
        }.toMap()
        val layout = dashboardLayout.first()
        val fabPositions = floatingButtonPositions.first()
        return RestorableSettings(
            systemInstructions = current.systemInstructions,
            defaultCurrency = current.defaultCurrency,
            defaultCountry = current.defaultCountry,
            defaultCountryChosen = current.defaultCountryChosen,
            darkMode = current.darkMode,
            dashboardWidgetOrder = layout.widgetOrder,
            dashboardHiddenWidgets = layout.hiddenWidgets.toList(),
            floatingButtonPositions = fabPositions,
            ledgerRole = current.userProfileMode?.name,
            businessName = current.businessName,
            monthlyBudget = budgets[current.defaultCurrency],
            budgetsByCurrency = budgets,
            fiscalSetup = current.fiscalSetup
        )
    }

    override suspend fun restoreSettings(settings: RestorableSettings) {
        context.dataStore.edit { preferences ->
            settings.ledgerRole?.let { role ->
                val expected = requireNotNull(UserProfileMode.fromStored(role))
                require(expected.allowsCountry(settings.defaultCountry))
                val current = effectiveMode(preferences)
                require(current == null || expected == current)
                preferences[Keys.USER_PROFILE_MODE] = expected.name
                if (expected == UserProfileMode.NEGOCIO) preferences.setBusinessName(LedgerSlot.current, settings.businessName)
                preferences[Keys.ONBOARDING_SEEN] = true
            }
            val budgets = settings.budgetsByCurrency
            if (budgets != null) {
                val currencies = com.gastos.domain.model.SUPPORTED_CURRENCIES
                require(budgets.all { (code, amount) -> code in currencies && amount.isFinite() && amount > 0 })
                currencies.forEach { preferences.remove(budgetKey(it)) }
                budgets.forEach { (code, amount) -> preferences[budgetKey(code)] = amount }
            } else {
                val budget = settings.monthlyBudget
                if (budget != null && budget.isFinite() && budget > 0) preferences[budgetKey(settings.defaultCurrency)] = budget
                else preferences.remove(budgetKey(settings.defaultCurrency))
            }
            preferences[Keys.SYSTEM_INSTRUCTIONS] = settings.systemInstructions
            preferences[Keys.DEFAULT_CURRENCY] = settings.defaultCurrency
            val role = UserProfileMode.fromStored(preferences[Keys.USER_PROFILE_MODE])
            if (role == UserProfileMode.NEGOCIO) require(role.allowsCountry(settings.defaultCountry))
            preferences[Keys.DEFAULT_COUNTRY] = if (role == UserProfileMode.AUTONOMO) "ES" else settings.defaultCountry
            preferences[Keys.DEFAULT_COUNTRY_CHOSEN] = settings.defaultCountryChosen ?: false
            preferences[Keys.DARK_MODE] = settings.darkMode
            if (settings.dashboardWidgetOrder.isEmpty()) {
                preferences.remove(Keys.DASHBOARD_WIDGET_ORDER)
            } else {
                preferences[Keys.DASHBOARD_WIDGET_ORDER] = settings.dashboardWidgetOrder.joinToString(",")
            }
            if (settings.dashboardHiddenWidgets.isEmpty()) {
                preferences.remove(Keys.DASHBOARD_HIDDEN_WIDGETS)
            } else {
                preferences[Keys.DASHBOARD_HIDDEN_WIDGETS] = settings.dashboardHiddenWidgets.joinToString(",")
            }
            val fabPositions = encodeFloatingButtonPositions(settings.floatingButtonPositions)
            if (fabPositions.isEmpty()) {
                preferences.remove(Keys.FLOATING_BUTTON_POSITIONS)
            } else {
                preferences[Keys.FLOATING_BUTTON_POSITIONS] = fabPositions
            }
            if (settings.fiscalSetup == SpanishFiscalSetup()) {
                preferences.remove(Keys.FISCAL_SETUP_JSON)
            } else {
                preferences[Keys.FISCAL_SETUP_JSON] = fiscalSetupJson.encodeToString(
                    SpanishFiscalSetup.serializer(), settings.fiscalSetup
                )
            }
        }
    }

}

internal fun encodeFloatingButtonPositions(
    positions: Map<String, FloatingButtonPosition>
): String = positions
    .filterKeys { it in FloatingButtonIds.all }
    .toSortedMap()
    .entries
    .joinToString(";") { (id, position) ->
        val normalized = position.normalized()
        "$id|${normalized.edge.name}|${normalized.verticalFraction}"
    }

internal fun decodeFloatingButtonPositions(raw: String): Map<String, FloatingButtonPosition> = raw
    .split(';')
    .mapNotNull { encoded ->
        val parts = encoded.split('|')
        if (parts.size != 3) return@mapNotNull null
        val id = parts[0].takeIf { it in FloatingButtonIds.all } ?: return@mapNotNull null
        val edge = runCatching { FloatingButtonEdge.valueOf(parts[1]) }.getOrNull()
            ?: return@mapNotNull null
        val fraction = parts[2].toFloatOrNull()
            ?.takeIf { it.isFinite() }
            ?: return@mapNotNull null
        id to FloatingButtonPosition(edge, fraction).normalized()
    }
    .toMap()

private val fiscalSetupJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

private fun readFiscalSetup(raw: String?): SpanishFiscalSetup =
    raw?.takeIf { it.isNotBlank() }
        ?.let { runCatching { fiscalSetupJson.decodeFromString(SpanishFiscalSetup.serializer(), it) }.getOrNull() }
        ?: SpanishFiscalSetup()
