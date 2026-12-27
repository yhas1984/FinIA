# FinAI · Correcciones del libro fiscal de autónomos

27 de diciembre de 2026 · Perfil ES_AUTONOMO · Esquema 11 · Revisión de escritura y presentación 3

[Auditoría inicial](AUDITORIA-LIBRO-FISCAL.md) · [Línea base de las 40 pruebas](dev-docs/auditoria-fiscal/resultados.md) · [Pruebas integradas](feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt)

La [revisión posterior de las bibliotecas](CORRECCIONES-LINT-BIBLIOTECAS.md) recoge las correcciones de Lint y la nueva ejecución en el móvil y en el libro privado de pruebas. Los resultados de esta página corresponden a la ejecución fiscal anterior.

## Qué cambió

| Nº | Corrección | Resultado de control |
|---:|---|---|
| 1 | Se conserva el porcentaje de IVA declarado si reproduce la cuota al céntimo. Las cuotas sin casilla asignada quedan fuera de la 27 y se advierte que el resultado es parcial. | 0 diferencias de tipo en 29.703 combinaciones. Una venta de 19,99 € al 21 % lleva 4,20 € a la 09 y a la 27. |
| 2 | La retención se calcula también para exentos, no sujetos y operaciones al 0 %. | Base de 1.000 €, retención de 150 € y resultado de 50 € en estimación directa normal, sin otros ajustes. |
| 3 | El 130 usa la base de actividad conciliada, incluida la parte exenta de la factura mixta. Las bases solapadas se separan para revisión. | Se reconocen 1.500 € de ingreso en el caso de 1.000 € sujetos y 500 € exentos. |
| 4 | Al reconstruir los pagos previos se consultan las amortizaciones acumuladas y las correcciones propias de cada trimestre. Se mantiene la sugerencia automática separada del importe introducido. | El segundo trimestre descuenta 200 € del primero y propone 180 € en el ejemplo auditado. |
| 5 | La pantalla, el almacenamiento y el motor impiden arrastres del 130 en las casillas 05 y 15 del primer trimestre. | La compensación de IVA de la 110 se conserva. Un cero explícito en la 05 sigue siendo distinto del modo automático desde el segundo trimestre. |
| 6 | Se retiró el ajuste aditivo de difícil justificación. Si existe un importe antiguo se omite y se avisa. | En el caso general simplificado con 10.000 € positivos antes de este concepto, el gasto del 4T de 2026 es de 1.000 €. |
| 7 | Se distinguen las operaciones excluidas del 303 y del acumulado del 130. Se mantiene el aviso de base pendiente durante el año. Al escribir un tipo positivo en el formulario de ingresos se registra el tratamiento sujeto. | Un justificante desconocido no reduce el IVA y los ingresos con tratamiento pendiente se señalan y excluyen del cálculo. |
| 8 | El CSV para gestoría solo incluye gastos de actividad, con NIF, justificante e importes deducibles. Se informa del número de exclusiones. | Los gastos personales y sin clasificar quedan fuera. Cuando hay varios tipos, los importes deducibles del documento figuran solo en su primera fila. |
| 9 | El CSV de resumen respeta la activación individual de 303 y 130 e incluye los avisos del perfil y del cálculo. | Un perfil sin confirmar no exporta las casillas de los modelos. El perfil profesional exonerado del 130 conserva el 303 de 2026. |
| 10 | Se conservan perfiles confirmados por ejercicio. Al cambiar de año se solicitan de nuevo los datos anuales. El libro respeta el año elegido y vuelve a calcular el histórico disponible con el perfil correspondiente. | El 130 de 2027 solicita la referencia de 2025 y distingue el tipo del 19 % del 20 %, la exoneración y la modalidad especial. Con inicio en 2027 sin actividad en 2025, la casilla 04 de 1.000 € da 190 €. |
| 11 | La base de la 28 omite líneas con cuota deducible nula. | Afectación de IVA del 0 % deja la 28 y la 29 a cero sin eliminar la base original de la factura. |
| 12 | Facturas Recibidas añade justificante, porcentajes y dos importes deducibles. Ingresos añade número de factura emitida, ámbito, ingreso computable y tratamiento de IVA. Los filtros se amplían al migrar. | 39 y 37 columnas respectivamente. Se conserva el orden anterior. Las pruebas de migración en español e inglés comprueban las columnas personales. |
| 13 | La pantalla y Sheets aplican el mismo corte temporal en Madrid. El bloque español conserva el euro al usar otra divisa para el resumen financiero. | Se excluye la venta de febrero al calcular el 1 de enero y se evita etiquetar como USD el resultado del 303 en EUR. |

La prueba del corte usa la misma fecha simulada en ambos motores. La de inicio en 2027 declara expresamente que no hubo actividad en el periodo de referencia y exige que el 130 esté habilitado. Se mantuvieron los valores monetarios esperados en las 40 pruebas. También se ajustaron pruebas ordinarias que aceptaban duplicar un gasto o trasladar pagos al 1T, y se identificaron como facturas completas los justificantes que simulaban compras válidas.

## Libro privado de Google y móvil

La [instrumentación](app/src/androidTest/java/com/gastos/di/IndependentSheetsAuditTest.kt) exigió la coincidencia del enlace local de QA con la marca privada de Drive, además de propietario, nombre, tipo, permisos de edición y ausencia de uso compartido. Se reutilizaron el consentimiento existente y el mismo libro. Las pruebas se hicieron con documentos sintéticos. No se compartió ningún archivo ni se presentó ningún modelo.

| Paso en Google Sheets | IVA devengado | IVA deducible | 303 · 71 | Rendimiento · 03 | 130 · 19 |
|---|---:|---:|---:|---:|---:|
| Dos exportaciones del caso inicial | 42,00 € | 21,00 € | 21,00 € | 90,00 € | 18,00 € |
| Sincronización desde la app con el ingreso de 363 €, IVA deducible al 50 % y gasto de IRPF al 0 % | 63,00 € | 10,50 € | 52,50 € | 270,00 € | 54,00 € |
| Restauración del libro de pruebas | 42,00 € | 21,00 € | 21,00 € | 90,00 € | 18,00 € |

Se comprobaron las ocho pestañas, las cabeceras, los filtros, el gráfico, las fórmulas del resumen, la fórmula de Análisis personal, los porcentajes, los importes y la identificación de la factura emitida. Se examinaron los valores efectivos en busca de errores de celda. La prueba de Drive verificó la escritura, lectura y eliminación de un archivo temporal cifrado. El caso del 4T de 2026 usa un perfil sin rendimiento anterior confirmado, por lo que su casilla 13 queda provisionalmente a cero.

## Verificación de la versión final

El [registro de resultados](dev-docs/auditoria-fiscal/verificacion.json) resume los XML de JUnit, los recuentos de AndroidJUnitRunner y los informes de Lint. Las 40 pruebas fiscales se cuentan dentro del total de Android JVM.

| Ejecución | Resultado |
|---|---:|
| Android JVM, 11 módulos con pruebas | 1.440 de 1.440 |
| Subconjunto de auditoría fiscal | 40 de 40 |
| Backend, Vitest y TypeScript | 155 de 155 y tipos correctos |
| NE2213, Android 16 por USB · interfaz, navegación y recuperación | 39 de 39 |
| NE2213 · Wallet e informes | 13 de 13 |
| NE2213 · datos, migraciones, rendimiento y recuperación | 81 de 81 |
| NE2213 · lectura de documentos | 5 de 5 |
| NE2213 · autorización existente, libro de pruebas y Drive | 3 de 3 |

Se forzó la ejecución de los tests JVM sin reutilizar sus resultados. Se compilaron las APK de depuración normal y aislada con los avisos de Kotlin tratados como errores. Las pruebas normales del móvil usaron una instalación distinta de la aplicación personal. Se excluyeron los escenarios opcionales que requieren otras cuentas, documentos reales del usuario, acciones de demostración o llamadas de pago a Gemini.

Durante las pruebas se corrigió una carrera al comprobar el cierre del visor PDF. Se mantuvo la comprobación de ausencia del diálogo y se añadió la de retorno a la pantalla de apertura. También se evita leer el historial para clasificar movimientos cuando no hay ninguna categoría activa aplicable. La importación de 1.000 filas sintéticas pasó de 65,5 s a 4,4 s en este dispositivo. La de 10.000 filas, incluida su reimportación sin duplicados, duró 67,1 s. La primera pasada larga se interrumpió para ejecutar la versión corregida. Los reinicios del servidor ADB afectaron a las capturas de interfaz de pasadas intermedias. Se repitió la batería con la salida guardada en el dispositivo.

**Lint.** El informe de `:app:lintDebug` quedó sin incidencias. Los informes individuales de las bibliotecas suman 162 advertencias y dos sugerencias, sin errores. Incluyen 57 avisos de plurales, 46 de uso de KTX y 22 de tipografía. Diez corresponden a comprobaciones de `TrustAllX509TrustManager` en la dependencia `google-http-client` al analizar varios módulos. No se encontró una llamada que desactive la validación de certificados en el código de producción revisado. No se suprimieron estos avisos.

## Alcance y referencias

- El rendimiento previo y la cifra de negocios de referencia son datos distintos. La app desactiva el 130 ordinario cuando falta información esencial de 2027, se declara la exoneración o se elige el pago domiciliado especial. El 303 sigue limitado al ejercicio 2026. [Medidas de IRPF de la AEAT](https://sede.agenciatributaria.gob.es/Sede/irpf/novedades-impuesto/novedades-normativa-2026.html) · [Convalidación publicada en el BOE](https://www.boe.es/buscar/doc.php?id=BOE-A-2026-27040)
- Las estimaciones requieren revisar las liquidaciones ya presentadas y el régimen aplicable. FinAI mantiene fuera del cálculo, entre otros, los regímenes forales y especiales, los bienes de inversión y las complementarias. [Instrucciones del 130](https://sede.agenciatributaria.gob.es/Sede/impuestos-tasas/impuesto-sobre-renta-personas-fisicas/modelo-130-irpf______esionales-estimacion-directa-fraccionado_/instrucciones.html) · [Instrucciones del 303 de 2026](https://sede.agenciatributaria.gob.es/Sede/todas-gestiones/impuestos-tasas/iva/modelo-303-iva-autoliquidacion_/instrucciones-2026/instrucciones-02-12-2t-4t-2026.html)
- El histórico es una reconstrucción con los documentos disponibles. Las correcciones de trimestre se hacen en la app. La restauración del libro de QA y la conservación del perfil no acreditan el traslado de los ajustes manuales a otro dispositivo. Esa observación adicional queda fuera de los 13 hallazgos.
