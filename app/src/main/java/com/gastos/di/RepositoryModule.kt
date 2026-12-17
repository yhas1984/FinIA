package com.gastos.di

import com.gastos.repository.*
import com.gastos.repository.impl.*
import com.gastos.feature.settings.SettingsRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindInvoiceRepository(impl: InvoiceRepositoryImpl): InvoiceRepository

    @Binds
    @Singleton
    abstract fun bindProductRepository(impl: ProductRepositoryImpl): ProductRepository

    @Binds
    @Singleton
    abstract fun bindIncomeRepository(impl: IncomeRepositoryImpl): IncomeRepository



    @Binds
    @Singleton
    abstract fun bindCountryFiscalConfigRepository(impl: CountryFiscalConfigRepositoryImpl): CountryFiscalConfigRepository

    @Binds
    @Singleton
    abstract fun bindExchangeRateProvider(impl: ExchangeRateProviderImpl): ExchangeRateProvider

    @Binds
    @Singleton
    abstract fun bindChatMessageRepository(impl: ChatMessageRepositoryImpl): ChatMessageRepository

    @Binds
    @Singleton
    abstract fun bindBackupDataRepository(impl: BackupDataRepositoryImpl): BackupDataRepository

    @Binds
    @Singleton
    abstract fun bindBackupSettingsProvider(impl: SettingsRepository): BackupSettingsProvider

    @Binds
    @Singleton
    abstract fun bindDashboardLayoutPreference(impl: SettingsRepository): DashboardLayoutPreference

    @Binds
    @Singleton
    abstract fun bindFloatingButtonPositionPreference(impl: SettingsRepository): FloatingButtonPositionPreference

    @Binds
    @Singleton
    abstract fun bindInstallReferrerGateway(impl: com.gastos.data.attribution.PlayInstallReferrerGateway): com.gastos.domain.attribution.InstallReferrerGateway

    @Binds
    @Singleton
    abstract fun bindInstallAttributionStore(impl: com.gastos.data.attribution.DataStoreInstallAttributionStore): com.gastos.domain.attribution.InstallAttributionStore

    @Binds
    @Singleton
    abstract fun bindInAppReviewTracker(impl: com.gastos.data.review.DataStoreInAppReviewTracker): com.gastos.domain.review.InAppReviewTracker

    @Binds
    @Singleton
    abstract fun bindWidgetPromoStore(impl: com.gastos.data.widget.DataStoreWidgetPromoStore): com.gastos.domain.widget.WidgetPromoStore
}
