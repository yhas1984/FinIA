# Correcciones de Lint en las bibliotecas de FinAI

27 de diciembre de 2026 · [Resultados por módulo y batería de pruebas](dev-docs/verificacion-lint.json) · [Auditoría fiscal anterior](CORRECCIONES-LIBRO-FISCAL.md)

Los doce informes de Android Lint de la variante Debug, uno de la aplicación y once de bibliotecas, terminan con **0 errores, 0 advertencias y 0 sugerencias**. El punto de partida eran 162 advertencias y 2 sugerencias en las bibliotecas. El desglose inicial se conserva en el registro de resultados.

## Tratamiento de las 164 incidencias

| Incidencias | Total | Cambio |
|---|---:|---|
| Plurales | 57 | Se usaron recursos de cantidad en español e inglés para 13 mensajes. Los resúmenes con varios recuentos ahora emplean etiquetas independientes. Se corrigieron los porcentajes literales que parecían argumentos de formato y se retiraron seis textos sin referencias en ambos idiomas. |
| Extensiones KTX | 46 | Se migraron las conversiones de URI, la creación de mapas de bits y las ediciones de preferencias. Las escrituras que requieren confirmación conservan el resultado de disco. |
| Tipografía y ortografía | 23 | Se sustituyeron los puntos suspensivos y se identificó el periodo anual como «Año completo». |
| Estado y ciclo de vida | 9 | Los modelos de vista reciben `SavedStateHandle` por inyección. Las pruebas proporcionan sus propias instancias. Se retiró una llamada vacía al finalizar el chat. |
| Compose | 8 | Se corrigieron el orden y los valores predeterminados de los modificadores, el estado numérico y la medición del alto de la ventana. |
| Catálogo y versiones | 6 | `org.json:json` 20261213 para pruebas y Play Integrity 1.7.0 se declaran en el [catálogo](gradle/libs.versions.toml). |
| Espacio, EXIF y versión mínima | 5 | La copia previa a migraciones y la restauración comprueban con `StatFs` el espacio inmediatamente disponible, sin contar cachés recuperables. Se usa AndroidX ExifInterface 1.4.2 y se eliminó la rama de idioma anterior a la versión mínima. |
| Cliente HTTP de Google | 10 | Dos métodos de la misma dependencia se notificaban en cinco bibliotecas. Se verificó el descarte de las clases que los implementan. |

## Alcance de las dos excepciones

- **Escritura en disco.** [Una función](core/common/src/main/java/com/gastos/extension/PreferenceEdits.kt) conserva `SharedPreferences.Editor.commit()` porque AndroidX `edit(commit = true)` devuelve `Unit`. La excepción `UseKtx` solo se aplica a esa función. [La prueba de Sheets](feature/backup/src/test/java/com/gastos/feature/backup/SheetsLinkingTest.kt) fuerza el fallo del guardado y comprueba que se comunica al llamante.
- **TLS.** La [configuración compartida](gradle/lint-google-http-client.xml) aplica la excepción que ya tenía la app a `backup`, `chatbot`, `incomes`, `invoices` y `voice`. Solo coincide con la ruta de caché del JAR `google-http-client-2.2.1` con huella `a6d4fa5ccafb377d8533a9c05e1771c87a1d16dd`. El cliente de Google sigue incluyendo los métodos opcionales. Un cambio de versión o de huella vuelve a exponerlos a Lint. Los servicios de FinAI utilizan el transporte predeterminado. La [integración continua](.github/workflows/android.yml) revisa las referencias directas a los métodos que desactivarían la validación y analiza los doce módulos. Las [reglas de distribución](app/proguard-rules.pro) impiden que R8 integre los auxiliares en otros métodos y exigen su eliminación. La compilación superó `-checkdiscard`. Se comprobó el descarte de `SslUtils$1` y `SslUtils$2` en `usage.txt` y la ausencia de sus identificadores y de los métodos de desactivación en el DEX de distribución.

## Pruebas

| Ejecución | Pasaron |
|---|---:|
| Android JVM en 11 módulos con pruebas, incluidas las 40 fiscales | 1.442 |
| Backend Worker con TypeScript comprobado | 155 |
| Backend de facturación | 7 |
| NE2213 · datos, migraciones, copias y recursos | 83 |
| NE2213 · interfaz y navegación | 39 |
| NE2213 · Wallet e informes | 13 |
| NE2213 · lector de documentos | 5 |
| NE2213 · autorización existente, Sheets y Drive | 3 |
| **Total** | **1.747** |

Los XML de JUnit y las salidas de AndroidJUnitRunner se verificaron sin fallos ni omisiones en las baterías seleccionadas. Se forzó la ejecución de los tests JVM. Las compilaciones Kotlin trataron los avisos como errores. Se añadieron dos pruebas JVM para el disco lleno y el fallo al guardar una confirmación, y dos [pruebas Android](app/src/androidTest/java/com/gastos/LocalizedQuantityTest.kt) que verifican las cantidades 0, 1 y 2 en los 13 mensajes y un resumen con recuentos mixtos en cada idioma.

## Comprobación en el móvil

Se ejecutaron 143 casos por USB en un NE2213 con Android 16, API 36. Las pruebas locales usaron paquetes aislados. Las tres [pruebas reales de Google](app/src/androidTest/java/com/gastos/di/IndependentSheetsAuditTest.kt) usaron FinAI Dev y exigieron un libro existente, privado y editable, con coincidencia de propietario, marcador y enlace de QA. Se mantuvo la instalación personal.

Se comprobaron las ocho pestañas, las fórmulas, los valores efectivos, las cabeceras, los filtros y el gráfico del libro. Los importes sintéticos de los modelos 303 y 130 pasaron de 21,00 € y 18,00 € a 52,50 € y 54,00 € al aumentar un ingreso y cambiar la deducibilidad de un gasto. Volvieron a los valores iniciales al restaurar la copia. La prueba de Drive subió, leyó y eliminó un archivo temporal cifrado. No se crearon libros adicionales.

Los escenarios opcionales con documentos personales, otras cuentas, grabaciones de demostración o llamadas de pago a Gemini quedaron fuera de esta batería. La compilación de distribución se usó solo para verificar la optimización. No se publicó ni se instaló en el teléfono.
