# Resultados iniciales de la auditoría fiscal

27 de diciembre de 2026 · FinAI 1.9.22 · [Informe e instrucciones](../../AUDITORIA-LIBRO-FISCAL.md)

> Esta tabla conserva la línea base anterior a las correcciones. [Resultados después de los cambios](../../CORRECCIONES-LIBRO-FISCAL.md).

Las dos ejecuciones produjeron las mismas 25 discrepancias y los mismos 15 controles superados. No hubo errores de ejecución ni casos omitidos. En las comparaciones de importes, la unidad es el euro. En las comparaciones lógicas, «sí» o «no» corresponde a la condición examinada por la prueba. El barrido muestra los recuentos de tipos reconstruidos incorrectamente para el 4 %, 10 % y 21 %, en ese orden.

## Discrepancias reproducidas

| Hallazgo | Caso ejecutable | Esperado | Observado |
|---|---|---:|---:|
| 1 | [checkCentRounding](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L234) | 4,20 | 0,00 |
| 1 | [checkDeclaredVatRateSweep](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L241) | 0 / 0 / 0 | 4896 / 4910 / 4901 |
| 1 | [checkNoUnallocatedQuota](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L221) | 0,00 | 50,00 |
| 2 | [checkExemptWithholding](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L146) | 50,00 | 200,00 |
| 3 | [checkMixedInvoiceBase](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L154) | 1500,00 | 1000,00 |
| 4 | [checkPriorAmortizationHistory](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L122) | 180,00 | 200,00 |
| 4 | [checkManualPaymentDoesNotAlterAuto](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L130) | 200,00 | 50,00 |
| 5 | [checkFirstQuarterNoPriorPayments](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L136) | 200,00 | 120,00 |
| 5 | [checkFirstQuarterNoPriorNegatives](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L141) | 200,00 | 120,00 |
| 6 | [checkDeductionPercentageLimit](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L178) | 1000,00 | 2000,00 |
| 7 | [checkUnknownExpenseMatchesWarning](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L163) | 0,00 | 21,00 |
| 7 | [checkUnknownSaleMatchesWarning](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L168) | 0,00 | 1000,00 |
| 7 | [checkAnnualWarningPersists](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L183) | Sí | No |
| 8 | [checkLedgerPrivateExpense](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L335) | No | Sí |
| 8 | [checkLedgerSupplierId](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L340) | Sí | No |
| 9 | [checkCsvExemption](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L269) | No | Sí |
| 9 | [checkCsvDisabled](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L273) | No | Sí |
| 10 | [checkNewBusinessRate2027](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L206) | 190,00 | 200,00 |
| 10 | [checkPriorYearNotReused](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L200) | Sí | No |
| 11 | [checkNoBaseIfNoDeductibleVat](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L173) | 0,00 | 100,00 |
| 12 | [checkIssuedInvoiceNumber](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L349) | Sí | No |
| 12 | [checkPartialRowsDiffer](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L189) | No | Sí |
| 12 | [checkSaleScopeVisible](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L195) | No | Sí |
| 13 | [checkFutureDocumentsInAppAndBook](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L214) | 0,00 | 210,00 |
| 13 | [checkSummaryCurrency](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L277) | No | Sí |

## Controles superados

| Caso ejecutable | Resultado en ambas ejecuciones |
|---|---|
| [checkFixture](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L69) | Correcto |
| [checkMadridBoundary](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L77) | Correcto |
| [checkCompensation](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L84) | Correcto |
| [checkPartialUse](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L91) | Correcto |
| [checkBox13Thresholds](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L97) | Correcto |
| [checkAnnualExpenseCap](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L104) | Correcto |
| [checkProfessionalExemption](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L109) | Correcto |
| [checkOutOfScope](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L115) | Correcto |
| [checkForeignAndPrivateSalesStayOutOfVat](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L284) | Correcto |
| [checkZeroAndExemptKeptSeparate](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L290) | Correcto |
| [checkPaymentChainWithoutAdjustments](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L298) | Correcto |
| [checkQuarterlyVatCannotBeCarriedAsAnnual](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L307) | Correcto |
| [checkExplicitZeroPaymentIsDifferentFromAutomatic](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L314) | Correcto |
| [checkLedgerPayment](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L344) | Correcto |
| [checkNegativeCarryLimit](../../feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt#L357) | Correcto |
