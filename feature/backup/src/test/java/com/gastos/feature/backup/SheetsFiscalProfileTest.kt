package com.gastos.feature.backup

import com.gastos.domain.model.*
import com.gastos.repository.ExchangeRateProvider
import com.gastos.repository.FiscalProfilePreference
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetsFiscalProfileTest {
    private val conversion = SheetsSchema.ConversionSnapshot("EUR", SheetsSchema.LocaleCode.ES, object : ExchangeRateProvider {
        override val rates = MutableStateFlow(mapOf("EUR" to 1.0))
        override val lastUpdated = MutableStateFlow<Long?>(null)
        override suspend fun refresh() = Unit
        override fun convert(amount: Double, from: String, to: String): Double? =
            if (from.equals(to, ignoreCase = true)) amount else null
    })
    private val invoice = Invoice(
        fecha = 1_700_000_000_000, proveedor = "Proveedor", tipo = InvoiceType.GASTO,
        total = 1_060.0, baseImponible = 1_000.0, cuotaIva = 210.0, ivaPercent = 21.0, irpfPercent = 15.0,
        nifEmisor = "B00000000", nifReceptor = "B12345678", documentKind = InvoiceDocumentKind.COMPLETA,
        activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
        withholdingState = WithholdingState.KNOWN, vatDeductible = VatDeductible.YES,
        taxes = listOf(
            DocumentTax("IVA", 21.0, 1_000.0, 210.0, TaxTreatment.TAXABLE, TaxEffect.CHARGE),
            DocumentTax("IRPF", 15.0, 1_000.0, 150.0, TaxTreatment.TAXABLE, TaxEffect.WITHHOLDING)
        )
    )
    private val income = Income(
        fecha = 1_700_000_000_000, concepto = "Cliente", monto = 1_060.0,
        totalDevengado = 1_210.0, totalNeto = 1_060.0, ivaPercent = 21.0, irpfPercent = 15.0,
        activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
        withholdingState = WithholdingState.KNOWN,
        evidence = DocumentEvidence(ScannedDocument(kind = "factura_emitida", recipientTaxId = "B12345678")),
        taxes = invoice.taxes
    )

    @Test fun `ES profile appends exactly the agreed income columns`() {
        val headers = SheetsSchema.ingresosHeaders(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals(listOf("Base imponible", "IVA %", "Cuota IVA", "Retención IRPF (€)", "NIF cliente"), headers.drop(28).take(5))
        assertEquals("Importe cobrado", headers[2])
        assertEquals(37, headers.size)
        assertEquals("Número de factura emitida", headers[33])
        val generic = SheetsSchema.ingresosHeaders(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.GENERIC)
        assertEquals(28, generic.size)
    }

    @Test fun `ES profile appends exactly the agreed received-invoice columns`() {
        val headers = SheetsSchema.recibidasHeaders(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals(listOf("Retención IRPF (€)", "Actividad o personal", "IVA deducible (sí/no)", "Trimestre"), headers.drop(30).take(4))
        assertEquals("Total del documento (a pagar)", headers[10])
        assertEquals(39, headers.size)
        assertEquals("Gasto IRPF (€)", headers[38])
        assertEquals(30, SheetsSchema.recibidasHeaders(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.GENERIC).size)
    }

    @Test fun `ES invoice row separates base quota and withholding`() {
        val row = SheetsSchema.expenseRow(invoice, conversion, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals(1_000.0, row[5])
        assertEquals(21.0, row[6])
        assertEquals(210.0, row[7])
        assertEquals(15.0, row[9])
        assertEquals(150.0, row[30])
        assertEquals("Actividad", row[31])
        assertEquals("Sí", row[32])
    }

    @Test fun `ES income row uses recipient tax id and never issuer tax id`() {
        val row = SheetsSchema.incomeRow(income, conversion, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals(1_000.0, row[28])
        assertEquals(21.0, row[29])
        assertEquals(210.0, row[30])
        assertEquals(150.0, row[31])
        assertEquals("B12345678", row[32])
    }

    @Test fun `payroll and legacy issuer-only income leave customer NIF empty`() {
        val payroll = income.copy(evidence = DocumentEvidence(ScannedDocument(kind = "nomina", issuerTaxId = "B00000000", recipientTaxId = "B12345678")))
        assertEquals("", SheetsSchema.incomeRow(payroll, conversion, SheetsFiscalProfile.ES_AUTONOMO)[32])
        val legacy = income.copy(evidence = DocumentEvidence(ScannedDocument(kind = "factura_emitida", issuerTaxId = "B00000000")))
        assertEquals("", SheetsSchema.incomeRow(legacy, conversion, SheetsFiscalProfile.ES_AUTONOMO)[32])
    }

    @Test fun `unknown treatment keeps migrated base rate and quota`() {
        val unknown = invoice.copy(vatTreatment = TaxTreatment.UNKNOWN, withholdingState = WithholdingState.UNKNOWN, taxes = emptyList())
        val row = SheetsSchema.expenseRow(unknown, conversion, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals(1_000.0, row[5])
        assertEquals(21.0, row[6])
        assertEquals(210.0, row[7])
        assertEquals("", row[9])
        assertEquals("", row[30])
        assertEquals("Actividad", row[31])
        assertEquals("Sin identificar", row[32])
    }

    @Test fun `new invoice with 21 percent and unknown treatment keeps its amounts`() {
        val fresh = invoice.copy(vatTreatment = TaxTreatment.UNKNOWN, activityScope = FiscalActivity.UNKNOWN,
            withholdingState = WithholdingState.UNKNOWN, taxes = emptyList(), vatDeductible = VatDeductible.UNKNOWN)
        val row = SheetsSchema.expenseRow(fresh, conversion, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals(1_000.0, row[5])
        assertEquals(21.0, row[6])
        assertEquals(210.0, row[7])
        assertEquals("Sin clasificar", row[31])
        assertEquals("Sin identificar", row[32])
    }

    @Test fun `unknown treatment without amounts keeps the existing columns blank`() {
        val blank = invoice.copy(vatTreatment = TaxTreatment.UNKNOWN, taxes = emptyList(),
            baseImponible = null, cuotaIva = null, ivaPercent = null, withholdingState = WithholdingState.UNKNOWN)
        val row = SheetsSchema.expenseRow(blank, conversion, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals("", row[5])
        assertEquals("", row[6])
        assertEquals("", row[7])
        val incomeBlank = income.copy(vatTreatment = TaxTreatment.UNKNOWN, taxes = emptyList(), ivaPercent = 0.0, evidence = null)
        val incomeRow = SheetsSchema.incomeRow(incomeBlank, conversion, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals("", incomeRow[28])
        assertEquals("", incomeRow[29])
        assertEquals("", incomeRow[30])
    }

    @Test fun `unknown income keeps its known tax breakdown`() {
        val unknown = income.copy(vatTreatment = TaxTreatment.UNKNOWN, taxes = emptyList(), ivaPercent = 21.0,
            evidence = DocumentEvidence(ScannedDocument(taxBase = 1_000.0, vatAmount = 210.0)))
        val row = SheetsSchema.incomeRow(unknown, conversion, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals(1_000.0, row[28])
        assertEquals(21.0, row[29])
        assertEquals(210.0, row[30])
    }

    @Test fun `unknown row infers the rate from base and quota like the VAT summary`() {
        for (declared in listOf<Double?>(null, 0.0)) {
            val unknown = invoice.copy(vatTreatment = TaxTreatment.UNKNOWN, taxes = emptyList(), ivaPercent = declared)
            val row = SheetsSchema.expenseRow(unknown, conversion, SheetsFiscalProfile.ES_AUTONOMO)
            assertEquals(21.0, row[6])
            val component = VatSummaryCalculator.manualComponents(1_000.0, 210.0, declared).taxable.single()
            assertEquals(java.math.BigDecimal("21.00"), component.rate)
        }
    }

    @Test fun `GENERIC row keeps the current shape and values`() {
        val row = SheetsSchema.expenseRow(invoice, conversion)
        assertEquals(30, row.size)
        assertEquals(1_000.0, row[5])
        assertEquals(21.0, row[6])
        assertEquals(210.0, row[7])
        assertTrue(row[8] == "")
    }

    @Test fun `phase A canonical header renames the old alias in place`() {
        val definition = ManagedSheet("Ingresos", listOf("Importe cobrado", "UUID"), 0)
        val plan = SheetsWorkbookPlan(definition, SheetSnapshot(1, "Ingresos", listOf(listOf("Importe", "UUID"))))
        assertEquals(listOf(0, 1), plan.columns)
        plan.put(1, 0, 10.0)
        val header = plan.finish().mapNotNull { it.updateCells }.first { it.start.rowIndex == 0 }
            .rows.single().getValues()[0].userEnteredValue.stringValue
        assertEquals("Importe cobrado", header)
    }

    @Test fun `phase A total header renames the legacy total in place`() {
        val definition = ManagedSheet("Recibidas", listOf("Total del documento (a pagar)", "UUID"), 1)
        val plan = SheetsWorkbookPlan(definition, SheetSnapshot(1, "Recibidas", listOf(listOf("Total del documento", "UUID"))))
        assertEquals(listOf(0, 1), plan.columns)
        val header = plan.finish().mapNotNull { it.updateCells }.first { it.start.rowIndex == 0 }
            .rows.single().getValues()[0].userEnteredValue.stringValue
        assertEquals("Total del documento (a pagar)", header)
    }

    @Test fun `fiscal profile headers are not added to generic definitions`() {
        val generic = managedSheetDefinitions(SheetsSchema.LocaleCode.ES)
        val fiscal = managedSheetDefinitions(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals(28, generic[1].headers.size)
        assertEquals(37, fiscal[1].headers.size)
        assertEquals("yyyy-mm-dd", generic[1].datePattern)
        assertEquals("dd/MM/yyyy", fiscal[1].datePattern)
    }

    @Test fun `multiple VAT rates leave the rate blank with a Varios marker`() {
        val taxes = listOf(
            DocumentTax("IVA 21", 21.0, 100.0, 21.0, TaxTreatment.TAXABLE, TaxEffect.CHARGE),
            DocumentTax("IVA 10", 10.0, 100.0, 10.0, TaxTreatment.TAXABLE, TaxEffect.CHARGE),
            DocumentTax("IVA 4", 4.0, 100.0, 4.0, TaxTreatment.TAXABLE, TaxEffect.CHARGE)
        )
        val expense = invoice.copy(taxes = taxes, ivaPercent = 21.0)
        assertEquals("Varios", SheetsSchema.expenseRow(expense, conversion, SheetsFiscalProfile.ES_AUTONOMO)[6])
        val income21 = income.copy(taxes = taxes, ivaPercent = 21.0)
        assertEquals("Varios", SheetsSchema.incomeRow(income21, conversion, SheetsFiscalProfile.ES_AUTONOMO)[29])
        val single = income.copy(taxes = listOf(taxes.first()), ivaPercent = 21.0)
        assertEquals(21.0, SheetsSchema.incomeRow(single, conversion, SheetsFiscalProfile.ES_AUTONOMO)[29])
    }

    @Test fun `deductible VAT is forced no for personal and exempt records`() {
        val personal = invoice.copy(activityScope = FiscalActivity.PERSONAL, vatDeductible = VatDeductible.YES)
        assertEquals("No", SheetsSchema.expenseRow(personal, conversion, SheetsFiscalProfile.ES_AUTONOMO)[32])
        val exempt = invoice.copy(vatTreatment = TaxTreatment.EXEMPT, taxes = emptyList(), vatDeductible = VatDeductible.YES)
        assertEquals("No", SheetsSchema.expenseRow(exempt, conversion, SheetsFiscalProfile.ES_AUTONOMO)[32])
        val business = invoice.copy(activityScope = FiscalActivity.BUSINESS,
            vatTreatment = TaxTreatment.TAXABLE, vatDeductible = VatDeductible.YES)
        assertEquals("Sí", SheetsSchema.expenseRow(business, conversion, SheetsFiscalProfile.ES_AUTONOMO)[32])
        val unknown = business.copy(activityScope = FiscalActivity.UNKNOWN, vatDeductible = VatDeductible.UNKNOWN)
        assertEquals("Sin identificar", SheetsSchema.expenseRow(unknown, conversion, SheetsFiscalProfile.ES_AUTONOMO)[32])
    }

    @Test fun `zero rated quota and known zero withholding are explicit zeros`() {
        val zero = invoice.copy(vatTreatment = TaxTreatment.ZERO_RATED, taxes = emptyList(), cuotaIva = null,
            baseImponible = 100.0, ivaPercent = 0.0,
            withholdingState = WithholdingState.KNOWN, irpfPercent = 0.0)
        val row = SheetsSchema.expenseRow(zero, conversion, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals(100.0, row[5])
        assertEquals(0.0, row[6])
        assertEquals(0.0, row[7])
        assertEquals(0.0, row[30])
    }

    @Test fun `exempt invoice keeps its informative base and writes a zero quota`() {
        val exempt = invoice.copy(vatTreatment = TaxTreatment.EXEMPT, taxes = emptyList(),
            baseImponible = 100.0, cuotaIva = null)
        val row = SheetsSchema.expenseRow(exempt, conversion, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals(100.0, row[5])
        assertEquals(0.0, row[6])
        assertEquals(0.0, row[7])
    }

    @Test fun `unknown income rate matches the row and the VAT summary`() {
        for (declared in listOf<Double?>(null, 0.0, 10.0)) {
            val unknown = income.copy(vatTreatment = TaxTreatment.UNKNOWN, taxes = emptyList(), ivaPercent = declared,
                evidence = DocumentEvidence(ScannedDocument(taxBase = 1_000.0, vatAmount = 210.0)))
            val row = SheetsSchema.incomeRow(unknown, conversion, SheetsFiscalProfile.ES_AUTONOMO)
            assertEquals(21.0, row[29])
            val component = VatSummaryCalculator.incomeComponents(unknown).taxable.single()
            assertEquals(java.math.BigDecimal("21.00"), component.rate)
        }
    }

    @Test fun `exempt and zero rated income do not infer VAT from evidence`() {
        val evidence = DocumentEvidence(ScannedDocument(taxBase = 1_000.0, vatAmount = 210.0))
        for (treatment in listOf(TaxTreatment.EXEMPT, TaxTreatment.OUT_OF_SCOPE, TaxTreatment.ZERO_RATED)) {
            val sample = income.copy(vatTreatment = treatment, taxes = emptyList(), ivaPercent = null, evidence = evidence)
            val row = SheetsSchema.incomeRow(sample, conversion, SheetsFiscalProfile.ES_AUTONOMO)
            assertEquals(0.0, row[29])
            assertEquals(0.0, row[30])
            val components = VatSummaryCalculator.incomeComponents(sample)
            if (treatment == TaxTreatment.ZERO_RATED) {
                assertEquals(java.math.BigDecimal.ZERO, components.taxable.single().rate)
            } else {
                assertTrue(components.taxable.isEmpty())
                assertTrue(components.hasExempt)
            }
        }
    }

    @Test fun `income without evidence leaves base and quota blank in the book`() {
        val noEvidence = income.copy(taxes = emptyList(), evidence = null, ivaPercent = 21.0,
            vatTreatment = TaxTreatment.TAXABLE)
        val row = SheetsSchema.incomeRow(noEvidence, conversion, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals("", row[28])
        assertEquals(21.0, row[29])
        assertEquals("", row[30])
        // The app summary may estimate from monto; the book follows the spec and does not invent a base.
        assertTrue(VatSummaryCalculator.incomeComponents(noEvidence).taxable.isNotEmpty())
    }

    @Test fun `exempt and zero income ignore taxable tax rows`() {
        for (treatment in listOf(TaxTreatment.EXEMPT, TaxTreatment.OUT_OF_SCOPE, TaxTreatment.ZERO_RATED)) {
            val sample = income.copy(vatTreatment = treatment, ivaPercent = 21.0,
                taxes = listOf(DocumentTax("IVA", 21.0, 1_000.0, 210.0, TaxTreatment.TAXABLE, TaxEffect.CHARGE)))
            val components = VatSummaryCalculator.incomeComponents(sample)
            if (treatment == TaxTreatment.ZERO_RATED) {
                assertEquals(java.math.BigDecimal.ZERO, components.taxable.single().rate)
            } else {
                assertTrue(components.taxable.isEmpty())
                assertTrue(components.hasExempt)
            }
            val row = SheetsSchema.incomeRow(sample, conversion, SheetsFiscalProfile.ES_AUTONOMO)
            assertEquals(0.0, row[29])
            assertEquals(0.0, row[30])
        }
    }

    @Test fun `exempt and zero invoice summary match the sheet`() {
        for (treatment in listOf(TaxTreatment.EXEMPT, TaxTreatment.OUT_OF_SCOPE, TaxTreatment.ZERO_RATED)) {
            val sample = invoice.copy(vatTreatment = treatment, taxes = emptyList(), ivaPercent = null,
                baseImponible = 1_000.0, cuotaIva = 210.0)
            val row = SheetsSchema.expenseRow(sample, conversion, SheetsFiscalProfile.ES_AUTONOMO)
            assertEquals(0.0, row[6])
            assertEquals(0.0, row[7])
            val components = VatSummaryCalculator.invoiceComponents(sample)
            if (treatment == TaxTreatment.ZERO_RATED) {
                assertEquals(java.math.BigDecimal.ZERO, components.taxable.single().rate)
            } else {
                assertTrue(components.taxable.isEmpty())
                assertTrue(components.hasExempt)
            }
        }
    }

    @Test fun `zero rated invoice with an exempt tax row stays at zero`() {
        val sample = invoice.copy(vatTreatment = TaxTreatment.ZERO_RATED, ivaPercent = null,
            taxes = listOf(DocumentTax("IVA", 21.0, 1_000.0, 210.0, TaxTreatment.EXEMPT, TaxEffect.CHARGE)))
        val components = VatSummaryCalculator.invoiceComponents(sample)
        assertEquals(java.math.BigDecimal.ZERO, components.taxable.single().rate)
        val row = SheetsSchema.expenseRow(sample, conversion, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals(0.0, row[6])
        assertEquals(0.0, row[7])
    }

    @Test fun `gate only activates with an explicit common ED general setup`() {
        val valid = SpanishFiscalSetup(
            country = "ES", territory = FiscalTerritory.COMUN, indirectTerritory = FiscalTerritory.COMUN,
            contributorType = FiscalContributorType.AUTONOMO_PF, activity = FiscalActivityType.PROFESIONAL,
            irpfRegime = IrpfRegime.ED_SIMPLIFICADA, vatRegime = VatRegime.GENERAL,
            exempt130By70 = false, confirmedAt = 1L
        )
        assertEquals(FiscalProfilePreference.ES_AUTONOMO,
            FiscalProfilePreference.value(UserProfileMode.AUTONOMO, valid))
        assertEquals(FiscalProfilePreference.GENERIC,
            FiscalProfilePreference.value(UserProfileMode.PARTICULAR, valid))
        assertEquals(FiscalProfilePreference.GENERIC,
            FiscalProfilePreference.value(UserProfileMode.AUTONOMO, SpanishFiscalSetup()))
        assertEquals(FiscalProfilePreference.GENERIC,
            FiscalProfilePreference.value(UserProfileMode.AUTONOMO, valid.copy(country = "FR")))
        assertEquals(FiscalProfilePreference.GENERIC,
            FiscalProfilePreference.value(UserProfileMode.AUTONOMO, valid.copy(territory = FiscalTerritory.CANARIAS)))
        assertEquals(FiscalProfilePreference.ES_AUTONOMO,
            FiscalProfilePreference.value(UserProfileMode.AUTONOMO, valid.copy(exempt130By70 = true)))
        assertEquals(FiscalProfilePreference.GENERIC,
            FiscalProfilePreference.value(UserProfileMode.AUTONOMO, valid.copy(contributorType = FiscalContributorType.SOCIEDAD)))
    }

    @Test fun `unknown gate keeps the stored profile instead of inferring one`() {
        assertNull(SheetsFiscalProfile.fromPreference("UNKNOWN"))
        assertNull(SheetsFiscalProfile.fromPreference(null))
        assertEquals(SheetsFiscalProfile.GENERIC, SheetsFiscalProfile.fromValue("UNKNOWN"))
        assertEquals(SheetsFiscalProfile.ES_AUTONOMO, SheetsFiscalProfile.fromPreference("ES_AUTONOMO"))
    }

    @Test fun `fiscal tabs are absent from GENERIC and Spanish in EN fiscal`() {
        val generic = managedSheetDefinitions(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.GENERIC)
        assertTrue(generic.none { it.key == SheetMetadata.TRIMESTRES || it.key == SheetMetadata.NOTAS })
        val englishFiscal = managedSheetDefinitions(SheetsSchema.LocaleCode.EN, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals("Trimestres", englishFiscal.first { it.key == SheetMetadata.TRIMESTRES }.title)
        assertEquals(listOf<Any>("Bloque", "Concepto", "Importe", "Detalle"),
            englishFiscal.first { it.key == SheetMetadata.TRIMESTRES }.headers)
        assertEquals("Notas", englishFiscal.first { it.key == SheetMetadata.NOTAS }.title)
    }

    @Test fun `profile switch requires filter and appearance refresh`() {
        val changed = sheetsRefreshDecision(SheetsSchema.SCHEMA_VERSION, SheetsFiscalProfile.GENERIC,
            SheetsFiscalProfile.ES_AUTONOMO)
        assertTrue(changed.initializeFilters)
        assertTrue(changed.resetAppearance)
        val same = sheetsRefreshDecision(SheetsSchema.SCHEMA_VERSION, SheetsFiscalProfile.ES_AUTONOMO,
            SheetsFiscalProfile.ES_AUTONOMO)
        assertFalse(same.initializeFilters)
        assertFalse(same.resetAppearance)
        val schema = sheetsRefreshDecision(SheetsSchema.SCHEMA_VERSION - 1, SheetsFiscalProfile.ES_AUTONOMO,
            SheetsFiscalProfile.ES_AUTONOMO)
        assertTrue(schema.initializeFilters)
        assertTrue(schema.resetAppearance)
    }

    @Test fun `tax tab labels are readable in both languages`() {
        assertEquals("Gasto", SheetsSchema.taxKindLabel("EXPENSE", SheetsSchema.LocaleCode.ES))
        assertEquals("Ingreso", SheetsSchema.taxKindLabel("INCOME", SheetsSchema.LocaleCode.ES))
        assertEquals("Expense", SheetsSchema.taxKindLabel("EXPENSE", SheetsSchema.LocaleCode.EN))
        assertEquals("Documento", SheetsSchema.taxScopeLabel("DOCUMENT", SheetsSchema.LocaleCode.ES))
        assertEquals("Producto 7", SheetsSchema.taxScopeLabel("PRODUCT:7", SheetsSchema.LocaleCode.ES))
        assertEquals("Sujeta", SheetsSchema.taxTreatmentLabel(TaxTreatment.TAXABLE, SheetsSchema.LocaleCode.ES))
        assertEquals("0 %", SheetsSchema.taxTreatmentLabel(TaxTreatment.ZERO_RATED, SheetsSchema.LocaleCode.ES))
        assertEquals("Exenta", SheetsSchema.taxTreatmentLabel(TaxTreatment.EXEMPT, SheetsSchema.LocaleCode.ES))
        assertEquals("No sujeta", SheetsSchema.taxTreatmentLabel(TaxTreatment.OUT_OF_SCOPE, SheetsSchema.LocaleCode.ES))
        assertEquals("Sin identificar", SheetsSchema.taxTreatmentLabel(TaxTreatment.UNKNOWN, SheetsSchema.LocaleCode.ES))
        assertEquals("Cargo", SheetsSchema.taxEffectLabel(TaxEffect.CHARGE, SheetsSchema.LocaleCode.ES))
        assertEquals("Retención", SheetsSchema.taxEffectLabel(TaxEffect.WITHHOLDING, SheetsSchema.LocaleCode.ES))
        assertEquals("Withholding", SheetsSchema.taxEffectLabel(TaxEffect.WITHHOLDING, SheetsSchema.LocaleCode.EN))
    }
}
