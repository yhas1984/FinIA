package com.gastos.repository

import com.gastos.domain.model.ProfileMode
import com.gastos.domain.model.UserProfileMode
import kotlinx.coroutines.flow.StateFlow

data class ManualEntryDefaults(
    val currency: String,
    val country: String,
    val profileMode: ProfileMode = ProfileMode.AUTONOMO
)

/** Reads persisted preferences once, without exposing credentials to an editor. */
interface ManualEntryDefaultsProvider {
    suspend fun manualEntryDefaults(): ManualEntryDefaults
}

/** Exposes the persisted Particular vs Autonomo selection reactively across feature modules. */
interface UserProfileModePreference {
    val userProfileMode: StateFlow<UserProfileMode?>
}
