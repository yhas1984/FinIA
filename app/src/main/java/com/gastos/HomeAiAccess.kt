package com.gastos

/** Decisión única del acceso a IA desde Inicio (FAB y escáner), fácil de testear. */
object HomeAiAccess {
    fun shouldOpenChat(byokKey: String?, hasManagedSubscription: Boolean): Boolean =
        !byokKey.isNullOrBlank() || hasManagedSubscription
}
