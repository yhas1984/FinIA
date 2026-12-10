package com.gastos

/** Qué debe hacer cada entrada de IA de Inicio cuando aún no hay clave ni suscripción. */
enum class HomeAiEntryAction { OPEN_CHAT, SHOW_JIT }

/** Decisión única del acceso a IA desde Inicio (FAB, asistente y escáner), fácil de testear. */
object HomeAiAccess {
    fun shouldOpenChat(byokKey: String?, hasManagedSubscription: Boolean): Boolean =
        !byokKey.isNullOrBlank() || hasManagedSubscription

    fun entryAction(byokKey: String?, hasManagedSubscription: Boolean): HomeAiEntryAction =
        if (shouldOpenChat(byokKey, hasManagedSubscription)) {
            HomeAiEntryAction.OPEN_CHAT
        } else {
            HomeAiEntryAction.SHOW_JIT
        }
}
