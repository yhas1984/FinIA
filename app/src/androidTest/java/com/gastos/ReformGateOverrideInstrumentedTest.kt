package com.gastos

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gastos.domain.reform.ReformGate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReformGateOverrideInstrumentedTest {

    @After
    fun clearOverride() {
        ReformGate.setDebugOverride(null, isDebug = true)
    }

    @Test
    fun forceTrueAppliesAndNormalStartResetsTheOverride() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ActivityScenario.launch<MainActivity>(
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_FORCE_REFORM, true)
        ).use {
            assertEquals(true, ReformGate.debugOverrideValue())
        }

        ActivityScenario.launch<MainActivity>(
            Intent(context, MainActivity::class.java)
        ).use {
            assertNull(ReformGate.debugOverrideValue())
        }
    }
}
