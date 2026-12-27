# Pruebas opcionales de FinAI en el móvil

27 de diciembre de 2026 · [Resultados por prueba y tiempos](dev-docs/verificacion-opcionales.json) · [Verificación previa de Lint](CORRECCIONES-LINT-BIBLIOTECAS.md)

La repetición final en el NE2213 con Android 16 (API 36) por USB superó **14 pruebas opcionales y 143 de regresión**. No hubo errores ni omisiones en esos grupos. El recuento incluye una sola vez cada método de prueba. Los intentos iniciales y las comprobaciones internas de cada método quedan fuera de la suma.

## Resultado de las opcionales

| Grupo | Pasaron | Comprobaciones |
|---|---:|---|
| Recorrido completo | 1 | 24 de 24 pasos de captura, chat, duplicados, sincronización, fotos y restauración |
| Recuperación de borradores | 2 | Factura con descuento de 649,99 € finales y nómina de 990 € brutos y 890 € netos. Un guardado y una confirmación por documento |
| Gemini | 4 | PDF de dos páginas y tres tipos de IVA, impuestos de España y Canadá, captura directa de tres documentos y cuatro instrucciones con precios |
| Sheets y Drive | 6 | Apariencia, diagnóstico de celdas, enlace, sincronización con un toque, copia cifrada y migración con 9 de 9 comprobaciones |
| Control de demostración | 1 | Inicio de la aplicación aislada, consulta de estado y registros, y parada. Sin grabar la pantalla ni restablecer datos |
| **Total** | **14** | |

## Qué se corrigió

- El PDF se había omitido por falta de clave. Android mostraba `OK` con estado `-4`. Tras configurar la clave en FinAI Dev pasó en las dos rondas reales. El [verificador de registros](scripts/check-optional-adb.py) exige el inicio y cierre correcto de cada método, rechaza errores, omisiones, duplicados y registros incompletos, y comprueba la presencia de las 14 opcionales.
- La prueba de apariencia esperaba el marcador de versión 1. Ahora comprueba la versión vigente (3), la identidad del gráfico y el UUID. La migración desde el esquema 8 comprueba la versión actual (11). El diagnóstico de celdas falla ante cualquier error efectivo.
- El recorrido esperaba cuatro documentos subidos cuando cinco tenían importe legible. Se mantiene la [regla de captura](dev-docs/validation/2026-09-21/direct-capture/README.md) que conserva el total impreso de 999 € aunque el desglose discrepe. El documento sin importe queda disponible para reintentar. Se trasladó la prueba de columna personal a AN, después de las 39 columnas gestionadas.
- Tres restauraciones fallaron inicialmente por el proveedor de ajustes de solo lectura del entorno de pruebas. El [entorno de prueba independiente](app/src/androidTest/java/com/gastos/di/IndependentLedger.kt) permite cambiar y restaurar esos ajustes en memoria. El recorrido comprueba también la restauración de los enlaces, fotos e impuestos y que una contraseña errónea o una copia truncada dejan los datos intactos.
- En la comprobación fiscal final apareció una fila vacía antes del ingreso. El [auditor del libro](app/src/androidTest/java/com/gastos/di/IndependentSheetsAuditTest.kt) exigía que todos los datos comenzaran en la segunda fila. Ahora localiza facturas, ingresos, productos e impuestos por el UUID del documento. Exige una coincidencia por cada registro esperado y comprueba la cuota de cada documento, incluso con huecos entre filas.
- Se separaron el almacenamiento, los borradores, la cola de sincronización y los marcadores de copias de QA. [El servicio de copias](feature/backup/src/main/java/com/gastos/feature/backup/CloudBackupService.kt) conserva la identificación y la retención habituales en producción. La prueba usa un identificador aleatorio con retención desactivada para impedir que se purguen copias personales.

## Libro y cuenta

Se exigieron `liveSheetsAudit=true` y `existingOnly=true` para el libro vinculado a la sesión de QA de FinAI Dev. Se comprobaron nombre, marcador privado, propiedad, acceso de edición y ausencia de uso compartido. Se utilizaron documentos sintéticos, la autorización previa de Google y los servicios reales de Gemini, Sheets y Drive. La clave se usó desde FinAI Dev y quedó fuera de los registros recopilados.

Se inspeccionaron **Facturas Recibidas, Ingresos, Productos, Impuestos, Trimestres, Notas, Resumen y Análisis personal**. Las cinco fórmulas del resumen y la fórmula personal se evaluaron sin errores. Se verificaron nueve porcentajes con formato nativo y se conservaron los valores, notas, filtros y gráficos al repetir el formato.

Se comprobaron altas, ediciones, reintentos y borrados en el mismo libro. Las pruebas de migración, formatos regionales español, estadounidense y francés, bloqueo de versiones posteriores y cambio de dispositivo usaron una copia temporal que se eliminó al terminar. Las copias cifradas y fotos temporales de Drive se retiraron tras comprobar su identidad. Las copias anteriores se conservaron.

| Datos sintéticos en Sheets | Modelo 303 | Modelo 130 |
|---|---:|---:|
| Inicio | 21,00 € | 18,00 € |
| Cambio de ingreso y deducibilidad | 52,50 € | 54,00 € |
| Tras restaurar el libro | 21,00 € | 18,00 € |

## Tiempos y alcance

En la repetición el PDF tardó 70,965 s y la primera factura con IVA mixto del recorrido 69,698 s. Se observaron tiempos de espera agotados (408), indisponibilidad (503) y una respuesta de cuota diaria del modelo principal (429). La aplicación completó las lecturas con los modelos de respaldo. Estas llamadas reales pueden consumir cuota. No se estimó su coste.

Se reutilizó el permiso vigente mediante `reuseExistingGrant`. El selector interactivo `authorize` es el único método de instrumentación fuera de la repetición. Se usó un perfil de prueba con las funciones prémium disponibles. No se realizaron compras ni cambios de suscripción. La cola de imágenes se procesó desde la prueba usando el procesador de la aplicación. Esta ejecución no mide la planificación en segundo plano de Android.

## Regresión y compilación

| Batería | Pasaron |
|---|---:|
| Android JVM en 11 módulos, incluidas las 40 fiscales | 1.442 |
| Worker con comprobación de TypeScript | 155 |
| Facturación del servidor | 7 |
| Móvil · datos, migraciones, copias y recursos | 83 |
| Móvil · interfaz y navegación | 39 |
| Móvil · Wallet e informes | 13 |
| Móvil · lector de documentos | 5 |
| Móvil · permiso existente, libro y Drive | 3 |
| Móvil · opcionales | 14 |
| **Total** | **1.761** |

La importación sintética de 1.000 movimientos tardó 4,77 s y la de 10.000 tardó 59,72 s, incluidas las comprobaciones del ensayo. La prueba de copia completa procesó 320 MiB de imágenes sin comprimir. Cancelar la restauración tras validarla dejó los datos intactos.

Se forzó la ejecución de las pruebas JVM y se compilaron las variantes de pruebas con los avisos de Kotlin tratados como errores. Los doce informes de Android Lint Debug terminaron sin incidencias bajo la [configuración documentada](CORRECCIONES-LINT-BIBLIOTECAS.md). La comprobación de descarte de R8 en distribución también pasó. No se publicó ninguna versión.

Para revisar otra repetición, se puede pasar la salida sin filtrar de cada ejecución de `am instrument -w -r` al verificador local. El programa solo lee los registros y no realiza llamadas a Google.

```sh
python3 scripts/check-optional-adb.py recorrido.log borradores.log gemini.log sheets.log demo.log
```
