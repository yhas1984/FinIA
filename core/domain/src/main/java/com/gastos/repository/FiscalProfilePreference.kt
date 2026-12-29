package com.gastos.repository

import com.gastos.domain.model.SpanishFiscalSetup
import com.gastos.domain.model.UserProfileMode
import kotlinx.coroutines.flow.StateFlow

/**
 * Fiscal profile for the generated workbook. It does not depend on the sheet locale.
 *
 * The Spanish block is a second gate on top of the 2.0 design gate: only an explicit setup
 * (territory, contributor, IRPF and VAT regime) can enable 303/130. Play, language, currency
 * or the country of the documents never confirm the territory.
 */
interface FiscalProfilePreference {
    val fiscalProfile: StateFlow<String>
    val fiscalSetup: StateFlow<SpanishFiscalSetup>

    /** Read the persisted ledger independently of fiscal setup and display language. */
    suspend fun ledgerMode(): UserProfileMode? = null

    suspend fun saveFiscalSetup(setup: SpanishFiscalSetup)

    /** Aviso único en Trimestres; las implementaciones persistidas lo sobreescriben. */
    suspend fun fiscalSetupNoticeSeen(): Boolean = true

    suspend fun markFiscalSetupNoticeSeen() {}

    companion object {
        const val ES_AUTONOMO = "ES_AUTONOMO"
        const val GENERIC = "GENERIC"

        /** Spain + at least one supported model. Particular is always GENERIC. */
        fun value(profile: UserProfileMode?, setup: SpanishFiscalSetup): String {
            if (profile != null && profile != UserProfileMode.AUTONOMO) return GENERIC
            return if (setup.country.equals("ES", ignoreCase = true) && setup.supportsAnyModel) ES_AUTONOMO
            else GENERIC
        }
    }
}
