package com.gastos.feature.backup

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal

class FiscalManualInputsStoreTest {

    private fun memoryPrefs(initial: MutableMap<String, Any?> = mutableMapOf()): SharedPreferences {
        val prefs = mockk<SharedPreferences>()
        every { prefs.getString(any(), any()) } answers {
            val key = firstArg<String>()
            val default = secondArg<String?>()
            initial[key] as? String ?: default
        }
        every { prefs.getBoolean(any(), any()) } answers {
            val key = firstArg<String>()
            val default = secondArg<Boolean>()
            initial[key] as? Boolean ?: default
        }
        every { prefs.edit() } answers {
            val pending = initial.toMutableMap()
            mockk<SharedPreferences.Editor>(relaxed = true).also { editor ->
                every { editor.putString(any(), any()) } answers {
                    pending[firstArg()] = secondArg<String?>()
                    editor
                }
                every { editor.putBoolean(any(), any()) } answers {
                    pending[firstArg()] = secondArg<Boolean>()
                    editor
                }
                every { editor.apply() } answers {
                    initial.clear()
                    initial.putAll(pending)
                }
            }
        }
        return prefs
    }

    @Test
    fun `legacy zero without forced flag stays null while explicit zero sets previous130_forced`() {
        val raw = mutableMapOf<String, Any?>(
            "y2026q2_previous130" to "0"
        )
        val context = mockk<Context> {
            every { getSharedPreferences("finai_fiscal_manual_inputs", Context.MODE_PRIVATE) } returns memoryPrefs(raw)
        }
        val store = FiscalManualInputsStore(context)

        assertNull(store.get(2026, 2).previous130Payments)

        store.save(FiscalManualInputs(year = 2026, quarter = 2, previous130Payments = BigDecimal.ZERO))
        assertEquals(true, raw["y2026q2_previous130_forced"])
        assertEquals(BigDecimal.ZERO, store.get(2026, 2).previous130Payments)

        store.save(FiscalManualInputs(year = 2026, quarter = 2, previous130Payments = null))
        assertEquals(false, raw["y2026q2_previous130_forced"])
        assertNull(store.get(2026, 2).previous130Payments)
    }
}
