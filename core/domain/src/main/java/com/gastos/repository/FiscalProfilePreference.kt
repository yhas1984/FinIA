package com.gastos.repository

import kotlinx.coroutines.flow.StateFlow

/**
 * Fiscal profile for the generated workbook. It is intentionally independent from the sheet
 * locale and only becomes ES_AUTONOMO when the user chose Spain and the profile is Autónomo.
 */
interface FiscalProfilePreference {
    val fiscalProfile: StateFlow<String>
}
