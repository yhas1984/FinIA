package com.gastos.di

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import com.gastos.domain.model.UserProfileMode
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** Reproduce the input of the fiscal UI suite, changing only the country as a control. */
class RegionControl {
    @Test fun prepareSpanishControl() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        check(context.packageName == "com.gastos.ingresos.uitest.dev")
        val entry = EntryPointAccessors.fromApplication(context, ChatHistoryTestEntryPoint::class.java)
        val settings = entry.settingsRepository()
        runBlocking {
            settings.updateUserProfileMode(UserProfileMode.AUTONOMO)
            val before = settings.settings.first()
            settings.updateDefaultCountry("ES")
            val after = settings.settings.first()
            instrumentation.sendStatus(2, Bundle().apply {
                putString("audit", "before=${before.defaultCountry}/${before.userProfileMode} after=${after.defaultCountry}/${after.userProfileMode}")
            })
            check(after.defaultCountry == "ES")
        }
    }
}
