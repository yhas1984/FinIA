# FinAI 2.0 · Separación de Personal y Negocio

27 de diciembre de 2026 · Rama `wip/finai-2.0` · Base `4062762` · Android 2.0.0-dev (59) · OnePlus NE2213 por USB.

## Resultado

En los casos probados, Personal y Negocio conservaron sus registros, moneda, presupuesto e historial al cambiar de espacio, reabrir la aplicación y recuperar las copias. Los dos usaron los mismos identificadores numéricos locales para detectar sustituciones accidentales.

| Dato sintético | Personal | Negocio |
|---|---:|---:|
| Gasto | 14,75 VES | 37,25 USD |
| Ingreso | 29,50 VES | 74,50 USD |
| Presupuesto | 425 VES | 130 USD |
| Nombre al reabrir | Personal | Café Caracas |

- La [prueba local](../../../../app/src/androidTest/java/com/gastos/di/BusinessSpaceUiTest.kt) partió de la app temporal sin cuenta conectada. Se alternaron los espacios desde Inicio. Se comprobó un único registro por tipo con su valor y un mensaje propio en cada historial.
- La [prueba remota](../../../../app/src/androidTest/java/com/gastos/di/LiveSpaceIsolationTest.kt) usó dos copias privadas del libro QA, con enlaces separados, identificadores de espacio y bases Room en memoria. Tras exportar y modificar el proveedor, se restauró una instantánea en cada libro y se releyeron las filas por UUID. La prueba simuló un enlace cruzado en las dos direcciones y exigió el rechazo antes de escribir.
- En Drive se usaron destinos de prueba independientes y claves efímeras. Cada listado solo mostró su propia copia y se bloqueó la descarga de la copia contraria. Con el archivo descargado desde el destino correcto, la otra base rechazó la restauración incluso con la contraseña válida. Se vació cada base en memoria y se recuperó su propia copia, comparando todos sus datos y ajustes. Las dos copias temporales se retiraron. El libro QA conservó su versión durante la prueba cruzada.
- La batería general escribió y recuperó en el libro QA original. Se revisaron sus ocho hojas antes y después, con cero errores de celda. La migración usó otra copia privada, con tres configuraciones regionales, cambio de escritor y conservación de una columna y una fórmula aportadas por el usuario de prueba.
- Las tres consultas desde Inicio sin clave ni suscripción arrojaron 9,40 € de gasto mensual en las dos redacciones y 3,35 € en banana. Los datos se habían comprobado contra el libro QA antes de generar la copia de intercambio.

## Recuento

| Pruebas | Resultado |
|---|---:|
| Android, unitarias de la aplicación y bibliotecas | 1.499 de 1.499 |
| Worker y servicio de facturación | 176 de 176 y 7 de 7 |
| Métodos de instrumentación en el teléfono | 174 de 174 |
| Opcionales incluidas en el recuento del móvil | 15 de 15 |
| Comprobaciones adicionales del móvil | 12 de 12 |
| Lint en 12 módulos, debug y release | 0 incidencias |

La compilación con avisos Kotlin tratados como errores, la optimización R8 y la comprobación de tipos del Worker pasaron. También se ejecutó el control adicional de trimestre en Madrid y Canarias. El recuento del teléfono usa el último resultado por método, sin sumar repeticiones ni los 24 pasos del recorrido integrado. Se midieron los dos tamaños de widget y se probaron las cuatro rutas de cámara y documento, sin reabrir la acción al recrear la actividad.

## Incidencias y alcance

- El primer pase de interfaz falló al comprobar la visibilidad del diálogo de descarte del editor. La prueba pasó individualmente y en el segundo pase completo de las 40 pruebas. No se modificó el editor.
- La primera comprobación detectó que el espacio activo de Dev carecía del vínculo QA. No hubo escrituras en ese intento. Se seleccionó temporalmente el espacio original que ya tenía el vínculo y se comprobó que seguían coincidiendo la cuenta y el destino. Al terminar se verificó la vuelta a Personal · VES, la ausencia de la instalación temporal y la eliminación del archivo de intercambio y su contraseña efímera.
- Tras el rechazo inicial por falta de suscripción se activó una sola suscripción mensual en Google Play, con tarjeta de prueba y aviso explícito de ausencia de cargo. El saldo pasó de 150 a 149 en cada contador. El duplicado quedó bloqueado. La prueba verificó la coincidencia entre el próximo vencimiento y el reinicio de la cuota.
- Se usó un teléfono. Las operaciones de los dos espacios se probaron de forma sucesiva con datos sintéticos. Las copias de Drive usaron identificadores de QA para evitar la política de retención de producción. No se probó la edición simultánea desde dos dispositivos ni se escribió en libros de uso real.

[Resultados por método y mediciones](resultados.json)
