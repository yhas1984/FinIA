package com.gastos.feature.backup

/** Fiscal profile stored in the workbook appProperties, independent of the sheet locale. */
internal enum class SheetsFiscalProfile(val appValue: String) {
    GENERIC("GENERIC"),
    ES_AUTONOMO("ES_AUTONOMO");

    companion object {
        fun fromValue(value: String?): SheetsFiscalProfile = entries.firstOrNull { it.appValue == value } ?: GENERIC
    }
}
