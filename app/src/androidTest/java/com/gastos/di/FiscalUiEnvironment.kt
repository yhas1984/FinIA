package com.gastos.di

import androidx.test.platform.app.InstrumentationRegistry
import com.gastos.domain.model.UserProfileMode
import com.gastos.feature.settings.AppSettings
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.rules.ExternalResource

/** Fiscal UI tests must not inherit a non-Spanish personal region from another scenario. */
class FiscalUiEnvironment : ExternalResource() {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val repository get() = EntryPointAccessors.fromApplication(context, ChatHistoryTestEntryPoint::class.java)
        .settingsRepository()
    private var previous: AppSettings? = null

    override fun before() {
        org.junit.Assume.assumeTrue(context.packageName == "com.gastos.ingresos.uitest.dev")
        runBlocking {
            previous = repository.settings.first()
            repository.updateDefaultCountry("ES")
        }
    }

    override fun after() {
        val saved = previous ?: return
        runBlocking {
            repository.updateUserProfileMode(UserProfileMode.PARTICULAR)
            repository.updateDefaultCountry(saved.defaultCountry)
            repository.updateDefaultCurrency(saved.defaultCurrency)
            repository.updateUserProfileMode(saved.userProfileMode ?: UserProfileMode.PARTICULAR)
            repository.updateGeminiApiKey(saved.geminiApiKey)
        }
    }
}
