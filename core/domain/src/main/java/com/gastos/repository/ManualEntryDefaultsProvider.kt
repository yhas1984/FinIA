package com.gastos.repository

import com.gastos.domain.model.ProfileMode

data class ManualEntryDefaults(
    val currency: String,
    val country: String,
    val profileMode: ProfileMode = ProfileMode.AUTONOMO
)

/** Reads persisted preferences once, without exposing credentials to an editor. */
interface ManualEntryDefaultsProvider {
    suspend fun manualEntryDefaults(): ManualEntryDefaults
}
