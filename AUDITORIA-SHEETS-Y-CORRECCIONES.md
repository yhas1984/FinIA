# FinAI · Correcciones y auditoría de Google Sheets

La [auditoría posterior en el teléfono y en Google](AUDITORIA-MOVIL-Y-DRIVE.md) incluye las comprobaciones en un libro privado independiente y los resultados de la repetición.

**27 de diciembre de 2026 UTC** · Base de comparación [1.9.22, revisión `769f746`](AUDITORIA-1.9.22.md) · Cambios locales sin desplegar

Se corrigieron los nueve hallazgos de la aplicación y se revisaron las seis pestañas del libro genérico y las dos adicionales del perfil de autónomo. Se usaron datos sintéticos, la lógica real de la app y solicitudes de Google Sheets inspeccionadas con un servicio simulado. No se conectó una cuenta de Google ni se modificó ningún libro existente.

## Efectos para quien ya usa la aplicación

- Los informes CSV generados antes del cambio conservan sus importes antiguos. Conviene volver a generar los que contengan ingresos, retenciones o recargos.
- El libro mantiene la versión de esquema 11. La revisión de escritura pasa a 2. Al sincronizar la instantánea completa con la nueva versión, se reconsideran los documentos ya enviados y los bloques fiscales. Se conservan las claves del libro y sus pestañas.
- Las sesiones de Wallet anteriores sin fecha de consentimiento toman como límite la primera inicialización de la sesión tras la actualización. Se descartan los avisos previos a ese límite, aunque sigan visibles.
- Tras actualizar desde Google Sign-In, hay que volver a elegir la misma cuenta en Copias de seguridad para reanudar Sheets y Drive. El enlace se busca por el identificador de Google de esa cuenta.
- El Worker deberá desplegarse para que las correcciones tengan efecto en el servicio. No se han migrado ni comprobado registros de producción ni se ha publicado una versión de Android.

## Los nueve hallazgos

| Nº | Corrección aplicada | Comprobación |
|---|---|---|
| 1 | [Informes](feature/backup/src/main/java/com/gastos/feature/backup/BackupViewModel.kt) emplea el generador general para CSV y PDF. La opción de gestoría conserva el libro de gastos. Un filtro vacío devuelve un aviso. | Prueba del ViewModel hasta el fichero con ingresos, gastos sin desglose, filtros y resultado vacío. |
| 2 | [Cargos fiscales](feature/backup/src/main/java/com/gastos/feature/backup/FiscalCharges.kt) distingue IVA, recargo y retención. Se conservan los impuestos originales. Los solapamientos ambiguos se excluyen y se indican para revisión. | Una base de 100 €, IVA de 21 € y recargo de 5,20 € da una base de 100 €, IVA de 21 € y un pago de 126,20 €. Dos bases independientes de 100 € siguen sumando 200 €. |
| 3 | El [libro de recibidas](feature/backup/src/main/java/com/gastos/feature/backup/FinancialReportWriter.kt) valida el bruto y el neto. «Monto» suma el total registrado. En varios tipos se reparte el ajuste del documento proporcionalmente a las bases, con redondeo acumulado. | Con base 100 €, IVA 21 € y retención 15 €, ambas representaciones producen 106 €. Se conserva el formato de 20 columnas y el JSON original. |
| 4 | Las [vinculaciones](backend/worker/src/subscriptions.ts) y las reservas de cuota vuelven a comprobar la cuenta dentro de la transacción. Las [tareas programadas](backend/worker/src/cron.ts) releen el estado y la titularidad antes de escribir. Las lecturas REST por lotes se ordenan por nombre de documento. | Borrado durante la consulta a Play, la caducidad y la conciliación de reembolsos. Renovación concurrente y respuesta REST desordenada. |
| 5 | La [baja](backend/worker/src/account.ts) bloquea nuevos vínculos y procesa lotes de 250 hasta agotar cada colección. Un reintento continúa con las referencias restantes. | 499, 500 y 501 operaciones, interrupción después del primer lote y conservación de otra cuenta. |
| 6 | El [ciclo de cuota](backend/worker/src/quota.ts) se calcula desde el día original en UTC, con límite en la fecha de vencimiento. | Meses 24, 25 y 36, febrero bisiesto y ordinario, límite exacto y último periodo corto. |
| 7 | Restaurar elimina la marca de retención. La purga comprueba de nuevo que la compra siga desvinculada y repara marcas antiguas de compras vinculadas. | Pago único y suscripción restaurados, más una compra antigua con marca vencida. |
| 8 | El [gestor de suscripción](core/data/src/main/java/com/gastos/data/account/AccountSubscriptionManager.kt) devuelve el resultado del segundo intento. Un error transitorio de renovación no basta para desactivar la suscripción. | Sesión anterior rechazada y nueva respuesta activa, estados inactivos y dispositivos desvinculados. |
| 9 | [Wallet](app/src/main/java/com/gastos/WalletNotificationService.kt) comprueba la fecha del pago y la de publicación contra la sesión de consentimiento, tanto en directo como al reconectar. | Límites de tiempo, avisos anteriores y futuros y renovación de sesión. |

**Criterio fiscal.** La conciliación usa la tolerancia de dos unidades mínimas de la moneda que define el dominio. El CSV mantiene dos decimales. Los campos originales de un componente describen ese impuesto y pueden compartir base. No se debe sumar la columna de bases de Impuestos para reconstruir los totales de facturas. Se mantiene la compatibilidad con documentos antiguos donde los agregados solo describen una línea de IVA y el desglose contiene tipos y bases distintos. El libro CSV exige que el total cuadre. Esta revisión comprueba coherencia interna y no certifica el cumplimiento tributario.

## Auditoría por pestaña

| Pestaña | Alcance y resultado |
|---|---|
| **Facturas Recibidas** · Received Invoices | 30 columnas genéricas y 34 fiscales. Se separó el recargo del IVA y se evitó que la primera línea exenta o un porcentaje predeterminado ocultaran el desglose. Las columnas del importe conservan su posición al cambiar de perfil en español e inglés. |
| **Ingresos** · Income | 28 columnas genéricas y 33 fiscales. Se comprobó el importe cobrado, los datos de retención y la combinación de ingresos actuales y heredados. Se corrigió el cómputo de bases y cuotas con recargo. |
| **Productos** · Products | 20 columnas. Se verificaron el vínculo con el documento, el total con impuesto incluido y la conversión. Se impidió reutilizar durante una baja una fila de producto cuyo UUID también pertenece a un movimiento remoto del otro tipo. |
| **Impuestos** · Taxes | 13 columnas. Cada componente conserva base, cuota, moneda y efecto originales. Se probó la conservación de los cuatro componentes de una compra y un ingreso con recargo. Los borrados distinguen gasto e ingreso. |
| **Resumen** · Summary | Se revisaron las referencias a columnas físicas tras insertar o mover columnas y renombrar hojas, los separadores regionales de fórmulas, los importes sin cambio disponible, el balance y el gráfico. Los filtros de año y mes B9 y B10 se inicializan solo al crear la hoja. |
| **Análisis personal** · Personal analysis | La sincronización financiera no escribe filas en esta hoja. Se comprobó la protección de notas, fórmulas y gráficos personales, y la inserción de la guía solo cuando la pestaña está libre. |
| **Trimestres** · perfil fiscal | Se corrigieron los documentos futuros del trimestre actual, el cambio de periodo según Madrid, la reaparición de bases ambiguas por otra vía de cálculo y las filas sobrantes de informes más largos. La sincronización incremental utiliza el conjunto completo de movimientos para los resúmenes. |
| **Notas** · perfil fiscal | Se corrigió la aparición de pagos del 130 cuando está desactivado y se muestra el aviso de configuración. También se limpian filas antiguas y se conservan las columnas personales. |

### Protección del libro

- El [plan de escritura](feature/backup/src/main/java/com/gastos/feature/backup/SheetsWorkbookPlan.kt) reserva columnas personales con contenido aunque no tengan cabecera, detecta identidades duplicadas y usa índices para localizar filas. Si no se puede comprobar que una pestaña inicial está vacía, se detiene la inicialización antes de eliminarla.
- El [motor de sincronización](feature/backup/src/main/java/com/gastos/feature/backup/SheetsWorkbookEngine.kt) lee las pestañas fiscales al volver a mostrarlas y actualiza la cobertura de los filtros en cambios de perfil. Una escritura extensa puede necesitar varias peticiones. Se mantiene junta cada fila física y se verifica el marcador del último lote si se pierde la respuesta. Un fallo intermedio puede dejar cambios parciales hasta el reintento.
- La [recuperación](feature/backup/src/main/java/com/gastos/feature/backup/SheetsRecoveryPlan.kt) restaura Trimestres y Notas según el orden de las filas y las columnas administradas. Antes se buscaban UUID en bloques que usan rótulos repetidos. Las tablas de documentos mantienen la restauración por identidad.
- El [control de sincronización](feature/backup/src/main/java/com/gastos/feature/backup/SheetsSyncManager.kt) detecta el cambio de trimestre y la llegada de fechas antes futuras en la siguiente sincronización. No crea una tarea nueva a medianoche.

## Correcciones de Android Lint

La revisión inicial de `:app:lintDebug` registró 44 advertencias. El desglose conserva los identificadores del análisis original.

| Avisos | Reglas | Cambio |
|---:|---|---|
| 21 | AndroidGradlePluginVersion, GradleDependency y NewerVersionAvailable | Actualizados el [wrapper](gradle/wrapper/gradle-wrapper.properties) y el [catálogo](gradle/libs.versions.toml). Se usa el [soporte de Kotlin de AGP](https://developer.android.com/build/migrate-to-built-in-kotlin). El procesador de Hilt lee los metadatos de la misma versión de Kotlin que compila la app. |
| 2 | UseTomlInstead | Guava y las pruebas de Room usan el catálogo común. |
| 2 | OldTargetApi y AppBundleLocaleChanges | Compilación con 37.1, objetivo 37, mínimo 26. Se empaquetan español e inglés juntos para poder cambiar de idioma sin conexión. |
| 3 | ConfigurationScreenWidthHeight y ModifierParameter | La barra inferior usa el ancho de la ventana en Compose. El botón flotante y la marca del asistente siguen el orden y los valores predeterminados de Compose. |
| 2 | ApplySharedPref y UseKtx | El borrado de cuenta [comprueba la escritura en disco](app/src/main/java/com/gastos/di/AppModule.kt). Se mantiene el resultado booleano de `commit()` para poder detectar un fallo. |
| 12 | IconLauncherShape, IconLocation, ObsoleteSdkInt y UnusedResources | Se conservan los iconos adaptativos disponibles desde API 26 y se retiran los mapas de bits para sistemas anteriores. Un único icono de notificación en el módulo común sustituye a las tres copias. Se retiran cinco recursos sin uso. |
| 2 | TrustAllX509TrustManager | Los métodos vacíos pertenecen al cliente HTTP de Google. Se tratan por separado a continuación. |

Al renovar las herramientas y consultar los repositorios, Lint indicó otras 13 actualizaciones de bibliotecas, incluidas Compose, Lifecycle y WorkManager. Se actualizaron también.

**TLS.** El cliente de Google actualizado sigue incluyendo dos métodos vacíos de `SslUtils$1`. Los servicios usan el transporte predeterminado `NetHttpTransport()`. La [excepción de Lint](gradle/lint-google-http-client.xml) se limita al JAR 2.2.1 identificado por la huella de su caché. No cubre el código de la app ni otras versiones. La compilación de distribución [exige a R8](app/proguard-rules.pro) que elimine las implementaciones opcionales de confianza y verificación de nombre de host, e impide que se integren en otros métodos. Se sigue la [comprobación de descarte de Android](https://developer.android.com/topic/performance/app-optimization/troubleshooting-rules). En desarrollo no se reduce el código del JAR.

**Cuenta de Google.** El acceso a Sheets y Drive se adaptó al [flujo de autorización de Android](https://developer.android.com/identity/authorization). Se requieren ambos permisos de Drive y se consulta la identidad de la cuenta autorizada antes de guardar su selección. El token de acceso no se guarda en las preferencias. Las [pruebas de autorización](feature/backup/src/test/java/com/gastos/feature/backup/SheetsAuthorizationTest.kt) simulan Google y validan identidad, correo verificado, permisos parciales y ausencia de token. La [prueba de cierre de sesión](feature/backup/src/test/java/com/gastos/feature/backup/SheetsLinkingTest.kt) verifica que otra cuenta no herede el libro vinculado.

## Correcciones del compilador Kotlin

Se recompilaron los módulos de Android, las pruebas locales, las pruebas instrumentadas y el servicio de facturación con los avisos de Kotlin tratados como errores. El [script de verificación](scripts/kotlin-warnings-as-errors.gradle) actúa solo en la invocación que lo incluye. Las pruebas de desarrollo se ejecutaron sin caché de compilación ni compilación incremental.

- **Resultados de operaciones.** El código auxiliar [registra fallos sin datos de la operación](core/common/src/main/java/com/gastos/extension/BestEffort.kt) y propaga cancelaciones. El borrado de cuenta indica una limpieza parcial si falla un cierre de sesión. El guardado de imágenes cancelado deja de marcar el documento anterior. Si falla la reversión de una restauración, se conserva el registro para su recuperación.
- **Compose y Android.** Se actualizaron los paneles inferiores, pestañas, iconos, pruebas de Compose, lecturas de PDF y campos de contraseña. El [campo de recuperación](feature/backup/src/main/java/com/gastos/feature/backup/BackupPasswordField.kt) delega en el sistema la visibilidad temporal del último carácter. Sustituye el temporizador fijo de un segundo. Las pruebas de este campo cubren la política de ocultación y la validación del contenido, sin cronometrar el teclado real.
- **Facturación y datos.** La app y los dobles de prueba consultan los productos de Google Play mediante `productsList`. Se corrigieron los accesos a valores nulos y las aserciones redundantes. Las pruebas de corrutinas declaran explícitamente el uso de la API de reloj de prueba.
- **Compatibilidad del cifrado.** Se retiraron las exclusiones de obsolescencia de varios archivos. Los cuatro almacenes existentes comparten una [función de compatibilidad](core/data/src/main/java/com/gastos/storage/EncryptedPreferences.kt) que conserva el alias y el formato de Jetpack Security. Solo esa función requiere una excepción local de obsolescencia para estas llamadas. La revisión no migra secretos ni cambia las claves del teléfono.

## Verificación

| Comprobación local | Resultado |
|---|---|
| Android, JVM | 1.394 pruebas en 11 módulos, 0 fallos, 0 omitidas. Se forzó la ejecución de todas las tareas con pruebas. |
| Sheets, incluido en Android | 186 pruebas en 18 clases de identidad, sincronización, recuperación, formatos, fórmulas y trimestres. La cifra no incluye las pruebas fiscales generales. |
| Worker | TypeScript sin errores y 155 pruebas superadas en ocho ficheros. |
| Facturación en Kotlin | 7 pruebas superadas. |
| APK de desarrollo y APK de pruebas | Compilados y con la firma de depuración verificada. La app tiene el identificador `com.gastos.ingresos.dev`, versión `1.9.22-dev`. |
| Compilador Kotlin | 0 avisos en 39 tareas de compilación. Se ejecutaron 25 de desarrollo y pruebas Android, 12 de distribución y 2 de facturación. Los mensajes de OpenJDK sobre la caché compartida de clases en la JVM de pruebas se contabilizan aparte. |
| Android Lint | `:app:lintDebug` con Lint 9.5.3 terminó con **0 errores y 0 advertencias**. El [informe local](app/build/reports/lint-results-debug.html) se regenera al ejecutar la tarea. No se usó un fichero de línea base. Se aplica la excepción limitada a los dos avisos de TLS descrita arriba. |
| Optimización de distribución | `:app:minifyReleaseWithR8` superó la comprobación de descarte. El [registro de eliminación](app/build/outputs/mapping/release/usage.txt) incluye `SslUtils$1`, `SslUtils$2` y `SslUtils`. El DEX generado tampoco contiene sus identificadores ni los métodos `trustAllSSLContext` o `trustAllHostnameVerifier`. No se publicó ni se instaló una versión de distribución. |
| Revisión de cambios | `git diff --check` correcto y sintaxis YAML de [integración continua](.github/workflows/android.yml) validada localmente. La automatización incluye las pruebas de ambos servicios, la instalación del SDK de compilación y el control de R8. |

**Total de pruebas unitarias y de servicios** · 1.556 superadas. Hay 46 más que las 1.510 de la base original. Los diez casos del parche histórico están integrados con el resto de las pruebas, entre ellas las de [exportación](feature/backup/src/test/java/com/gastos/feature/backup/BackupQuarterAndProGateTest.kt), [libro](feature/backup/src/test/java/com/gastos/feature/backup/FinancialReportWriterLedgerTest.kt), [renovación](core/data/src/test/java/com/gastos/data/account/AccountSubscriptionManagerRefreshTest.kt) y [Worker](backend/worker/test/audit.test.ts). No hace falta aplicar el parche.

**Instrumentación en el teléfono.** El NE2213 con Android 16 (API 36) completó las 13 pruebas con los APK posteriores a las correcciones de Kotlin. Se verificaron el modelo y el identificador de dispositivo antes de instalar por USB los paquetes `com.gastos.ingresos.dev` y `com.gastos.ingresos.dev.test`. La edición estable se mantuvo intacta. Las ejecuciones repetidas cuentan como 13 casos distintos, adicionales a las 1.556 pruebas unitarias y de servicios. El total es de **1.569 pruebas**.

Salida de ADB con los APK finales de desarrollo y pruebas, ambos con firma verificada.

```text
com.gastos.di.WalletCaptureRecoveryTest:........
com.gastos.di.FinancialReportTest:.....

Time: 1,995

OK (13 tests)
```

| Clase instrumentada | Resultado | Cobertura |
|---|---:|---|
| [WalletCaptureRecoveryTest](app/src/androidTest/java/com/gastos/di/WalletCaptureRecoveryTest.kt) | 8/8 | Consentimiento y reconexión, reintentos, concurrencia, avisos repetidos y revocación del permiso durante el guardado. Se simularon los avisos. |
| [FinancialReportTest](app/src/androidTest/java/com/gastos/di/FinancialReportTest.kt) | 5/5 | Identidad, fechas, filtros del CSV, cálculo de informes mixtos, paginación, renderizado del PDF y limpieza tras cancelar. |

**Evidencia de Sheets.** En las pruebas del [motor](feature/backup/src/test/java/com/gastos/feature/backup/SheetsWorkbookEngineTest.kt) se inspeccionan las peticiones y se aplican escrituras a una cuadrícula en memoria. Las de [sincronización](feature/backup/src/test/java/com/gastos/feature/backup/SheetsSyncSafetyTest.kt) simulan hasta 10.000 movimientos. Las de [recuperación](feature/backup/src/test/java/com/gastos/feature/backup/SheetsRecoveryPlanTest.kt) comprueban cabeceras, fórmulas, columnas personales y bloques fiscales. Se revisó el texto de las fórmulas. Queda fuera de esta prueba el recálculo de Google, el contenido de un libro concreto, las cuotas reales de la API y el comportamiento de servicios externos en producción.

### Repetición en un entorno de desarrollo

Con las dependencias disponibles, se pueden ejecutar las siguientes comprobaciones desde la raíz. En la auditoría se usaron las cachés locales de Gradle y una copia aislada del Worker con las versiones del archivo de bloqueo. Se desactivó la reutilización de resultados de las pruebas JVM.

```bash
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest testDebugUnitTest :feature:ai:compileDebugAndroidTestKotlin --init-script scripts/kotlin-warnings-as-errors.gradle --rerun-tasks --no-build-cache -Pkotlin.incremental=false --max-workers=3 -Dorg.gradle.parallel=false
./gradlew :app:minifyReleaseWithR8 :app:lintDebug --init-script scripts/kotlin-warnings-as-errors.gradle --no-build-cache -Pkotlin.incremental=false --max-workers=3 -Dorg.gradle.parallel=false
./gradlew -p backend/billing test --init-script "$PWD/scripts/kotlin-warnings-as-errors.gradle" --rerun-tasks --no-build-cache -Pkotlin.incremental=false
cd backend/worker
npm ci --ignore-scripts --no-audit --no-fund
npm run typecheck
npm test
```

Para repetir únicamente las 13 pruebas con un solo móvil conectado por ADB, ejecuta estos comandos desde la raíz tras compilar ambos APK de desarrollo. El parámetro `-r` actualiza la instalación de desarrollo existente.

```bash
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class com.gastos.di.WalletCaptureRecoveryTest,com.gastos.di.FinancialReportTest com.gastos.ingresos.dev.test/androidx.test.runner.AndroidJUnitRunner
```
