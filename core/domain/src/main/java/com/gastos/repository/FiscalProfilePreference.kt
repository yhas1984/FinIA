package com.gastos.repository

import com.gastos.domain.model.UserProfileMode
import kotlinx.coroutines.flow.StateFlow

/**
 * Fiscal profile for the generated workbook. It does not depend on the sheet locale.
 *
 * Spain wins through the selected fiscal country, the Play distribution country or, when
 * Play is unknown, the Autónomo profile. Particular is always GENERIC.
 */
interface FiscalProfilePreference {
    val fiscalProfile: StateFlow<String>

    companion object {
        const val ES_AUTONOMO = "ES_AUTONOMO"
        const val GENERIC = "GENERIC"

        /**
         * Mirrors the silent 2.0 gate: selected fiscal country > Play country > profile.
         * Play can be null on emulators or sideloads; Autónomo then keeps the 2.0 workbook.
         */
        fun value(
            playCountry: String?,
            fiscalCountry: String?,
            countryChosen: Boolean,
            profile: UserProfileMode?
        ): String {
            if (profile == UserProfileMode.PARTICULAR) return GENERIC
            if (countryChosen) return if (fiscalCountry.equals("ES", ignoreCase = true)) ES_AUTONOMO else GENERIC
            if (!playCountry.isNullOrBlank()) {
                return if (playCountry.equals("ES", ignoreCase = true)) ES_AUTONOMO else GENERIC
            }
            return when (profile) {
                UserProfileMode.AUTONOMO, null -> ES_AUTONOMO
                UserProfileMode.PARTICULAR -> GENERIC
            }
        }
    }
}
