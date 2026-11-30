package com.gastos.domain.attribution

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallReferrerParserTest {

    @Test
    fun `parses all 13 canonical FinKitCampaign values`() {
        val expected = listOf(
            "cuanto_me_queda" to FinKitCampaign.CUANTO_ME_QUEDA,
            "cuota_autonomos" to FinKitCampaign.CUOTA_AUTONOMOS,
            "irpf" to FinKitCampaign.IRPF,
            "irpf_autonomos" to FinKitCampaign.IRPF_AUTONOMOS,
            "iva" to FinKitCampaign.IVA,
            "hipoteca" to FinKitCampaign.HIPOTECA,
            "modulos_2027" to FinKitCampaign.MODULOS_2027,
            "ayudas_autonomos" to FinKitCampaign.AYUDAS_AUTONOMOS,
            "finai" to FinKitCampaign.FINAI,
            "herramientas" to FinKitCampaign.HERRAMIENTAS,
            "novedades" to FinKitCampaign.NOVEDADES,
            "home" to FinKitCampaign.HOME,
            "unknown" to FinKitCampaign.UNKNOWN
        )
        assertEquals(13, FinKitCampaign.entries.size)
        expected.forEach { (slug, campaign) ->
            assertEquals(campaign, FinKitCampaign.fromRaw(slug))
            assertEquals(campaign, FinKitCampaign.fromRaw("  ${slug.uppercase()}  "))
        }
    }

    @Test
    fun `parses utm_content with origin suffix emitted by the web funnel`() {
        val raw = "utm_source=finkit&utm_medium=web&utm_campaign=iva&utm_content=iva__result_android~x"
        val parsed = InstallReferrerParser.parse(raw, clickTimestampSeconds = 10L, installBeginTimestampSeconds = 20L)

        assertNotNull(parsed)
        assertEquals(FinKitCampaign.IVA, parsed!!.campaign)
        assertEquals("iva__result_android", parsed.content)
        assertEquals("x", parsed.origin)
    }

    @Test
    fun `truncates slot but keeps origin when content exceeds 48 characters`() {
        val longSlot = "a".repeat(40)
        val raw = "utm_source=finkit&utm_medium=web&utm_campaign=iva&utm_content=$longSlot~telegram"
        val parsed = InstallReferrerParser.parse(raw, clickTimestampSeconds = 10L, installBeginTimestampSeconds = 20L)

        assertNotNull(parsed)
        assertEquals("telegram", parsed!!.origin)
        assertEquals(48 - 1 - "telegram".length, parsed.content!!.length)
        assertEquals(longSlot.take(48 - 1 - "telegram".length), parsed.content)
    }

    @Test
    fun `rejects malformed origin suffix parts`() {
        val badOrigin = "utm_source=finkit&utm_medium=web&utm_campaign=iva&utm_content=iva__result_android~<script>"
        val badSlot = "utm_source=finkit&utm_medium=web&utm_campaign=iva&utm_content=iva%20slot~x"
        val doubleSeparator = "utm_source=finkit&utm_medium=web&utm_campaign=iva&utm_content=a~b~c"

        listOf(badOrigin, badSlot, doubleSeparator).forEach { raw ->
            val parsed = InstallReferrerParser.parse(raw, 10L, 20L)
            assertNotNull(parsed)
            assertNull(parsed!!.content)
            assertNull(parsed.origin)
        }
    }

    @Test
    fun `rejects slot longer than 40 characters entirely`() {
        val raw = "utm_source=finkit&utm_medium=web&utm_campaign=iva&utm_content=${"a".repeat(41)}~x"
        val parsed = InstallReferrerParser.parse(raw, 10L, 20L)

        assertNotNull(parsed)
        assertNull(parsed!!.content)
        assertNull(parsed.origin)
    }

    @Test
    fun `rejects origin longer than 16 characters and hyphens`() {
        val tooLong = "utm_source=finkit&utm_medium=web&utm_campaign=iva&utm_content=iva__result_android~${"a".repeat(17)}"
        val withHyphen = "utm_source=finkit&utm_medium=web&utm_campaign=iva&utm_content=iva__result_android~news-feed"

        listOf(tooLong, withHyphen).forEach { raw ->
            val parsed = InstallReferrerParser.parse(raw, 10L, 20L)
            assertNotNull(parsed)
            assertNull(parsed!!.content)
            assertNull(parsed.origin)
        }
    }

    @Test
    fun `parses valid x to finkit_web referrer with allowlisted campaign`() {
        val raw = "utm_source=x&utm_medium=finkit_web&utm_campaign=cuota_autonomos&utm_content=hilo_tramos"
        val parsed = InstallReferrerParser.parse(raw, clickTimestampSeconds = 1700000100L, installBeginTimestampSeconds = 1700000200L)

        assertNotNull(parsed)
        assertEquals("x", parsed!!.source)
        assertEquals("finkit_web", parsed.medium)
        assertEquals(FinKitCampaign.CUOTA_AUTONOMOS, parsed.campaign)
        assertEquals("hilo_tramos", parsed.content)
        assertEquals(1700000100L, parsed.clickTimestampSeconds)
        assertEquals(1700000200L, parsed.installBeginTimestampSeconds)
        assertTrue(parsed.isFromFinKitEcosystem)
    }

    @Test
    fun `parses url encoded referrer string`() {
        val raw = "utm_source%3Dfinkit%26utm_medium%3Dweb%26utm_campaign%3Diva%26utm_content%3Daside"
        val parsed = InstallReferrerParser.parse(raw, clickTimestampSeconds = 10L, installBeginTimestampSeconds = 20L)

        assertNotNull(parsed)
        assertEquals("finkit", parsed!!.source)
        assertEquals("web", parsed.medium)
        assertEquals(FinKitCampaign.IVA, parsed.campaign)
        assertEquals("aside", parsed.content)
        assertTrue(parsed.isFromFinKitEcosystem)
    }

    @Test
    fun `rejects unknown source and unknown campaign outside allowlist`() {
        val raw = "utm_source=evil_tracker&utm_medium=cpc&utm_campaign=arbitrary_slug&utm_content=../../etc/passwd"
        val parsed = InstallReferrerParser.parse(raw, clickTimestampSeconds = 10L, installBeginTimestampSeconds = 20L)

        assertNull(parsed)
    }

    @Test
    fun `sanitizes unsafe content tokens while preserving valid FinKit source`() {
        val raw = "utm_source=finkit&utm_medium=unknown_med&utm_campaign=not_in_allowlist&utm_content=<script>alert(1)</script>"
        val parsed = InstallReferrerParser.parse(raw, clickTimestampSeconds = 10L, installBeginTimestampSeconds = 20L)

        assertNotNull(parsed)
        assertEquals("finkit", parsed!!.source)
        assertNull(parsed.medium)
        assertEquals(FinKitCampaign.UNKNOWN, parsed.campaign)
        assertNull(parsed.content)
        assertTrue(parsed.isFromFinKitEcosystem)
    }

    @Test
    fun `returns null on blank or null referrer`() {
        assertNull(InstallReferrerParser.parse(null, 0L, 0L))
        assertNull(InstallReferrerParser.parse("", 0L, 0L))
        assertNull(InstallReferrerParser.parse("   ", 0L, 0L))
    }

    @Test
    fun `autonomo calculator flag distinguishes calculator campaigns from generic ones`() {
        assertTrue(FinKitCampaign.CUOTA_AUTONOMOS.isAutonomoCalculator)
        assertTrue(FinKitCampaign.IVA.isAutonomoCalculator)
        assertTrue(FinKitCampaign.IRPF.isAutonomoCalculator)
        assertTrue(FinKitCampaign.IRPF_AUTONOMOS.isAutonomoCalculator)
        assertFalse(FinKitCampaign.HIPOTECA.isAutonomoCalculator)
        assertFalse(FinKitCampaign.FINAI.isAutonomoCalculator)
        assertFalse(FinKitCampaign.HERRAMIENTAS.isAutonomoCalculator)
        assertFalse(FinKitCampaign.HOME.isAutonomoCalculator)
        assertFalse(FinKitCampaign.NOVEDADES.isAutonomoCalculator)
        assertFalse(FinKitCampaign.UNKNOWN.isAutonomoCalculator)
    }
}
