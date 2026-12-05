package com.gastos.feature.backup

import android.content.Context
import java.math.BigDecimal

/**
 * Entradas manuales del 303/130 por (año, trimestre). Viven en preferencias, nunca en celdas del
 * libro: una sincronización no puede sobrescribirlas ni leerlas de vuelta.
 */
class FiscalManualInputsStore(context: Context) {
    private val preferences = context.getSharedPreferences("finai_fiscal_manual_inputs", Context.MODE_PRIVATE)

    fun get(year: Int, quarter: Int): FiscalManualInputs {
        val prefix = key(year, quarter)
        fun value(name: String): BigDecimal = runCatching {
            BigDecimal(preferences.getString("${prefix}_$name", "0") ?: "0")
        }.getOrDefault(BigDecimal.ZERO)
        return FiscalManualInputs(
            year = year,
            quarter = quarter,
            amortizations = value("amortizations"),
            hardToJustify = value("hard"),
            previous130Payments = value("previous130"),
            vatCompensation = value("vatCompensation")
        )
    }

    fun save(inputs: FiscalManualInputs) {
        val prefix = key(inputs.year, inputs.quarter)
        preferences.edit()
            .putString("${prefix}_amortizations", inputs.amortizations.toPlainString())
            .putString("${prefix}_hard", inputs.hardToJustify.toPlainString())
            .putString("${prefix}_previous130", inputs.previous130Payments.toPlainString())
            .putString("${prefix}_vatCompensation", inputs.vatCompensation.toPlainString())
            .apply()
    }

    private fun key(year: Int, quarter: Int) = "y${year}q$quarter"
}
