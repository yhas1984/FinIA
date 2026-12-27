# FinAI 1.9.22 · Pruebas en el móvil y en Google

27 de diciembre de 2026 · NE2213 · Android 16, API 36 · ADB por USB

## Resultado

| Ejecución | Resultado | Alcance |
|---|---:|---|
| Interfaz, navegación y recuperación local | 39/39 | Instalación de pruebas independiente |
| Wallet e informes | 13/13 | Misma instalación, registros sintéticos |
| Android JVM | 1.395/1.395 | 11 módulos, incluidas 187 pruebas de Sheets |
| Android Lint | 0 errores y 0 advertencias | Compilación de depuración con los avisos de Kotlin tratados como errores |
| Google Sheets | Superada | Libro nuevo y privado, ocho pestañas, sincronización y recuperación |
| Google Drive | Superada | Subida, descarga, comparación y eliminación del archivo temporal |

Las pruebas de Google se ejecutaron con [IndependentSheetsAuditTest](app/src/androidTest/java/com/gastos/di/IndependentSheetsAuditTest.kt). La cuenta se eligió en el teléfono mediante Google. El paquete de desarrollo usa [preferencias y almacenamiento de pruebas separados](feature/backup/src/debug/java/com/gastos/feature/backup/SheetsAuditSession.kt). La prueba controla los permisos Pro mediante datos de depuración y no realiza compras. El libro se conserva en Drive. Su URL queda fuera del repositorio.

## Libro de Google Sheets

Se creó un libro con un identificador aleatorio privado. La prueba comprueba la propiedad, el permiso de edición, el tipo de archivo y que no esté compartido ni en la papelera. Reutiliza el mismo identificador en cada exportación y excluye este libro de la búsqueda automática de libros de trabajo de FinAI.

Se hicieron dos exportaciones consecutivas, una actualización y una restauración en el mismo libro. En cada lectura se buscaron errores de cálculo en todas las pestañas. En las seis tablas se comprobaron también la primera fila inmovilizada y el ancho del filtro.

| Pestaña | Comprobación en Google |
|---|---|
| Facturas Recibidas | Una factura de 121 €, sin duplicados |
| Ingresos | Un ingreso de 242 €, modificado a 363 € y restaurado a 242 € |
| Productos | Una línea con total de 121 € |
| Impuestos | Dos filas con cuotas de 21 € y 42 €. Al modificar el ingreso, la segunda pasó a 63 € |
| Trimestres | IVA devengado de 42 €, 63 € después del cambio y 42 € tras restaurar. IVA deducible de 21 € |
| Notas | Supuestos, periodo, notas de los modelos 303 y 130 y aviso informativo |
| Resumen | Fórmulas activas, un gráfico, cero conversiones pendientes y saldo de 121 € → 242 € → 121 € |
| Análisis personal | La fórmula de prueba `=1+2` en B5 conservó su expresión y el resultado 3 |

El botón real «Sincronizar cambios» se probó en una pantalla de Compose aislada conectada a `SheetsSyncManager` con cola en memoria. Se comprobó que quedara deshabilitado durante el envío, que no quedaran operaciones pendientes y que Google devolviera los importes modificados. Se previsualizó y aplicó la recuperación desde la copia de FinAI antes de comprobar de nuevo las ocho pestañas.

## Google Drive

FinAI creó una copia cifrada de datos con una factura y un ingreso ficticios. La clave temporal se mantuvo en memoria. La prueba subió el archivo a `appDataFolder` mediante Drive, lo descargó con `CloudBackupService` y comparó tanto el contenido completo como la cabecera de la copia. Antes de eliminarlo verificó su identificador, nombre y marca aleatoria. La consulta posterior no encontró archivos con esa marca. No se activó la política de rotación de copias de la cuenta.

## Problemas corregidos

- En la primera ejecución fallaron 6 de 36 pruebas. Cuatro buscaban el antiguo acceso a Ajustes y dos esperaban pestañas separadas en la navegación con Movimientos. Ahora se comprueban las etiquetas y el rol de pestaña, incluidas las etiquetas compactas. Las rutas clásica y nueva se ejecutan explícitamente.
- La edición podía quedar sin comprobar en una base vacía. Una segunda ejecución también reveló que escoger el primer proveedor era ambiguo cuando se repetía su nombre. Cada prueba de edición crea dos movimientos con nombres únicos y los elimina por identificador y UUID al terminar. Las pruebas que cambian el perfil o la clave de prueba se ejecutan con un paquete independiente.
- Se añadieron tres casos para comprobar el botón de Movimientos y la recuperación de una factura con descuento y una nómina con deducciones. Las dos recuperaciones parten de una extracción sintética y comprueban que no se guarde dos veces.
- La API devolvió el filtro de la primera pestaña sin `sheetId` en el rango. El diagnóstico confundía esa omisión del cero con un filtro incorrecto. Se corrigió la comprobación y se añadió una [regresión de ubicación del gráfico](feature/backup/src/test/java/com/gastos/feature/backup/SheetsAppearancePlanTest.kt) para proteger los rangos con nombre de la hoja cero.
- Se sustituyeron las copias antiguas del icono de [OAuth](play_assets/oauth/finai_oauth_512.png) y [Play](play_assets/play_store_icon.png) por el mismo recibo morado de la web. La [marca de la pantalla de consentimiento](https://developers.google.com/identity/verification/authentication-policy-compliance) se administra por separado en Google Auth Platform.

## Marca de la autorización de Google

Al abrir Google Auth Platform, la imagen verificada todavía mostraba el antiguo candado. El dominio configurado para la página de inicio, privacidad y términos era `finai.leadpilot.es`. El navegador devolvió `ERR_NAME_NOT_RESOLVED` al intentar abrirlo. Se comprobaron la [web actual](https://finai.finkit.eu/), su [política de privacidad](https://finai.finkit.eu/privacy.html) y sus [condiciones](https://finai.finkit.eu/terms.html). Coinciden con los enlaces de la aplicación.

El icono nuevo es un PNG de 512 × 512 y 23.596 bytes. Se comprobó que las copias destinadas a OAuth y Play fueran idénticas a la de la web. Google gestiona la [verificación de la marca y la titularidad de los dominios](https://developers.google.com/identity/verification/authentication-verification).

En [Google Auth Platform](https://console.cloud.google.com/auth/branding?project=finai-501616) se guardaron el nuevo icono y los tres enlaces de `finai.finkit.eu`. Se añadió `finkit.eu` a los dominios autorizados y se conservaron los anteriores.

El 27 de diciembre, [Search Console](https://search.google.com/search-console?resource_id=sc-domain%3Afinkit.eu) confirmó la propiedad de `finkit.eu` con la misma cuenta del proyecto. Se añadió un único TXT en la raíz del dominio en Cloudflare con TTL automático. El total pasó de 17 a 18 registros y se conservó el TXT de Google anterior. El nuevo registro debe permanecer publicado para mantener la verificación.

La revisión de la marca sigue pendiente. En el primer intento, Google Cloud señaló que faltaba acreditar la propiedad de la página principal. Indicó esperar 24 horas desde la verificación del dominio antes de repetir el envío.

## Límites

Las pruebas de conexión a Google usan la API real. Las pruebas de interfaz utilizan datos de laboratorio y las dos versiones de navegación. Se dejaron fuera los recorridos opcionales que envían documentos a Gemini, requieren un borrador real seleccionado o escriben sobre el libro vinculado a la instalación habitual. No se ejecutó el controlador de grabación de demostraciones, que reinicia datos de la app.

## Repetición

La opción de Gradle `-PisolatedUiTests=true` instala `com.gastos.ingresos.uitest.dev`. [El script de integración continua](scripts/ci-recovery-regressions.sh) selecciona ese paquete para la fase de interfaz del emulador. En un teléfono físico hay que seleccionar una sola conexión ADB si se anuncia por USB y Wi-Fi.

La prueba en Google se ejecuta en `com.gastos.ingresos.dev`, registrado para OAuth. Requiere el argumento de instrumentación `-e liveSheetsAudit true`. Seleccionar por separado los métodos `authorize`, `driveRoundTrip` y `workbook` de `com.gastos.di.IndependentSheetsAuditTest`. El primer método abre el selector de Google. Los otros dos requieren una autorización válida. Las siguientes ejecuciones reutilizan el libro identificado por la instalación de prueba.

## Detalle de la ejecución final

Los 52 casos locales y los dos casos de Google se ejecutaron con los APK finales. La autorización se completó una vez con intervención del usuario y se reutilizó en las repeticiones.

| Clase | Prueba | Resultado |
|---|---|---|
| AutomationUiTest | categoryFiltersAreIndependentFromRulesAndSurviveReturningAndRecreation | OK |
| AutomationUiTest | onlyOneCategoryExpandsAndChildEditorKeepsItsParentWithLongLabels | OK |
| AutomationUiTest | enabledCaptureWithoutAndroidPermissionCanBeSwitchedOff | OK |
| AutomationUiTest | spanishTabsAndWalletConsentAreReadable | OK |
| AutomationUiTest | permissionRevocationKeepsActivationVisibleAndAllowsImmediateDisable | OK |
| AutomationUiTest | dirtyEditorKeepsFieldsAfterErrorsDismissalAndActivityRecreation | OK |
| AutomationUiTest | englishTabsAndWalletConsentAreReadable | OK |
| AutomationUiTest | darkThemeAndLargeEnglishTextRemainUsable | OK |
| AutomationUiTest | settingsOpensWalletDirectlyAndRetainsItAfterRecreation | OK |
| AutomationUiTest | androidPermissionAloneDoesNotEnableCapture | OK |
| BackupReportUiTest | spanishReportActionsAreGroupedAndVisible | OK |
| BackupReportUiTest | englishReportActionsAreGroupedAndVisible | OK |
| ChatJsonRegressionTest | historicalJsonIsHiddenWithoutReplayingOrDeletingHistory | OK |
| ChatJsonRegressionTest | invalidAndUnsupportedCommandsReturnReadableErrors | OK |
| DocumentCaptureUiTest | unreadableAmountEnglishHasRetryWithoutPendingDocument | OK |
| DocumentCaptureUiTest | unreadableAmountSpanishHasRetryWithoutPendingDocument | OK |
| DocumentCaptureUiTest | savedReceiptAppearsLiveAndAfterRecreationSpanish | OK |
| DocumentCaptureUiTest | savedReceiptAppearsLiveAndAfterRecreationEnglish | OK |
| DocumentCaptureUiTest | failedReadStaysInChatWithoutDialog | OK |
| DocumentTaxUiTest | expenseMixedTaxesSpanish | OK |
| DocumentTaxUiTest | incomeSharedTaxesEnglish | OK |
| DocumentViewerUiTest | fullScreenPdfSupportsAccessibleZoomAndRestoresTheSelectedPage | OK |
| EssentialPolishUiTest | partialTotalKeepsItsExplanationAndRateRefreshAction | OK |
| EssentialPolishUiTest | searchSurvivesRestorationAndExplicitCloseClearsTheQuery | OK |
| EssentialPolishUiTest | singlePeriodControlRestoresAllPeriodsAndCancelDoesNotApplyChanges | OK |
| EssentialUiTest | expenseAndIncomeSupportDirectEditingAndKeepReadOnlyDetails | OK |
| EssentialUiTest | listPlusButtonsOpenManualFormsAndBackReturnsToTheSameList | OK |
| EssentialUiTest | dashboardBotOpensChatAndManualFormRetainsInvalidDraft | OK |
| EssentialUiTest | darkEnglishLargeTextUsesTheSameRealNavigation | OK |
| EssentialUiTest | settingsConnectionsAndWidgetEditorNavigateWithoutDuplicatedActions | OK |
| EssentialUiTest | movementsPlusOpensBothManualFormsAndReturnsToMovements | OK |
| ManualCompactUiTest | expenseUsesOneKeyboardSafeSaveAndRevealsInvalidTaxWithoutLosingDraft | OK |
| ManualCompactUiTest | englishDarkSmallViewportAndLargeTextKeepTheSaveActionVisible | OK |
| ManualCompactUiTest | payrollTypeOpensItsFieldsAndInvalidGrossIsReportedLocally | OK |
| TaxPresentationUiTest | englishSummaryAndPdfTextShowEachRateOnce | OK |
| TaxPresentationUiTest | spanishSummaryAndPdfTextShowEachRateOnce | OK |
| ReformGateOverrideInstrumentedTest | forceTrueAppliesAndNormalStartResetsTheOverride | OK |
| DraftRecoveryUiTest | invoiceWithDiscount | OK |
| DraftRecoveryUiTest | payrollWithDeductions | OK |
| WalletCaptureRecoveryTest | republishedNoticeWithFreshTimestampDoesNotCreateASecondExpense | OK |
| WalletCaptureRecoveryTest | simultaneousRedeliveryIsIdempotentAndDifferentNoticesAreDistinctPayments | OK |
| WalletCaptureRecoveryTest | twoEqualButDifferentPaymentsAreBothRegistered | OK |
| WalletCaptureRecoveryTest | onlyNoticesSinceOptInSurviveReconnectAndReactivation | OK |
| WalletCaptureRecoveryTest | optOutPausesDurableNoticeAndNewOptInRequiresExplicitRetry | OK |
| WalletCaptureRecoveryTest | revokedPermissionDuringSaveRollsBackWithoutConsumingRetry | OK |
| WalletCaptureRecoveryTest | failedExpenseRetainsNormalizedEventAndRetriesOnceAfterDatabaseReopen | OK |
| WalletCaptureRecoveryTest | lateRepublishedPaymentFromWalletDoesNotCreateASecondExpense | OK |
| FinancialReportTest | filteredReportExcludesOtherMovementsAndTheirProducts | OK |
| FinancialReportTest | cancellationRemovesPartialOutputAndExpiryOnlyRemovesOldTemporaryReports | OK |
| FinancialReportTest | longPdfWrapsAndPaginatesAndCanBeRendered | OK |
| FinancialReportTest | detailedSyntheticMixedTaxesAndPayrollRendersEveryPage | OK |
| FinancialReportTest | csvContainsParentIdentityAndDateAndLegacyIncomeExactlyOnce | OK |
| IndependentSheetsAuditTest | authorize | OK |
| IndependentSheetsAuditTest | driveRoundTrip | OK |
| IndependentSheetsAuditTest | workbook | OK |

### Huellas SHA-256 de los APK probados

- Interfaz, aplicación · 436af04471ade4cab60451688cf51534c867dfd0b34dea636d918ac89a135bc8
- Interfaz, instrumentación · 9f5adab44466acfdee6fb0988e9fb88cee56b1e55691bc9d59f4ca23d33b9a56
- Google, aplicación · 3692d22688c36096fad514d9ccbe44291eae60b7534ce49561cdead5792fe9a2
- Google, instrumentación · 91eb1183105950c8a90241e5b71818c4eac36513454983741a9d40dcaa0e58bf
