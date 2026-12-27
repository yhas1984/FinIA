package com.gastos

/** The scanner and its widget require AI. Local spending questions are always available. */
object HomeAiAccess {
    fun canScan(byokKey: String?, hasManagedSubscription: Boolean): Boolean =
        !byokKey.isNullOrBlank() || hasManagedSubscription
}
