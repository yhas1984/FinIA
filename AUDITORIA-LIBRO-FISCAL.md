# Auditoría del libro fiscal de autónomos de FinAI

27 de diciembre de 2026 · FinAI 1.9.22 · Perfil `ES_AUTONOMO` · Esquema 11, revisión 2

> Este informe documenta la versión anterior a los cambios. Consulta las [correcciones y pruebas de regresión](CORRECCIONES-LIBRO-FISCAL.md) para ver el estado actual.

**Recomendación inicial.** Usar el libro como apoyo y conciliar los importes con los justificantes antes de preparar el 303 o el 130. El caso básico cuadra. Hay errores reproducibles en la asignación del IVA por tipos, las retenciones y el arrastre de pagos. Revisar también el CSV antes de enviarlo a una gestoría, porque puede incluir gastos personales.

## Qué se comprobó

El móvil NE2213 conectado por USB conservaba el vínculo al libro privado de pruebas. Un lector temporal de instrumentación verificó su propietario y sus marcas de prueba en Drive antes de consultar Google Sheets. La cuenta del navegador carecía de acceso. Se usó la autorización existente en el móvil, sin ampliar permisos ni solicitar acceso a terceros. Solo se hicieron lecturas del libro. Se restituyó y cotejó el APK de pruebas original. La aplicación instalada, los libros y las facturas del usuario quedaron intactos.

| Evidencia | Resultado | Interpretación |
|---|---:|---|
| Google Sheets, caso sintético del 4T de 2026 | 8 pestañas, 504 celdas con contenido, 6 fórmulas, 0 errores de celda | Se leyeron los valores efectivos y se examinaron las fórmulas y los metadatos de estructura. |
| Pruebas JVM ordinarias | 852 de 852, sin omisiones | Dominio 210, copias e informes 370, ajustes 187, facturas 85. Ejecución inicial y final correctas. |
| [Pruebas adicionales](feature/backup/src/test/java/com/gastos/feature/backup/FiscalBookAuditTest.kt) | 15 superadas y 25 discrepancias de 40 | Dos ejecuciones idénticas. Las 25 discrepancias se agrupan en 13 hallazgos. Incluyen criterios de integridad, privacidad y cambio de ejercicio, además de cálculos. |

Las pruebas adicionales ejecutan el motor de FinAI con datos sintéticos en local. Las cantidades de sus ejemplos no proceden de las declaraciones del usuario. La consulta en Google se limitó al libro de pruebas existente. No se editaron celdas para forzar un recálculo ni se presentaron modelos. El análisis del PDF se limitó al código que lo genera.

## Conciliación del libro leído en Google

Las referencias de celda corresponden a esta captura. Las filas de Trimestres pueden desplazarse según los tipos de IVA y los avisos presentes.

| Pestaña | Comprobación | Resultado |
|---|---|---|
| Facturas Recibidas | F2, H2, K2, AF2–AH2 | 100 € de base + 21 € de IVA = 121 €. Actividad, deducible, 4T. Se muestra el trimestre como «4,00». |
| Ingresos | C2, AC2–AF2 | 200 € de base + 42 € de IVA − 0 € de retención = 242 €. |
| Productos | B2–F2 | Una unidad de 121 € con IVA incluido. No volver a sumar esta fila a la factura. |
| Impuestos | C2–I3 | Dos apuntes de documento, 21 € de gasto y 42 € de ingreso. Las bases son 100 € y 200 €. |
| Trimestres | C3, C4, C14, C21, C24–C38, C63–C66 | El 303 da 42 − 21 = 21 €. El 130 da 200 − 100 − 10 = 90 € de rendimiento y 18 € al 20 %. Coincide con las filas del 4T. |
| Notas | B8, B13, B15–B16 | La casilla 13 queda provisionalmente a cero por falta del rendimiento anterior. El aviso legal está desactualizado. |
| Resumen | B4–B7, B9–B10 | Gastos 121 €, ingresos 242 €, saldo 121 €, cero conversiones pendientes. Sin filtro temporal. Cinco fórmulas y un gráfico. |
| Análisis personal | B5 | La fórmula de prueba conserva el resultado 3. |

Las seis tablas tenían la cabecera inmovilizada y filtros de 34, 33, 20, 13, 4 y 2 columnas respectivamente. El saldo de 121 € del Resumen mide cobros menos pagos. El rendimiento fiscal de 90 € excluye el IVA y aplica los gastos de difícil justificación. **Los 18 € son provisionales.** Falta confirmar el rendimiento del ejercicio anterior. Si no se ejerció actividad ese año, la AEAT indica tratarlo como cero, lo que en este caso daría una minoración de 100 € y una casilla 19 de −82 €. No se ha supuesto que ese sea el caso del usuario. [Instrucciones del modelo 130, casillas 13–19](https://sede.agenciatributaria.gob.es/Sede/impuestos-tasas/impuesto-sobre-renta-personas-fisicas/modelo-130-irpf______esionales-estimacion-directa-fraccionado_/instrucciones.html)

## Hallazgos de prioridad alta

### 1. Las cuotas redondeadas pueden desaparecer del desglose del 303

Una venta manual de 19,99 € al 21 % tiene una cuota de 4,20 €. Ingresos conserva el 21 %. El motor vuelve a dividir 4,20 entre 19,99 e infiere el 21,01 %. La casilla 27 incorpora los 4,20 €, pero la 09 muestra 0 € y la base del tipo desaparece de la 07. El total puede ser correcto aunque el desglose esté mal. Con un tipo introducido fuera del catálogo, por ejemplo el 5 %, el importe también entra en el total sin una fila que lo explique.

En un barrido de bases de 1,00 € a 100,00 € en pasos de un céntimo, con tipo declarado, cuota redondeada al céntimo y sin líneas de impuesto, el tipo reconstruido difirió en 4.896 casos al 4 %, 4.910 al 10 % y 4.901 al 21 %. Son **14.707 de 29.703 combinaciones sintéticas**. Una segunda cuenta con enteros dio las mismas cifras. Esta proporción no estima la frecuencia en facturas reales.

Conservar el tipo declarado cuando la cuota concuerde al céntimo. Para tipos sin asignación, separar la diferencia y señalar la estimación incompleta. Conciliar las casillas de detalle con la 27 dentro del alcance del libro. [AEAT, modelo 303 de 2026](https://sede.agenciatributaria.gob.es/Sede/todas-gestiones/impuestos-tasas/iva/modelo-303-iva-autoliquidacion_/instrucciones-2026/instrucciones-02-12-2t-4t-2026.html)

Código en [FiscalSummary.kt](feature/backup/src/main/java/com/gastos/feature/backup/FiscalSummary.kt#L371) y [SpanishFiscalEngine.kt](feature/backup/src/main/java/com/gastos/feature/backup/SpanishFiscalEngine.kt#L257).

### 2. Se pierde la retención de un ingreso exento

En estimación directa normal, una prestación exenta de IVA con base de 1.000 €, retención acreditada de 150 € y cobro de 850 € muestra 150 € en Ingresos. Sin una línea independiente de retención, la casilla 06 del 130 queda a cero. Sin pagos ni minoraciones, la 19 sube de **50 € a 200 €**. La rama de exentas sale antes de leer el importe de retención del documento.

Resolver la retención con independencia del tratamiento del IVA y comprobar que el detalle de Ingresos y la casilla 06 coincidan para el mismo conjunto de operaciones. [AEAT, modelo 130, casillas 06 y 07](https://sede.agenciatributaria.gob.es/Sede/impuestos-tasas/impuesto-sobre-renta-personas-fisicas/modelo-130-irpf______esionales-estimacion-directa-fraccionado_/instrucciones.html)

Código en [FiscalSummary.kt](feature/backup/src/main/java/com/gastos/feature/backup/FiscalSummary.kt#L376) y [SheetsSchema.kt](feature/backup/src/main/java/com/gastos/feature/backup/SheetsSchema.kt#L433).

### 3. Se pierde parte de los ingresos de una factura mixta

Con 1.000 € sujetos, 210 € de IVA y 500 € exentos, sin base global guardada, Ingresos recoge 1.500 € y el IVA separa las dos partes. El 130 toma solo 1.000 €. En estimación directa normal y sin ajustes, el pago queda 100 € por debajo de lo previsto. El caso presupone que ambas partidas son ingresos computables en IRPF.

Usar todas las bases de actividad conciliadas, también las exentas de IVA. Si el desglose se solapa, marcarlo para revisión. [Motor, selección de base](feature/backup/src/main/java/com/gastos/feature/backup/SpanishFiscalEngine.kt#L526)

### 4. La casilla 05 cambia la historia de trimestres ya calculados

En el 1T se ingresan 1.000 € sin amortización y la 07 es 200 €. En el 2T se ingresan otros 1.000 € y hay 100 € de amortización acumulada. La 04 es 380 €. Al reconstruir el 1T con la amortización del 2T, FinAI resta 180 € en vez de 200 € y propone **200 € en lugar de 180 €**. En otro caso, al forzar una 05 de 150 € en el 2T, la sugerencia automática del propio 2T cambia de 200 € a 50 €.

Cargar los valores propios de cada trimestre y separar la sugerencia de la corrección del usuario. Priorizar las autoliquidaciones ya presentadas. La 05 parte de las 07 positivas anteriores del ejercicio menos las 16 que correspondan. FinAI mantiene la 16 a cero por alcance. [AEAT, casilla 05](https://sede.agenciatributaria.gob.es/Sede/impuestos-tasas/impuesto-sobre-renta-personas-fisicas/modelo-130-irpf______esionales-estimacion-directa-fraccionado_/instrucciones.html) [Cálculo acumulado](feature/backup/src/main/java/com/gastos/feature/backup/SpanishFiscalEngine.kt#L375)

### 5. El primer trimestre acepta saldos de trimestres anteriores del mismo año

En el 1T, introducir 80 € en la 05 o, por separado, en la 15 reduce un resultado de 200 € a 120 €. Ningún trimestre anterior del ejercicio puede justificar ese saldo. Inhabilitar ambos campos en el 1T y validar también las entradas persistidas. Esta restricción no se refiere a la compensación de IVA de la 110. [AEAT, modelo 130, casillas 05 y 15](https://sede.agenciatributaria.gob.es/Sede/impuestos-tasas/impuesto-sobre-renta-personas-fisicas/modelo-130-irpf______esionales-estimacion-directa-fraccionado_/instrucciones.html) [Formulario manual](feature/backup/src/main/java/com/gastos/feature/backup/QuarterVatDetailScreen.kt#L508)

### 6. El ajuste manual puede duplicar gastos de difícil justificación

Con 10.000 € de rendimiento positivo antes de este concepto en el 4T de 2026 y sin otros gastos, el cálculo automático general de estimación directa simplificada da 1.000 €. Añadir 1.000 € manuales eleva el gasto a 2.000 €, aunque no se ha modificado la base. El tope anual de 3.000 € no basta para validar el porcentaje. El pago baja 200 € en este ejemplo.

Separar cualquier rectificación justificada del porcentaje reglado. Revisar también la [prueba ordinaria que acepta sumar el ajuste hasta el tope](feature/backup/src/test/java/com/gastos/feature/backup/FiscalAcceptanceTest.kt#L332). [AEAT, medidas del 4T de 2026](https://sede.agenciatributaria.gob.es/Sede/irpf/novedades-impuesto/novedades-normativa-2026.html) [Motor de cálculo](feature/backup/src/main/java/com/gastos/feature/backup/SpanishFiscalEngine.kt#L399)

### 7. Algunos avisos dicen lo contrario que los importes

- Un gasto de 100 € más 21 € de IVA, marcado como deducible y con justificante desconocido, reduce el 303 en 21 € aunque el aviso dice que se excluyó.
- Un ingreso de 1.000 € con tratamiento pendiente y desglose disponible entra en la 01 aunque se anuncia su exclusión.
- Un ingreso antiguo pendiente de revisar en el 1T queda fuera del acumulado del 2T. El aviso desaparece al cambiar de trimestre.

Generar avisos a partir de las operaciones realmente incluidas y excluidas, por modelo. Mantener el aviso anual mientras el registro afecte al acumulado. [Clasificación y avisos](feature/backup/src/main/java/com/gastos/feature/backup/SpanishFiscalEngine.kt#L163)

### 8. El CSV de facturas recibidas puede revelar gastos personales

El generador incluyó un proveedor de prueba asociado expresamente a un gasto personal. Filtra por gasto y periodo, sin separar el uso profesional. En el mismo recorrido se comprobó que un NIF de proveedor disponible en la factura no figura en el CSV. El archivo sí incluye proveedor, notas y desglose. **No se envió el archivo a nadie.**

Aplicar por defecto el filtro de actividad al exportar para gestoría, resumir las exclusiones y añadir el NIF y los importes deducibles. Si se ofrece un listado financiero completo, distinguirlo en la selección. [Generador del libro recibido](feature/backup/src/main/java/com/gastos/feature/backup/FinancialReportWriter.kt#L141)

### 9. El CSV del resumen publica modelos desactivados

Con exoneración profesional del 130, Sheets lo omite pero el CSV del resumen contiene sus casillas. Con situación fiscal sin confirmar, el mismo CSV incluye el 303. El generador comprueba que existe un trimestre, sin aplicar las dos condiciones que usan las hojas. Debe respetar los indicadores de cada modelo e incluir los avisos que condicionan la interpretación del resultado. [Generador de filas CSV](feature/backup/src/main/java/com/gastos/feature/backup/FiscalSummaryText.kt#L214) [Escritura del CSV](feature/backup/src/main/java/com/gastos/feature/backup/FiscalSummaryWriter.kt#L49)

### 10. El ejercicio de cálculo y la configuración fiscal pueden quedar desfasados

La aplicación permite elegir 2026 o 2027, pero Trimestres escribe el ejercicio del reloj de Madrid y reemplaza el bloque anterior. Con perfil de 2026 y cálculo de 2027 se arrastra el rendimiento anterior sin pedir su actualización. Además, la regla del 303 comprueba el año del perfil, no el del periodo calculado. El filtro anual de Resumen no cambia el ejercicio de Trimestres.

La referencia «pendiente de convalidación» de Trimestres B39 y B42 y Notas B13 y B15 ya estaba desactualizada el día de la consulta. El Congreso convalidó el RDL 43/2026 el 22 de diciembre y el BOE publicó el acuerdo el 24. [BOE, resolución de convalidación](https://www.boe.es/buscar/doc.php?id=BOE-A-2026-27040)

Para una actividad iniciada en 2027 sin actividad en el periodo de referencia, el motor aplica el 20 % a 1.000 € y ofrece 200 € en la 04, frente a los 190 € del supuesto evaluado. El perfil actual no recoge todos los datos para distinguirlo. **El 19 % no es universal.** Revisar los criterios sobre cifra de negocios, inicio, exoneración y opción de cálculo antes de habilitar una estimación de 2027. Conservar configuración e históricos por ejercicio. [AEAT, cambios de 2027](https://sede.agenciatributaria.gob.es/Sede/irpf/novedades-impuesto/novedades-normativa-2026.html) [BOE, RDL 43/2026, artículo 2](https://www.boe.es/buscar/doc.php?id=BOE-A-2026-24701)

Código en [perfil fiscal](core/domain/src/main/java/com/gastos/domain/model/SpanishFiscalSetup.kt#L84), [motor](feature/backup/src/main/java/com/gastos/feature/backup/SpanishFiscalEngine.kt#L385) y [escritura del año](feature/backup/src/main/java/com/gastos/feature/backup/SheetsWorkbookEngine.kt#L217).

## Otros problemas de conciliación

### 11. La casilla 28 mantiene una base sin cuota deducible

Una compra de base 100 € con afectación al IVA del 0 % deja 100 € en la 28 interna y 0 € en la 29. El fallo afecta al desglose de bases, sin cambiar la cuota final de ese ejemplo. Excluir de la 28 las líneas con deducción nula y conservar la base original en Facturas Recibidas. [AEAT, Pre303 de 2026, IVA deducible](https://sede.agenciatributaria.gob.es/Sede/iva/pre-303/2026/iva-deducible.html) [Construcción del IVA deducible](feature/backup/src/main/java/com/gastos/feature/backup/SpanishFiscalEngine.kt#L330)

### 12. Las filas de origen no permiten reconstruir el resultado

Cambiar un gasto del 100 % al 50 % de IVA y 0 % de IRPF deja la misma fila de Facturas Recibidas, aunque el IVA deducible pase de 21 € a 10,50 €. Cambiar un ingreso de profesional a personal deja la misma fila de Ingresos. Una factura emitida con número, serie y NIF conserva el NIF en el caso probado, pero pierde el número de factura. Añadir los indicadores y los importes que explican la inclusión de cada documento, con su identificador de factura. [Columnas fiscales](feature/backup/src/main/java/com/gastos/feature/backup/SheetsSchema.kt#L85)

Para la actividad profesional en estimación directa examinada, el conjunto de ocho pestañas tampoco cubre por sí solo todos los libros registro. Faltan, entre otros elementos, el registro individualizado de bienes de inversión y el de provisiones de fondos y suplidos. La obligación depende de la actividad. Antes de ofrecer una salida formal, contrastar también identificación del destinatario, fechas de operación y expedición cuando difieren, gasto computable y rectificativas. [Orden HAC/773/2019, artículos 2 a 6](https://www.boe.es/buscar/act.php?id=BOE-A-2019-10487)

### 13. El resumen de la aplicación puede usar otro corte u otra moneda

Situando el corte en el 1 de enero y una venta en el 1 de febrero, el libro excluye sus 210 € de IVA y el cálculo al que llama la pantalla incluye el trimestre completo. En otra prueba, al alinear un resumen en USD con el 303 de una venta en EUR, se conservó la etiqueta USD con un resultado de 210 calculado en euros. Se probaron las funciones invocadas por la pantalla, sin simular pulsaciones. Unificar la fecha de corte y mantener el bloque español en EUR con su correspondiente etiqueta. [Pantalla y cálculo](feature/backup/src/main/java/com/gastos/feature/backup/BackupViewModel.kt#L911) [Alineación del resumen](feature/backup/src/main/java/com/gastos/feature/backup/FiscalSummary.kt#L215)

## Observaciones adicionales de la revisión del código

- **Edición manual.** En Trimestres D28 y Notas B8 aparece «editable». La casilla 05 se corrige en la app. Las hojas fiscales contienen valores sin fórmulas ni rangos protegidos en la muestra. FinAI sustituye sus columnas gestionadas al regenerar el informe. Indicar en qué pantalla se edita y advertir del reemplazo. [Escritura del bloque](feature/backup/src/main/java/com/gastos/feature/backup/SheetsWorkbookPlan.kt#L90)
- **Recuperación.** El perfil se incluye en el archivo de copia. Los ajustes por trimestre están en preferencias separadas y no se encontró un campo equivalente en el archivo. Existe riesgo de que una restauración en otro dispositivo produzca importes distintos al siguiente cálculo. Confirmarlo mediante una restauración aislada con saldos manuales antes de dar por cubierta la migración. [Almacén trimestral](feature/backup/src/main/java/com/gastos/feature/backup/FiscalManualInputsStore.kt#L10) [Contenido de la copia](feature/backup/src/main/java/com/gastos/feature/backup/BackupArchiveModels.kt#L334)
- **Alcance del detalle.** Impuestos recibe las líneas explícitas. Una cuota guardada solamente como importe agregado puede entrar en el cálculo sin producir una fila de impuesto. Distinguir las líneas de producto de las de documento para no sumar ambas. [Escritura de impuestos](feature/backup/src/main/java/com/gastos/feature/backup/SheetsWorkbookEngine.kt#L346)
- **Presentación.** El libro usa configuración española y zona `Etc/GMT`. El motor español aplica Madrid. Conviene mantener una única referencia de fechas, mostrar los trimestres como enteros y distinguir los resultados periódicos del 303 de los importes acumulados del 130. Los importes finales de los cuatro trimestres no son cuatro saldos acumulados que deban sumarse sin más.

## Cómo repetir la auditoría

Las 40 pruebas de la auditoría ya se ejecutan en la batería ordinaria. Para repetir solo esos casos con datos locales desde la raíz del proyecto, ejecuta

```bash
./gradlew --offline :feature:backup:testDebugUnitTest --tests '*FiscalBookAuditTest'
```

Para ejecutar las pruebas unitarias de todos los módulos y Android Lint, usa

```bash
./gradlew --offline -I scripts/kotlin-warnings-as-errors.gradle testDebugUnitTest lintDebug
```

El [detalle de las 40 pruebas](dev-docs/auditoria-fiscal/resultados.md) enlaza cada caso con su código. Los controles que ya pasan cubren, entre otros, el corte horario de Madrid, los tramos de la casilla 13, los límites de compensación, el IVA al 0 % separado de exentas y la diferencia entre un pago previo cero y el modo automático.

**Orden recomendado de corrección.** Aislar primero los gastos privados y los modelos desactivados en las exportaciones. Corregir después las retenciones, las bases, los redondeos y el cálculo histórico. Validar el cambio de año antes de emitir estimaciones de 2027. Por último, volver a generar solo el libro de pruebas y conciliar las ocho hojas frente a ejemplos independientes.
