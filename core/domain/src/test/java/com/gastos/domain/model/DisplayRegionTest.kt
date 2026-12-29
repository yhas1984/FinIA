package com.gastos.domain.model

import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class DisplayRegionTest {
    @Test fun changingLanguageKeepsSelectedCountryAndExplicitCurrencyAcrossReports() {
        val previous = DisplayRegion.country
        try {
            for ((code, currency) in mapOf("ES" to "EUR", "MX" to "MXN", "GB" to "GBP", "US" to "USD")) {
                DisplayRegion.country = code
                for (language in listOf("en", "es")) {
                    val locale = DisplayRegion.locale(Locale.forLanguageTag("$language-CA"))
                    assertEquals(Locale.forLanguageTag("$language-$code"), locale)
                    val formatter = moneyFormatter(currency, locale)
                    assertEquals(currency, formatter.currency?.currencyCode)
                    val text = formatter.format(1911.06)
                    assertEquals(formatMoney(1911.06, currency, locale), text)
                    assertEquals(1911.06, checkNotNull(formatter.parse(text)).toDouble(), 0.001)
                    assertEquals(code == "ES", DisplayRegion.canWorkIn(locale.country))
                }
            }
        } finally {
            DisplayRegion.country = previous
        }
    }

    @Test fun onlySpainOffersTheFiscalWorkspace() {
        for (code in Locale.getISOCountries()) {
            val role = UserProfileMode.workFor(code)
            assertEquals(if (code == "ES") UserProfileMode.AUTONOMO else UserProfileMode.NEGOCIO, role)
            assertTrue(role.allowsCountry(code))
            assertTrue(UserProfileMode.PARTICULAR.allowsCountry(code))
            assertEquals(code == "ES", UserProfileMode.AUTONOMO.allowsCountry(code))
            assertEquals(code != "ES", UserProfileMode.NEGOCIO.allowsCountry(code))
            assertEquals(role, UserProfileMode.fromStored(role.name))
        }
        assertEquals("VES", DisplayRegion.currencyFor("VE"))
    }

    @Test fun currenciesAndFiscalAvailabilityAreIndependent() {
        assertTrue(DisplayRegion.canWorkIn("ES"))
        Locale.getISOCountries().filterNot { it == "ES" }.forEach { assertFalse(DisplayRegion.canWorkIn(it)) }
        assertEquals("MXN", DisplayRegion.currencyFor("MX"))
        assertEquals("JPY", DisplayRegion.currencyFor("JP"))
        assertEquals("EUR", DisplayRegion.currencyFor("FR"))
    }

    @Test fun formatsMexicoAndCurrenciesWithZeroAndThreeFractionDigits() {
        assertTrue(formatMoney(11350.0, "MXN", Locale.forLanguageTag("es-MX")).contains("11,350.00"))
        assertFalse(formatMoney(132.0, "JPY", Locale.US).contains(".00"))
        assertTrue(formatMoney(1.235, "KWD", Locale.US).contains("1.235"))
    }

    @Test fun suggestionsMergeBilingualLabelsWithoutRemovingCustomOnes() {
        val suggestions = TransactionCategories.availableCategories(TransactionCategories.defaultExpenseCategories,
            listOf("Food", "Alimentación y supermercado", "Mercado local"))
        assertEquals(1, suggestions.count { it == "Alimentación" })
        assertFalse("Food" in suggestions)
        assertTrue("Mercado local" in suggestions)
    }
}
