package com.gastos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReformOverrideIntentTest {

    @Test
    fun `normal start clears a previous override`() {
        assertNull(reformOverrideForIntent(hasExtra = false, extraValue = true, isDebug = true))
        assertNull(reformOverrideForIntent(hasExtra = false, extraValue = false, isDebug = true))
    }

    @Test
    fun `explicit extra applies in debug only`() {
        assertEquals(true, reformOverrideForIntent(hasExtra = true, extraValue = true, isDebug = true))
        assertEquals(false, reformOverrideForIntent(hasExtra = true, extraValue = false, isDebug = true))
        assertNull(reformOverrideForIntent(hasExtra = true, extraValue = true, isDebug = false))
    }
}
