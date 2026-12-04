package com.gastos

/**
 * Un arranque normal (sin extra) limpia el override QA; solo un intent explícito
 * con `force_reform` lo fija, y solo en builds debug.
 */
internal fun reformOverrideForIntent(
    hasExtra: Boolean,
    extraValue: Boolean,
    isDebug: Boolean
): Boolean? = when {
    !isDebug -> null
    hasExtra -> extraValue
    else -> null
}
