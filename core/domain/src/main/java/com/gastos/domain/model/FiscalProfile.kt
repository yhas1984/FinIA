package com.gastos.domain.model

/** Whether a document belongs to the economic activity or to personal finances. */
enum class FiscalActivity {
    BUSINESS,
    PERSONAL,
    UNKNOWN
}

/** Whether the VAT on an expense is deductible for the activity. */
enum class VatDeductible {
    YES,
    NO,
    UNKNOWN
}

/** Distinguishes an explicit 0 % withholding from an unknown withholding. */
enum class WithholdingState {
    KNOWN,
    UNKNOWN
}
