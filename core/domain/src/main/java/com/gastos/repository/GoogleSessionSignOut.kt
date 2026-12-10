package com.gastos.repository

/** Cierra la sesión de Google de Sheets/Drive; Firebase Auth se cierra por su cuenta. */
interface GoogleSessionSignOut {
    fun signOut()
}
