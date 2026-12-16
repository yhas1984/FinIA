package com.gastos.review

/**
 * Registro de diálogos abiertos con una clave por instancia de pantalla. Cada pantalla usa su
 * propia clave (`remember { Any() }`) al notificar `(instanceKey, open)`. Al salir de composición
 * su `onDispose` solo elimina su propia clave, de modo que la pantalla saliente durante el
 * crossfade de `NavHost` no pisa el diálogo que haya abierto la entrante. El bloqueo se deriva
 * de que quede alguna clave activa.
 */
class DialogVisibilityTracker {
    private val activeKeys = mutableSetOf<Any>()

    fun update(instanceKey: Any, open: Boolean) {
        if (open) activeKeys.add(instanceKey) else activeKeys.remove(instanceKey)
    }

    fun hasOpenDialog(): Boolean = activeKeys.isNotEmpty()
}
