package com.gastos.feature.settings.di

import com.gastos.feature.settings.BillingManager
import com.gastos.feature.settings.SettingsRepository
import com.gastos.repository.CurrencyPreference
import com.gastos.repository.PremiumStatusProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * Expone el estado Premium (BillingManager) como [PremiumStatusProvider]
 * para que otros módulos (p. ej. :feature:backup) puedan limitar
 * funciones de pago sin depender de :feature:settings.
 */
@Module
@InstallIn(SingletonComponent::class)
object PremiumStatusModule {

    @Provides
    fun providePremiumStatusProvider(billingManager: BillingManager): PremiumStatusProvider =
        billingManager

    @Provides
    fun provideCurrencyPreference(repo: SettingsRepository): CurrencyPreference = repo
    @Provides
    fun provideFiscalCountryPreference(repo: SettingsRepository): com.gastos.repository.FiscalCountryPreference = repo
    @Provides
    fun provideManualEntryDefaults(repo: SettingsRepository): com.gastos.repository.ManualEntryDefaultsProvider = repo

    @Provides
    fun provideUserProfileModePreference(repo: SettingsRepository): com.gastos.repository.UserProfileModePreference = repo

    @Provides
    fun provideFiscalProfilePreference(repo: SettingsRepository): com.gastos.repository.FiscalProfilePreference = repo

    @Provides
    fun provideAiConsentProvider(repo: SettingsRepository): com.gastos.repository.AiConsentProvider = repo

    @Provides
    fun provideAccountPurchaseProvider(billingManager: BillingManager): com.gastos.repository.AccountPurchaseProvider =
        billingManager

    @Provides
    fun provideAiIncludedFeatureFlag(): com.gastos.domain.onboarding.AiIncludedFeatureFlag =
        com.gastos.domain.onboarding.DefaultAiIncludedFeatureFlag
}
