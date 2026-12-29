package com.gastos.feature.backup

import androidx.core.content.edit
import android.content.Context
import java.math.BigDecimal

/**
 * Entradas manuales del 303/130 por (año, trimestre). Viven en preferencias, nunca en celdas del
 * libro: una sincronización no puede sobrescribirlas ni leerlas de vuelta.
 */
class FiscalManualInputsStore(context: Context) {
    private val preferences = context.getSharedPreferences(com.gastos.storage.LedgerSlot.file(com.gastos.storage.UserLocalDataRegistry.FISCAL_MANUAL_INPUTS_PREFERENCES), Context.MODE_PRIVATE)

    fun get(year: Int, quarter: Int): FiscalManualInputs {
        val prefix = key(year, quarter)
        fun value(name: String): BigDecimal = runCatching {
            BigDecimal(preferences.getString("${prefix}_$name", "0") ?: "0")
        }.getOrDefault(BigDecimal.ZERO)
        // El flag distingue «sin tocar» (vacío/automático) de un 0 forzado. Los datos antiguos no
        // tienen flag: su «0» era el valor por defecto y debe seguir siendo automático.
        val previousForced = preferences.getBoolean("${prefix}_previous130_forced", false)
        return FiscalManualInputs(
            year = year,
            quarter = quarter,
            amortizations = value("amortizations"),
            hardToJustifyAdjustment = value("hard"),
            previous130Payments = if (quarter > 1 && previousForced) value("previous130") else null,
            vatCompensation = value("vatCompensation"),
            prior130NegativeBalance = if (quarter > 1) value("previousNegatives") else BigDecimal.ZERO
        )
    }

    fun save(inputs: FiscalManualInputs) {
        val prefix = key(inputs.year, inputs.quarter)
        val previous = inputs.previous130Payments.takeIf { inputs.quarter > 1 }
        preferences.edit {
            putString("${prefix}_amortizations", inputs.amortizations.toPlainString())
            remove("${prefix}_hard")
            putBoolean("${prefix}_previous130_forced", previous != null)
            putString("${prefix}_previous130", (previous ?: BigDecimal.ZERO).toPlainString())
            putString("${prefix}_vatCompensation", inputs.vatCompensation.toPlainString())
            putString("${prefix}_previousNegatives", if (inputs.quarter > 1) inputs.prior130NegativeBalance.toPlainString() else "0")
        }
    }

    private fun key(year: Int, quarter: Int) = "y${year}q$quarter"
}
