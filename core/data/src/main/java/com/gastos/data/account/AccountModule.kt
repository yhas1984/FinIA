package com.gastos.data.account

import com.gastos.repository.AccountAuthRepository
import com.gastos.repository.AccountSessionStore
import com.gastos.repository.AccountSubscriptionRepository
import com.gastos.repository.AiSessionProvider
import com.gastos.repository.FinAiApiClient
import com.gastos.repository.LocalDataCleaner
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class AccountModule {

    @Binds
    @Singleton
    abstract fun bindAccountAuthRepository(impl: FirebaseAccountAuthRepository): AccountAuthRepository

    @Binds
    @Singleton
    abstract fun bindFinAiApiClient(impl: FinAiApiClientImpl): FinAiApiClient

    @Binds
    @Singleton
    abstract fun bindAccountSessionStore(impl: DataStoreAccountSessionStore): AccountSessionStore

    @Binds
    @Singleton
    abstract fun bindAccountSubscriptionRepository(impl: AccountSubscriptionManager): AccountSubscriptionRepository

    @Binds
    @Singleton
    abstract fun bindAiSessionProvider(impl: AccountSubscriptionManager): AiSessionProvider

    @Binds
    @Singleton
    abstract fun bindLocalDataCleaner(impl: AndroidLocalDataCleaner): LocalDataCleaner
}
