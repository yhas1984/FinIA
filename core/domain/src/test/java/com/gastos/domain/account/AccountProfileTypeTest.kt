package com.gastos.domain.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AccountProfileTypeTest {

    @Test
    fun `null local profile never becomes autonomo`() {
        assertNull(AccountProfileType.fromSettingsMode(null))
        assertNull(AccountProfileType.fromSettingsMode(""))
        assertNull(AccountProfileType.fromSettingsMode("desconocido"))
    }

    @Test
    fun `stored profile modes map without inventing a choice`() {
        assertEquals(AccountProfileType.PARTICULAR, AccountProfileType.fromSettingsMode("PARTICULAR"))
        assertEquals(AccountProfileType.AUTONOMO, AccountProfileType.fromSettingsMode("autonomo"))
    }
}
