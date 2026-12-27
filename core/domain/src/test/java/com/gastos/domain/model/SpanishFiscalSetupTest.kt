package com.gastos.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpanishFiscalSetupTest {
    private val common = SpanishFiscalSetup(
        country = "ES",
        territory = FiscalTerritory.COMUN,
        indirectTerritory = FiscalTerritory.COMUN,
        contributorType = FiscalContributorType.AUTONOMO_PF,
        activity = FiscalActivityType.PROFESIONAL,
        irpfRegime = IrpfRegime.ED_SIMPLIFICADA,
        vatRegime = VatRegime.GENERAL,
        exempt130By70 = false,
        confirmedAt = 1L
    )

    @Test fun `common autónomo ED general enables 303 and 130`() {
        assertTrue(common.supports303)
        assertTrue(common.supports130)
        assertNull(common.modelWarning())
    }

    @Test fun `without explicit confirmation nothing is enabled`() {
        val unanswered = common.copy(confirmedAt = null)
        assertFalse(unanswered.supports303)
        assertFalse(unanswered.supports130)
        assertTrue(unanswered.modelWarning()!!.contains("Confirma"))
    }

    @Test fun `non common territories go generic with a specific warning`() {
        listOf(
            FiscalTerritory.CANARIAS to "IGIC",
            FiscalTerritory.CEUTA to "IPSI",
            FiscalTerritory.MELILLA to "IPSI",
            FiscalTerritory.BIZKAIA to "foral",
            FiscalTerritory.GIPUZKOA to "foral",
            FiscalTerritory.ALAVA to "foral",
            FiscalTerritory.NAVARRA to "foral"
        ).forEach { (territory, expected) ->
            val setup = common.copy(territory = territory, indirectTerritory = territory)
            assertFalse(territory.name, setup.supports303)
            assertFalse(territory.name, setup.supports130)
            assertTrue(territory.name, setup.modelWarning()!!.contains(expected))
        }
    }

    @Test fun `IRPF and indirect territory must match common`() {
        val mismatch = common.copy(indirectTerritory = FiscalTerritory.CANARIAS)
        assertFalse(mismatch.supports303)
        assertFalse(mismatch.supports130)
    }

    @Test fun `70 percent exemption only removes 130 for professionals`() {
        val professional = common.copy(exempt130By70 = true)
        assertTrue(professional.supports303)
        assertFalse(professional.supports130)
        assertTrue(professional.modelWarning()!!.contains("solo el 303"))

        val empresarial = common.copy(activity = FiscalActivityType.EMPRESARIAL, exempt130By70 = true)
        assertTrue(empresarial.supports303)
        assertTrue(empresarial.supports130)

        val mixta = common.copy(activity = FiscalActivityType.MIXTA, exempt130By70 = true)
        assertTrue(mixta.supports303)
        assertFalse(mixta.supports130)
    }

    @Test fun `ED normal also enables both models`() {
        val normal = common.copy(irpfRegime = IrpfRegime.ED_NORMAL)
        assertTrue(normal.supports303)
        assertTrue(normal.supports130)
    }

    @Test fun `modules disable both models and go generic`() {
        val modules = common.copy(irpfRegime = IrpfRegime.MODULOS)
        assertFalse(modules.supports303)
        assertFalse(modules.supports130)
        assertTrue(modules.modelWarning()!!.contains("131"))
    }

    @Test fun `non general VAT regimes disable both models`() {
        listOf(
            VatRegime.SIMPLIFICADO, VatRegime.RECARGO, VatRegime.REAGP,
            VatRegime.CRITERIO_CAJA, VatRegime.REDA
        ).forEach { regime ->
            val setup = common.copy(vatRegime = regime)
            assertFalse(regime.name, setup.supports303)
            assertFalse(regime.name, setup.supports130)
            assertTrue(regime.name, setup.modelWarning() != null)
        }
    }

    @Test fun `agricultural activity keeps 303 and disables 130`() {
        val agricultural = common.copy(activity = FiscalActivityType.AGRICOLA)
        assertTrue(agricultural.supports303)
        assertFalse(agricultural.supports130)
        assertTrue(agricultural.modelWarning()!!.contains("agrícola"))

        val mixed = common.copy(activity = FiscalActivityType.MIXTA)
        assertTrue(mixed.supports303)
        assertFalse(mixed.supports130)
    }

    @Test fun `special operations that the MVP cannot file disable both`() {
        listOf(
            SpecialOperation.INTRACOMUNITARIA, SpecialOperation.EXPORTACION, SpecialOperation.ISP,
            SpecialOperation.OSS, SpecialOperation.PRORRATA, SpecialOperation.CLIENTES_FUERA_ESPANA
        ).forEach { operation ->
            val setup = common.copy(specialOperations = listOf(operation))
            assertFalse(operation.name, setup.supports303)
            assertFalse(operation.name, setup.supports130)
            assertTrue(operation.name, setup.modelWarning()!!.contains("no se calculan"))
        }
    }

    @Test fun `0 percent and exempt art 20 do not disable the block`() {
        val withNormalOperations = common.copy(
            specialOperations = listOf(SpecialOperation.CERO_GRAVADO, SpecialOperation.EXENTAS_ART20)
        )
        assertTrue(withNormalOperations.supports303)
        assertTrue(withNormalOperations.supports130)
    }

    @Test fun `2027 requires confirmed reference data and disables 303`() {
        val nextYear = common.copy(year = 2027)
        assertFalse(nextYear.supports303)
        assertFalse(nextYear.supports130)
        assertTrue(nextYear.modelWarning()!!.contains("2025"))
        assertTrue(nextYear.copy(turnover2025 = ReferenceTurnover.NO_ACTIVITY).supports130)
    }

    @Test fun `2027 ordinary rates require the correct 2025 band and census choice`() {
        val next = common.copy(year = 2027)
        val small = next.copy(turnover2025 = ReferenceTurnover.BELOW_85000)
        assertFalse(small.supports130)
        assertFalse(small.copy(fullRefund2025 = true).supports130)
        assertFalse(small.copy(fullRefund2025 = false).supports130)
        assertEquals(19, small.copy(fullRefund2025 = false, specialPayment036 = false).rate130)
        val medium = next.copy(turnover2025 = ReferenceTurnover.FROM_85000_TO_249999)
        assertFalse(medium.supports130)
        assertFalse(medium.copy(specialPayment036 = true).supports130)
        assertEquals(19, medium.copy(specialPayment036 = false).rate130)
        assertEquals(20, next.copy(turnover2025 = ReferenceTurnover.AT_LEAST_250000).rate130)
        assertFalse(next.copy(year = 2028).supportsAnyModel)
    }

    @Test fun `year change clears tax inputs and never nests earlier snapshots`() {
        val first = common.copy(previousYearNetIncome = 8_500.0, exempt130By70 = true)
        val draft = first.draftForYear(2027)
        assertNull(draft.previousYearNetIncome)
        assertNull(draft.exempt130By70)
        assertFalse(draft.isConfirmed)
        val next = draft.copy(confirmedAt = 2L, exempt130By70 = false, turnover2025 = ReferenceTurnover.NO_ACTIVITY)
            .withHistoryFrom(first)
        assertEquals(first, next.forYear(2026))
        assertEquals(first, next.draftForYear(2026).withHistoryFrom(next).copy(history = emptyMap()))
        assertTrue(next.draftForYear(2026).withHistoryFrom(next).forYear(2027)!!.history.isEmpty())
    }

    @Test fun `particular and societies are outside the model block`() {
        listOf(FiscalContributorType.PARTICULAR, FiscalContributorType.SOCIEDAD, FiscalContributorType.ENTIDAD_ATRIBUCION)
            .forEach { contributor ->
                val setup = common.copy(contributorType = contributor)
                assertFalse(contributor.name, setup.supports303)
                assertFalse(contributor.name, setup.supports130)
            }
    }
}
