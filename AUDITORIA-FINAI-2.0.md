# Auditoría de FinAI 2.0

**27 de diciembre de 2026 · Android 2.0.0-dev (59) · OnePlus NE2213 · Android 16**

**Recomendación de publicación**

Mantendría la versión 59 en pruebas hasta resolver los seis hallazgos de prioridad alta. El problema más urgente es que un cambio de espacio puede dejar sin copias automáticas al espacio anterior aunque su interruptor siga activado. El libro independiente superó los controles de lectura. No observé pérdida de archivos ni mezcla de movimientos entre espacios.

| Prioridad | Hallazgos | Decisión propuesta |
|---|---:|---|
| Alta | 6 | Corregir copias, identidad de destinos, validación de escritura y fiabilidad de los totales antes de publicar. |
| Media | 8 | Completar restauración, tareas pendientes, personalización, widgets, idioma y navegación. |
| Baja | 1 | Hacer reproducible la preparación regional de las pruebas. |

Hay **9 hallazgos reproducidos** mediante móvil o casos controlados de Kotlin y **6 riesgos identificados por revisión del código**. Las prioridades expresan impacto potencial. No equivalen a incidentes sufridos por usuarios. Para decidir por dónde empezar, ver [orden de corrección](#orden-de-correccion) y [resultados por método](dev-docs/validation/2026-12-27/auditoria-2.0/resultados.json).

## Alcance y resultados

Se revisó el árbol de trabajo de `feat/finai-2.0` sobre `54c1920`, incluidos los cambios locales. Se usaron FinAI Dev, una instalación de pruebas independiente sin cuentas y el libro QA ya autorizado. Las comprobaciones de interfaz se hicieron con datos sintéticos. Se conservaron las aplicaciones de Play y Dev y se retiró la instalación aislada junto con su APK de pruebas. No se modificó código de producción.

| Comprobación | Resultado de esta auditoría |
|---|---|
| Android, pruebas unitarias | 1.483 superadas en 202 informes, 0 errores, 0 omitidas. |
| Kotlin, Lint y compilación | Compilación con avisos como errores. 12 módulos por variante, 0 incidencias Lint en debug y release. Tarea R8 de release correcta con reutilización de resultados de Gradle. |
| Backend | Comprobación de tipos correcta, 176 pruebas del Worker y 7 de facturación superadas en local. |
| Móvil por ADB | 143 métodos distintos superados en el pase final. 95 de datos, 40 de interfaz, 3 de espacios y región, 5 de IA. |
| Primera ejecución de interfaz | 35 de 40 con México. Las 40 pasaron tras preparar España. Se conservan ambos resultados, sin duplicar el recuento. |
| Comprobaciones adicionales | Lectura real de Sheets y Drive, medición de widgets, cuatro casos de interfaz y ajustes, dos observaciones del programador de copias, control de región y seis escenarios trimestrales. Se contabilizan por separado. |
| Idiomas | 1.366 entradas traducibles en recursos Android con clave inglesa en el mismo módulo. La presencia de la clave no certifica el texto ni cubre cadenas escritas en Kotlin. |

Entre las pruebas unitarias, las clases cuyo nombre incluye «Sheets» suman 175 casos, las de «Widget» suman 53 y las de «Fiscal» suman 188. Son subconjuntos del total de Android.

Las pruebas adicionales registran el comportamiento observado. Una prueba de observación puede terminar correctamente y documentar un defecto. El [inventario anterior de 167 métodos](dev-docs/validation/2026-12-27/finai-2.0/pruebas-adb.json) corresponde al desarrollo previo. Los métodos que solo figuran allí quedan fuera del recuento actual.

## Hallazgos de prioridad alta

### A01 · Al cambiar de espacio se cancelan las copias del anterior

**Reproducido en el móvil.** Con una identidad ficticia sin cuenta de Google se activó la copia en el segundo espacio. WorkManager indicó una tarea `ENQUEUED`. Al abrir el espacio original con copias desactivadas, el origen seguía habilitado y quedaron cero tareas activas. La anterior constaba como `CANCELLED`. No hubo subida de archivos. El riesgo es que la siguiente copia esperada nunca se ejecute mientras el otro espacio siga abierto.

Las preferencias son independientes, pero los dos espacios comparten los nombres de las tareas. El arranque reconcilia únicamente el espacio abierto. Véanse [CloudBackupPreferences.kt L24](feature/backup/src/main/java/com/gastos/feature/backup/CloudBackupPreferences.kt#L24), [GastosApp.kt L117](app/src/main/java/com/gastos/GastosApp.kt#L117), [CloudBackupScheduler.kt L24](feature/backup/src/main/java/com/gastos/feature/backup/CloudBackupScheduler.kt#L24) y [CloudBackupWorker.kt L41](feature/backup/src/main/java/com/gastos/feature/backup/CloudBackupWorker.kt#L41).

**Criterio de cierre.** Asociar cada tarea periódica e inmediata al espacio y la cuenta de origen. El trabajador debe abrir los datos de ese origen o aplazar la operación con un aviso. Probar las cuatro combinaciones de interruptores, alternar espacios, reiniciar el proceso y verificar hora, destino y contenido de la última copia de cada uno.

### A02 · Sheets y Drive identifican el espacio por su posición local

**Riesgo en código.** En un teléfono que elija Personal primero, `ORIGINAL` puede significar Personal. En otro que comience por Autónomo, esa misma marca puede significar Autónomo. El descubrimiento de hojas y de copias usa la posición local. Puede proponer un libro de otro uso u ocultar la copia esperada al cambiar de móvil. La comprobación de escritor y el rechazo de copias modernas con un perfil incompatible reducen el riesgo. No se reprodujo una transferencia entre dispositivos.

Origen en [LedgerSlot.kt L11](core/data/src/main/java/com/gastos/storage/LedgerSlot.kt#L11), [SettingsRepository.kt L97](feature/settings/src/main/java/com/gastos/feature/settings/SettingsRepository.kt#L97), [SheetsWorkbookCreation.kt L29](feature/backup/src/main/java/com/gastos/feature/backup/SheetsWorkbookCreation.kt#L29), [SheetsExportService.kt L455](feature/backup/src/main/java/com/gastos/feature/backup/SheetsExportService.kt#L455), [CloudBackupService.kt L42](feature/backup/src/main/java/com/gastos/feature/backup/CloudBackupService.kt#L42) y [BackupArchiveService.kt L287](feature/backup/src/main/java/com/gastos/feature/backup/BackupArchiveService.kt#L287).

**Criterio de cierre.** Usar una identidad persistente de libro y el tipo de espacio en los metadatos remotos. Reservar la posición para el almacenamiento local. En dos instalaciones con orden de alta inverso, cada espacio debe recuperar solo su propio destino. Resolver explícitamente la asociación de archivos históricos ambiguos antes de escribir.

### A03 · La toma de control del libro escribe antes de validar el espacio

**Riesgo en código.** La ruta de toma de control comprueba el esquema y actualiza `finaiWriterId` antes de que `verifyWriter` compruebe `finaiSpace`. Un identificador incompatible que llegue a esa ruta podría cambiar el dispositivo escritor y después producir un error. En la exportación completa también se guarda el enlace antes de validar el esquema y el escritor, una decisión destinada a recuperar creaciones interrumpidas. No se provocó una toma de control real.

Secuencia en [SheetsExportService.kt L139](feature/backup/src/main/java/com/gastos/feature/backup/SheetsExportService.kt#L139) y [SheetsExportService.kt L278](feature/backup/src/main/java/com/gastos/feature/backup/SheetsExportService.kt#L278).

**Criterio de cierre.** Validar el destino, su función, permisos y esquema antes de cambiar metadatos o sustituir un enlace confirmado. Guardar la creación pendiente por separado. Simular un libro incompatible y demostrar que hay cero escrituras y que el vínculo previo se conserva. Verificar que la creación interrumpida sigue siendo recuperable sin duplicados.

### A04 · El trimestre cambia según la zona del teléfono y admite fechas futuras

**Reproducido en Kotlin.** Un gasto de 100 € del 30 de septiembre de 2026 a las 22:30 UTC entra en el cuarto trimestre con la zona de Madrid y queda fuera con la de Canarias. Un gasto del 30 de diciembre ya suma 100 € en la vista trimestral el día 27. El resumen de Inicio toma la zona del dispositivo y todo el trimestre. La estimación española usa Madrid y una fecha de corte. Son criterios internos distintos para el periodo mostrado.

Ver [WorkspaceSummary.kt L19](feature/dashboard/src/main/java/com/gastos/feature/dashboard/WorkspaceSummary.kt#L19), [DashboardViewModel.kt L232](feature/dashboard/src/main/java/com/gastos/feature/dashboard/DashboardViewModel.kt#L232), [BackupViewModel.kt L904](feature/backup/src/main/java/com/gastos/feature/backup/BackupViewModel.kt#L904) y [SpanishFiscalEngine.kt L152](feature/backup/src/main/java/com/gastos/feature/backup/SpanishFiscalEngine.kt#L152).

**Criterio de cierre.** Compartir periodo, zona y fecha de corte entre Inicio, Cierre y estimación española. Separar previsiones si se desean movimientos futuros. Probar los dos lados de medianoche en cambios de trimestre, el mismo teléfono de viaje y un documento posterior al corte. Mantener el calendario personal según la región correspondiente.

### A05 · Una factura puede aparecer revisada y quedar fuera del libro

**Reproducido en Kotlin y contrastado con el exportador.** Un gasto con tratamiento sujeto, deducibilidad conocida y una referencia de imagen sintética, sin base, tipo ni cuota, devolvió cero pendientes. El exportador descarta esa fila sin desglose válido. Una compra de 100 USD con tipo simulado de 1,25 mostró 80 € y cero pendientes, aunque el cálculo español trata la moneda extranjera por separado. Otro gasto de 100 € de actividad sin clasificar se sumó al balance con un aviso de ámbito pendiente.

El contador de revisadas resta los pendientes del total. Ese criterio puede inducir a pensar que todos los documentos están listos para exportar. Véanse [WorkspaceSummary.kt L26](feature/dashboard/src/main/java/com/gastos/feature/dashboard/WorkspaceSummary.kt#L26), [WorkspaceHome.kt L267](app/src/main/java/com/gastos/WorkspaceHome.kt#L267), [FinancialReportWriter.kt L160](feature/backup/src/main/java/com/gastos/feature/backup/FinancialReportWriter.kt#L160), [FinancialReportWriter.kt L225](feature/backup/src/main/java/com/gastos/feature/backup/FinancialReportWriter.kt#L225) y [SpanishFiscalEngine.kt L170](feature/backup/src/main/java/com/gastos/feature/backup/SpanishFiscalEngine.kt#L170).

**Criterio de cierre.** Separar el balance económico de los documentos fiscalmente incluidos, pendientes y excluidos. Compartir las validaciones con el exportador. Cada exclusión debe tener motivo y enlace al documento antes de exportar. Comprobar que la suma de esos tres grupos coincide con el número de documentos. Esta revisión evalúa la coherencia del programa, sin certificar el cumplimiento tributario.

### A06 · Análisis puede mostrar un total parcial sin advertencia

**Riesgo en código.** Al faltar una tasa de cambio, el cálculo del gráfico filtra los movimientos que no puede convertir. El estado ya contiene el indicador de conversión parcial. Inicio lo consulta, pero Análisis presenta el subtotal y los porcentajes sin leer esa señal. Si no queda ninguna fila convertible puede aparecer el mensaje de que no hubo movimientos.

Ruta de datos en [DashboardViewModel.kt L550](feature/dashboard/src/main/java/com/gastos/feature/dashboard/DashboardViewModel.kt#L550), [DashboardViewModel.kt L762](feature/dashboard/src/main/java/com/gastos/feature/dashboard/DashboardViewModel.kt#L762), [StatisticsScreen.kt L56](feature/dashboard/src/main/java/com/gastos/feature/dashboard/StatisticsScreen.kt#L56) y [WorkspaceHome.kt L209](app/src/main/java/com/gastos/WorkspaceHome.kt#L209).

**Criterio de cierre.** Repetir con 100 EUR y 50 USD sin tasa. Mostrar que los 100 EUR son un subtotal, identificar los 50 USD pendientes y explicar qué cubren los porcentajes. Al recuperar el cambio, actualizar calendario, gráfico y detalle. Con cero conversiones posibles se debe informar de la tasa ausente.

## Hallazgos de prioridad media

### M01 · Al restaurar se recupera solo el presupuesto de la moneda activa

**Reproducido en el móvil.** Se guardaron 500 MXN y 100 USD. Después se cambiaron a 250 MXN y 70 USD. Restaurar los ajustes con MXN activo recuperó 500 MXN, pero USD quedó en 70. Se probó la captura y restauración de las preferencias utilizadas por la copia. No se sustituyó una base real ni se restauró un archivo cifrado completo.

Las preferencias usan una clave por moneda. El modelo, el archivo y el diario de recuperación contienen un solo presupuesto. Ver [SettingsRepository.kt L327](feature/settings/src/main/java/com/gastos/feature/settings/SettingsRepository.kt#L327), [SettingsRepository.kt L517](feature/settings/src/main/java/com/gastos/feature/settings/SettingsRepository.kt#L517), [BackupDataRepository.kt L20](core/domain/src/main/java/com/gastos/repository/BackupDataRepository.kt#L20), [BackupArchiveModels.kt L335](feature/backup/src/main/java/com/gastos/feature/backup/BackupArchiveModels.kt#L335) y [BackupRestoreJournal.kt L47](feature/backup/src/main/java/com/gastos/feature/backup/BackupRestoreJournal.kt#L47).

**Criterio de cierre.** Versionar los presupuestos por divisa y espacio, conservar compatibilidad con el valor anterior y comprobar que la restauración completa y la recuperación de una interrupción recuperan 500 MXN y 100 USD.

### M02 · Dos espacios comparten el temporizador de sincronización

**Riesgo en código.** Hay bases y colas de datos separadas, pero el trabajo en segundo plano emplea un mismo nombre y un único temporizador reemplazable. El trabajador consulta la cola inyectada en el proceso. Al cambiar de espacio, un reintento puede quedar pospuesto hasta volver al anterior. No hay evidencia de envío de filas al libro equivocado.

Ver [RemoteSyncQueue.kt L22](feature/backup/src/main/java/com/gastos/feature/backup/RemoteSyncQueue.kt#L22), [RemoteSyncWorker.kt L26](feature/backup/src/main/java/com/gastos/feature/backup/RemoteSyncWorker.kt#L26) y [GastosApp.kt L107](app/src/main/java/com/gastos/GastosApp.kt#L107).

**Criterio de cierre.** Programar cada cola por espacio y enlazar su trabajador al destino de origen. Crear movimientos sin red en los dos espacios, cambiar de espacio antes del reintento y recuperar la conexión. Comprobar dos sincronizaciones independientes, sin duplicados y con estados visibles.

### M03 · Una captura de Wallet puede quedar sin registrar al cambiar de espacio

**Riesgo en código.** El trabajador recibe pago y sesión, sin identificador del espacio. Si comienza en el otro proceso, la sesión puede pertenecer a otro almacén. El método de recepción devuelve falso ante sesión distinta o duplicado y el trabajador no distingue esos motivos. Un evento legítimo podría finalizar sin persistirse. No se realizó ningún pago.

Ver [WalletCaptureWorker.kt L29](app/src/main/java/com/gastos/WalletCaptureWorker.kt#L29), [WalletCaptureWorker.kt L49](app/src/main/java/com/gastos/WalletCaptureWorker.kt#L49) y [WalletPaymentStore.kt L77](core/data/src/main/java/com/gastos/storage/WalletPaymentStore.kt#L77).

**Criterio de cierre.** Vincular el trabajo al espacio que recibió la notificación, diferenciar duplicado, revocación y espacio no disponible, y mantener el control de consentimiento. Simular cambio de espacio entre recepción y ejecución. El movimiento debe aparecer una sola vez en el origen o quedar rechazado explícitamente si se revocó el permiso.

### M04 · Personalizar Inicio guarda cambios que la pantalla nueva ignora

**Reproducido en el móvil.** Se guardó la tarjeta de balance como oculta y se colocó la de límites mensuales en primer lugar. Los ajustes persistieron y el balance siguió visible. Esto también puede frustrar la intención de ocultar importes delante de otras personas.

El editor usa el panel previo y la pantalla nueva dibuja las tarjetas en orden fijo. Ver [MainActivity.kt L1040](app/src/main/java/com/gastos/MainActivity.kt#L1040), [MainActivity.kt L1272](app/src/main/java/com/gastos/MainActivity.kt#L1272), [DashboardScreen.kt L108](feature/dashboard/src/main/java/com/gastos/feature/dashboard/DashboardScreen.kt#L108) y [WorkspaceHome.kt L211](app/src/main/java/com/gastos/WorkspaceHome.kt#L211).

**Criterio de cierre.** Definir el catálogo de tarjetas de cada espacio y compartirlo entre editor e Inicio. Migrar los identificadores antiguos. Verificar ocultación y orden en pantalla después de cerrar, cambiar de espacio y volver. Mientras tanto, retirar del editor las opciones sin efecto.

### M05 · El widget compacto recorta las etiquetas en su tamaño mínimo

**Reproducido en el móvil.** A 110 × 40 dp se recortan las dos etiquetas. A 40 dp de altura los botones de los dos formatos miden 32 dp de alto. El cálculo de texto supone al menos 56 dp de alto, mientras los dos XML admiten 40. Ver [mediciones](#widgets-de-android), [WidgetScanTextSize.kt L58](app/src/main/java/com/gastos/widget/WidgetScanTextSize.kt#L58), [widget_escaner_rapido_info.xml L1](app/src/main/res/xml/widget_escaner_rapido_info.xml#L1) y [widget_escaner_rapido_4x1_info.xml L1](app/src/main/res/xml/widget_escaner_rapido_4x1_info.xml#L1).

**Criterio de cierre.** Adaptar la composición a la altura real y reservar 48 dp de superficie táctil cuando sea posible. Si el diseño no cabe, elevar el mínimo declarado o usar una variante compacta accesible. Verificar con tamaño de fuente normal y ampliado, los dos idiomas y un widget anclado y redimensionado.

### M06 · El aviso de IA se abre en español con FinAI en inglés

**Reproducido en el móvil.** Con Personal en México, Inicio en inglés y sin clave ni plan, los accesos de cámara y documento llegaron a «¿Cómo quieres usar la IA?». El texto de captura contiene además una referencia fija al IVA. El widget del escritorio sigue el idioma del sistema por diseño. El fallo observado ocurre dentro de la aplicación.

Ver [AiJitSheet.kt L49](feature/chatbot/src/main/java/com/gastos/feature/chatbot/AiJitSheet.kt#L49), [AiJitSheet.kt L72](feature/chatbot/src/main/java/com/gastos/feature/chatbot/AiJitSheet.kt#L72), [MainActivity.kt L1563](app/src/main/java/com/gastos/MainActivity.kt#L1563) y [WidgetScanLocale.kt L14](app/src/main/java/com/gastos/widget/WidgetScanLocale.kt#L14).

**Criterio de cierre.** Llevar el aviso y sus acciones a recursos ES/EN, adaptar los términos fiscales a la región y usar los importes localizados de la oferta cuando proceda. Validar cámara, documento y voz con el sistema y la aplicación en idiomas distintos. Comprobar el flujo sin configurar IA.

### M07 · Inicio y Análisis usan reglas regionales diferentes

**Riesgo en código.** Inicio utiliza por defecto la región de visualización elegida. Análisis pasa explícitamente la configuración local de la interfaz, compuesta con el país del sistema. Con el teléfono en España y el perfil en México pueden variar los separadores y la posición del símbolo entre pantallas.

Ver [WorkspaceSettings.kt L20](app/src/main/java/com/gastos/WorkspaceSettings.kt#L20), [MainActivity.kt L347](app/src/main/java/com/gastos/MainActivity.kt#L347), [SupportedCurrencies.kt L97](core/domain/src/main/java/com/gastos/domain/model/SupportedCurrencies.kt#L97) y [StatisticsScreen.kt L27](feature/dashboard/src/main/java/com/gastos/feature/dashboard/StatisticsScreen.kt#L27).

**Criterio de cierre.** Centralizar el formato de importes con idioma, país elegido y divisa explícitos. Verificar la misma cantidad en Inicio, Análisis, detalle y asistente con ES, MX, GB y US. Cambiar solo el idioma no debe modificar el valor, la moneda ni la disponibilidad de Autónomo.

### M08 · Movimientos vuelve a preguntar qué se quiere añadir

**Reproducido en el móvil.** Tanto desde Gastos como desde Ingresos, «+ Añadir» muestra las dos opciones. Las pestañas son filtros de dos listados con editores distintos. La selección queda dentro de Movimientos y el botón superior abre el mismo diálogo global que Inicio.

Ver [MovementsScreen.kt L29](app/src/main/java/com/gastos/MovementsScreen.kt#L29), [MainActivity.kt L963](app/src/main/java/com/gastos/MainActivity.kt#L963) y [MainActivity.kt L1612](app/src/main/java/com/gastos/MainActivity.kt#L1612).

**Criterio de cierre.** Conservar los filtros y abrir directamente el editor adecuado. En Gastos mostrar «+ Gasto» o «+ Expense». En Ingresos mostrar «+ Ingreso» o «+ Income». Solo el acceso general de Inicio necesita preguntar el tipo. Al guardar o cancelar, mantener pestaña, búsqueda y posición. Probar también el botón Atrás.

## Hallazgo de prioridad baja

### B01 · Cinco pruebas fiscales dependen del país dejado por la prueba anterior

**Reproducido en el móvil.** Después del escenario de México fallaron dos pruebas de edición de impuestos, una de Inicio y dos de formularios compactos. Al solicitar Autónomo con país MX la aplicación mantuvo correctamente Personal. La prueba de control cambió el país a ES y, al repetir la suite, la preparación de cada prueba pudo activar Autónomo. Pasaron 40 de 40. No se modificó la lógica de la aplicación para lograrlo.

Los preparativos de [DocumentTaxUiTest.kt L34](app/src/androidTest/java/com/gastos/di/DocumentTaxUiTest.kt#L34), [EssentialUiTest.kt L63](app/src/androidTest/java/com/gastos/di/EssentialUiTest.kt#L63) y [ManualCompactUiTest.kt L55](app/src/androidTest/java/com/gastos/di/ManualCompactUiTest.kt#L55) establecen el modo sin fijar España. Véanse [SettingsRepository.kt L90](feature/settings/src/main/java/com/gastos/feature/settings/SettingsRepository.kt#L90) y [el control regional](dev-docs/validation/2026-12-27/auditoria-2.0/probes/RegionControl.kt).

**Criterio de cierre.** Preparar expresamente país, modo e idioma en las pruebas que los necesiten y restaurar el estado inicial al salir. Ejecutar en orden inverso y después de México. El modo Autónomo debe seguir bloqueado fuera de España.

## Sheets y Drive

Se consultó con las API reales **un único libro independiente de QA**. Se validaron la marca de auditoría, la referencia del libro, la propiedad, el permiso de edición y el estado privado. Se verificó que el identificador enlazado correspondía al único archivo con esa marca. No se accedió a los movimientos del libro personal.

El primer intento desde el espacio secundario se detuvo al no encontrar allí el vínculo QA. El vínculo seguía en el espacio original. Se abrió ese espacio de Dev para hacer la lectura y después se volvió a Personal · EUR. Se repuso el APK de pruebas previo de Dev. La revisión automática bloqueó combinar el cambio de espacio con escrituras de Sheets y Drive por el riesgo de modificar otro libro. La comprobación posterior se limitó a leer el destino identificado.

| Hoja | Filas ocupadas | Fórmulas | Errores | Filtro | Comprobación destacada |
|---|---:|---:|---:|---|---|
| Facturas Recibidas | 2 | 0 | 0 | Sí | Documento único, 121 € de total, 100 € de gasto computado y 21 € deducibles. |
| Ingresos | 2 | 0 | 0 | Sí | Ingreso de 242 €, base 200 €, cuota 42 € y referencia del cliente sintético. |
| Productos | 2 | 0 | 0 | Sí | Línea de 121 € asociada al identificador de la compra. |
| Impuestos | 3 | 0 | 0 | Sí | Dos identificadores vinculados y cuotas de 21 € y 42 €. |
| Trimestres | 66 | 0 | 0 | Sí | En el caso de prueba el resultado de IVA es 21 €, el rendimiento es 90 € y el resultado del modelo 130 es 18 €. |
| Notas | 24 | 0 | 0 | Sí | Supuestos, periodo, 303, 130 y aviso presentes. |
| Resumen | 9 | 5 | 0 | No | Un gráfico. Las cuatro cifras comprobadas con fórmula dan 121 €, 242 €, 121 € y 0 €. |
| Análisis personal | 3 | 1 | 0 | No | La fórmula ajena a la exportación `=1+2` sigue presente y devuelve 3. |

Se contaron filas con valores introducidos, incluidas las cabeceras. Las ocho hojas tenían una fila fija. Los seis filtros cubrían el ancho esperado. Se buscaron errores de cálculo en todas las celdas devueltas y se cotejaron los valores clave contra el conjunto sintético. **Seis fórmulas, cero celdas con error.** El recuento no implica que se comprobara algebraicamente cada fórmula para cualquier dato posible.

Trimestres y Notas son valores exportados. Una edición manual en otra pestaña no garantiza que cambien hasta la próxima exportación. Conviene indicar en el libro la fecha de generación, el espacio y el periodo de los datos. El libro inspeccionado usa el caso fiscal de 121 € y 242 €. Las cifras de 9,40 € y 3,35 € corresponden a otra preparación del libro para las pruebas de chat.

**Cobertura pendiente.** Escritura y relectura, reintentos sin red, restauración desde Drive, transferencia de escritor y migración de un libro antiguo en dos instalaciones de orden inverso. Se recomienda repetirlos con un destino QA explícito por espacio y una comprobación previa sin escrituras. No ejecutar esas pruebas sobre los libros de usuarios.

## Widgets de Android

El teléfono detectó los dos proveedores y declaró compatibilidad con la solicitud de anclaje. Se construyeron y midieron las vistas reales de Android en cinco dimensiones y con dos configuraciones de idioma de aplicación. Ambas acciones tenían gestor de pulsación y descripción accesible. Las dimensiones siguientes están expresadas en dp.

| Formato | Espacio asignado | Cada botón | Etiquetas | Observación |
|---|---|---|---|---|
| 2 × 1 | 110 × 40 | 48 × 32 | Ambas recortadas | Mínimo declarado por la aplicación. |
| 2 × 1 | 160 × 56 | 73 × 48 | Completas | Escanear y Adjuntar visibles. |
| 2 × 1 | 176 × 72 | 81 × 64 | Completas | Espacio adicional para pulsar. |
| 4 × 1 | 250 × 40 | 118 × 32 | Completas | Altura de pulsación reducida. |
| 4 × 1 | 360 × 56 | 173 × 48 | Completas | Ambas acciones visibles. |

El sistema estaba en español. Las etiquetas del widget siguieron ese idioma en ambas configuraciones. En la aplicación aislada se lanzaron además los dos accesos con las intenciones reales de cámara y documento, hasta el aviso de IA. La oferta desde Inicio solicita solo el formato 2 × 1 mediante [MainActivity.kt L1050](app/src/main/java/com/gastos/MainActivity.kt#L1050) y [WidgetPin.kt L31](app/src/main/java/com/gastos/widget/WidgetPin.kt#L31). Recomiendo mostrar una vista previa de ambos tamaños o indicar dónde se encuentra el 4 × 1.

Se evitó modificar el escritorio del propietario. Falta comprobar el anclaje real, la restauración del widget, el redimensionamiento en distintos lanzadores, un sistema íntegramente en inglés, TalkBack y escalas grandes de texto.

## Navegación, idiomas, IA y privacidad

- **Diseño.** En la [captura previa de Inicio](dev-docs/validation/2026-12-27/finai-2.0/inicio.png) el balance y las acciones principales tienen buena jerarquía. Mantendría la marca y la separación superior. El código aplica el área segura y 18 dp adicionales en [WorkspaceHome.kt L40](app/src/main/java/com/gastos/WorkspaceHome.kt#L40). Para pantallas estrechas probaría primero el selector de espacio con letra grande y con textos largos en inglés.
- **Particulares internacionales.** Se comprobó que México mantiene el espacio Personal con MXN y que se puede seleccionar otra región en inglés. No inferir el perfil fiscal por idioma, comercio o moneda. La región debe elegirse independientemente del idioma.
- **Chat.** [ChatbotViewModel.kt L976](feature/chatbot/src/main/java/com/gastos/feature/chatbot/ChatbotViewModel.kt#L976) procesa las consultas de gasto reconocidas antes de exigir configuración de IA. En esta auditoría se verificó la apertura del chat local sin credenciales. Las [tres preguntas y capturas previas](FINAI-2.0.md) son evidencia histórica. No se regeneró aquí el escenario de banana ni se consultaron movimientos reales.
- **Permisos y datos.** El [manifiesto](app/src/main/AndroidManifest.xml#L15) desactiva la copia automática de Android y el tráfico en claro. El proveedor de archivos no está exportado y el servicio de notificaciones declara el permiso de enlace de Android. Se revisó la separación de cuentas y destinos en código. No se hizo una evaluación ofensiva ni se certifica la seguridad integral.
- **Servicios externos.** El Worker y la facturación se probaron localmente. La ejecución previa del plan gestionado obtuvo `403 SIN_SUSCRIPCION`. El estado actual de esa suscripción no se ha verificado. No se hicieron compras, peticiones facturables a Gemini, despliegues ni cambios en Google Play.

## Orden de corrección

1. **Proteger los destinos y las copias.** Resolver A01–A03 y M01–M03. Probar migración y restauración en los dos sentidos antes de cambiar la identidad de libros existentes. No eliminar información previa durante la transición.
2. **Conciliar las cifras.** Resolver A04–A06 y M07. Contrastar el mismo conjunto de documentos en Inicio, Análisis, Cierre, exportación y consulta local, explicando las exclusiones propias de cada vista.
3. **Eliminar pasos y opciones engañosas.** Resolver M04–M06 y M08. Verificar los dos idiomas, teléfono pequeño, fuente ampliada y acceso desde widget con y sin configuración de IA.
4. **Repetir la regresión.** Corregir B01 antes del siguiente pase. Repetir las pruebas con dos instalaciones y dos libros QA exclusivos, comprobar copias y exportaciones reales, y documentar por separado las integraciones que requieran una suscripción activa.

## Evidencias y reproducción

La [versión navegable](dev-docs/validation/2026-12-27/auditoria-2.0/index.html) permite abrir cada hallazgo por separado. El [registro de resultados](dev-docs/validation/2026-12-27/auditoria-2.0/resultados.json) contiene los nombres y estados de los métodos del móvil, la comparación de ambos pases y las observaciones sin direcciones de correo, tokens ni identificadores de libros. En las ejecuciones incluidas, el estado 0 significa superada y −2 indica fallo de aserción o espera.

Las pruebas auxiliares están fuera de los conjuntos de pruebas normales. El [script opcional de Gradle](dev-docs/validation/2026-12-27/auditoria-2.0/audit.gradle) incorpora los casos solo si se le pasa expresamente con `-I`. La [prueba de trimestre](dev-docs/validation/2026-12-27/auditoria-2.0/dashboard/QuarterAudit.kt) puede repetirse en la JVM con el entorno de compilación del proyecto.

```bash
./gradlew -I dev-docs/validation/2026-12-27/auditoria-2.0/audit.gradle :feature:dashboard:testDebugUnitTest --tests com.gastos.feature.dashboard.QuarterAudit
```

- [Lectura de Sheets y medición de widgets](dev-docs/validation/2026-12-27/auditoria-2.0/probes/ReadOnlyAudit.kt) requiere Dev, espacio original y enlace QA existente para el método de Sheets. El escenario depende del trimestre del juego de datos.
- [Interfaz y ajustes](dev-docs/validation/2026-12-27/auditoria-2.0/probes/IsolatedUiAudit.kt), [control regional](dev-docs/validation/2026-12-27/auditoria-2.0/probes/RegionControl.kt) y [programación de copias](dev-docs/validation/2026-12-27/auditoria-2.0/probes/ScheduleAudit.kt) solo admiten el paquete aislado de pruebas. Usar una instalación desechable sin cuentas. La prueba de copias se ejecuta en dos procesos sucesivos, con el mismo origen, antes y después de abrir el otro espacio.
- Los resultados de estas comprobaciones describen el árbol de trabajo auditado. Las referencias a líneas pueden cambiar al editar los archivos.
