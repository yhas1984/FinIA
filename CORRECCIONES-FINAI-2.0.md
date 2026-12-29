# Correcciones de la auditoría de FinAI 2.0

**27 de diciembre de 2026 · Android 2.0.0-dev (59) · OnePlus NE2213**

Seguimiento de los 15 hallazgos de la [auditoría](AUDITORIA-FINAI-2.0.md). Los cambios se aplicaron en el árbol de trabajo de `feat/finai-2.0` sobre `54c1920`. La validación corresponde a la compilación de desarrollo. [Resultados por método y mediciones](dev-docs/validation/2026-12-27/correcciones-2.0/resultados.json).

## Cambios realizados

| ID | Cambio | Comprobación |
|---|---|---|
| A01 | Cada espacio tiene tareas propias para las copias periódicas e inmediatas. El trabajador comprueba espacio de origen y cuenta. Si no está abierto ese espacio, solicita un reintento y el cambio de espacio avisa al usuario. | WorkManager en el OnePlus con cuenta ficticia. Se comprobaron las cuatro combinaciones de activación entre procesos, sin subir archivos. |
| A02 | El tipo Personal o Autónomo identifica el destino remoto con su identificador de Drive. La posición local ya no determina el tipo. Los destinos antiguos requieren un vínculo reconocido y se separan de los de QA. | Pruebas del orden de alta inverso y de archivos antiguos, de recuperación y de QA. |
| A03 | Antes de adoptar un destino o cambiar el dispositivo escritor se comprueban cuenta, tipo de espacio, propiedad, privacidad, edición y esquema. Una creación pendiente conserva su identificador de recuperación por separado. | Dos rechazos sin escritura ni cambio del vínculo, recuperación de creación y transferencia de escritor en copia privada. |
| A04 | El trimestre profesional aplica la zona Europe/Madrid y la fecha de corte. El calendario personal conserva su propia zona. | El caso de 100 € en el cambio de trimestre da el mismo resultado en Madrid y Canarias. El documento futuro queda fuera. |
| A05 | Inicio separa documentos listos, pendientes y excluidos. Se reutilizan las validaciones del exportador y se enlaza al documento con el motivo. El balance no suma actividad sin clasificar. | Casos de desglose fiscal ausente, divisa extranjera y actividad sin determinar. |
| A06 | Análisis identifica importes sin cambio, indica qué cubren los porcentajes y permite actualizar las tasas. Se distingue la falta de conversión de un periodo vacío. | Regresión de cálculos, compilación y revisión de la pantalla. |
| M01 | La copia y el registro de recuperación guardan los presupuestos de todas las divisas del espacio. Se admite el formato anterior. | Pruebas de archivo, recuperación y restauración en el teléfono de 500 MXN y 100 USD. |
| M02 | La cola de sincronización y su temporizador tienen nombres y origen por espacio. Un trabajador de otro espacio debe reintentarlo. | Pruebas de identidad, cola persistente y sincronización contra el libro QA. |
| M03 | Wallet asocia el evento a su espacio, comprueba la sesión y respeta la desactivación. Los duplicados pueden reanudar una entrada pendiente. | Pruebas de pertenencia y recuperación con pagos simulados. |
| M04 | El editor de Inicio y la pantalla comparten tarjetas, orden y ocultación. Se migran los identificadores antiguos. | Pruebas de orden y visibilidad, con el balance oculto en la app aislada. |
| M05 | Los widgets declaran al menos 56 dp de alto. El compacto retira los iconos si un lanzador antiguo lo fuerza a menor altura. | Doce mediciones de RemoteViews sin recorte. A 110 × 56 dp los dos botones miden 48 × 48 dp. A 110 × 40 dp forzados quedan en 48 × 32 dp. |
| M06 | El aviso de acceso a la IA usa recursos en español e inglés y evita asumir fiscalidad española en el modo personal. | Cámara y documento desde el widget con la aplicación en inglés y el sistema en español. |
| M07 | Se aplica el idioma de la aplicación con el país elegido y la divisa explícita para los importes. La actividad profesional se limita a España. | Se contrastó 1.911,06 en ES, MX, GB y US en ambos idiomas. En el teléfono se comprobó Personal en México. |
| M08 | En Movimientos, cada pestaña abre directamente su editor y conserva la selección al volver. El selector general se mantiene en Inicio. | Prueba del botón de alta y vuelta atrás en Gastos e Ingresos. |
| B01 | Las pruebas fiscales preparan España antes de ejecutarse y restauran los ajustes previos al terminar. | Las cinco pruebas pasaron tras preparar México y también en orden inverso. Se restauró la configuración de tarjetas tras comprobar el inglés. |

## Validación local

- Android pasó 1.496 pruebas unitarias, sin errores ni omisiones. Se usó Kotlin con avisos tratados como errores.
- Lint revisó 12 módulos en debug y otros tantos en release, sin incidencias. Gradle completó la compilación y la tarea R8 de release.
- Pasaron la comprobación de tipos, 176 pruebas del Worker y 7 de facturación en local.

## Sheets y Drive

Se utilizó la autorización existente de FinAI Dev y el libro privado independiente. Se exportó dos veces al mismo documento, se cambió el conjunto de datos sintéticos, se sincronizó y se restauró una instantánea tras revisar su vista previa. Se verificaron la subida y la descarga de un archivo cifrado byte a byte, su contenido y la retirada del archivo temporal. La restauración de los tiques se dirigió exclusivamente al paquete aislado de interfaz.

En una copia privada se probaron la migración del esquema 8, las columnas personales y sus fórmulas, los formatos es_ES, en_US y fr_FR, el filtro mensual, el bloqueo de un esquema más nuevo, el cambio explícito de escritor y la exclusión de movimientos pendientes de sincronización. La lectura final confirmó ocho hojas y seis fórmulas sin errores, con el libro privado, único y editable.

## Pruebas desde Inicio

Se verificó en el OnePlus que no había clave, plan activo ni conexión a Sheets en la app aislada. El asistente local consultó la copia cifrada de los tiques contrastados con el libro independiente. El primer intento perdió la ventana de la aplicación al verificar la tercera respuesta. El pase completo siguiente comprobó las tres respuestas en pantalla, el desglose de producto, la comparación con el mes anterior, el detalle del tique y que los movimientos quedaron intactos.

| Pregunta | Resultado sobre los datos de QA | Captura |
|---|---:|---|
| cuanto he gastado este mes? | 9,40 € | [Total mensual](dev-docs/validation/2026-12-27/correcciones-2.0/respuesta-1.png) |
| mi gasto de este mes | 9,40 € | [Segunda formulación](dev-docs/validation/2026-12-27/correcciones-2.0/respuesta-2.png) |
| cuanto gaste en banana este mes. | 3,35 € | [Dos compras de 2,20 € y 1,15 €](dev-docs/validation/2026-12-27/correcciones-2.0/respuesta-3.png) |

La estimación que aparece en el último informe se refiere al peso. Los dos importes se obtuvieron de las líneas de producto. Las tres cifras se refieren exclusivamente al escenario de prueba.

## Resultados en el teléfono

**167 de los 167 métodos del inventario pasaron.** Se usa el último resultado de cada método sin sumar reintentos. Se conservan en el JSON los pases anteriores y los ocho controles adicionales de la auditoría.

| Grupo | Resultado final |
|---|---|
| Datos, migraciones, rendimiento, Wallet y copias | 95 de 95, incluida la copia de 320 MiB y la cancelación antes de confirmar la restauración. |
| Interfaz | 40 de 40. Se repitió la búsqueda al perder la ventana. |
| Espacios y región | 4 de 4. El caso de reapertura se comprobó en los dos sentidos. |
| Lectura de documentos | 5 de 5. |
| Otros métodos de integración y opcionales | 23 de 23. Pasaron el recorrido con Gemini mediante la clave de desarrollo, las tres preguntas locales, las pruebas de Sheets y Drive y la reutilización del permiso de Google. |

La prueba regional dependía de que estuviera visible la tarjeta de balance. Se corrigió su preparación, se ocultó deliberadamente la tarjeta y se verificó dos veces la ruta en inglés desde México. La prueba conservó MXN al cambiar a Francia. También se reintentó un caso fiscal cuando Android indicó que otro proceso ya había registrado el servicio de automatización. El escaneo con Gemini necesitó un reintento por indisponibilidad temporal.

### Pruebas que quedaban pendientes

- La autorización interactiva de Google pasó en FinAI Dev. Se eligió la coincidencia exacta del propietario del libro de pruebas y se verificó que el titular y el identificador de destino seguían intactos.
- Tras el 403 inicial se cambió únicamente la sesión interna de Dev por la coincidencia exacta de la cuenta de FinAI de Play. Play indicó que la tarjeta y la suscripción mensual eran de prueba, sin cargo y con ciclo acelerado de cinco minutos. La prueba verificó el plan, la vinculación del dispositivo y la coincidencia del fin de periodo con el reinicio de la cuota. Una consulta redujo el saldo de 150 a 149 y el reintento duplicado fue rechazado sin consumir otra consulta. El escaneo leyó 12,50 € en el tique sintético y redujo el saldo de escaneos de 150 a 149. Se verificó el destino privado de QA al finalizar y el escenario financiero quedó intacto.

## Alcance y límites

- Una tarea que encuentra abierto otro espacio queda pendiente de reintento por Android. Para que pueda ejecutarse tiene que estar abierto el espacio de origen. Se conserva el aislamiento, pero la hora efectiva de copia puede retrasarse.
- El orden de alta inverso se comprobó en pruebas de identidad. Se utilizó un solo teléfono. No se desconectó la red del usuario ni se ejecutaron dos sincronizaciones reales simultáneas. Las pruebas de Wallet usaron eventos sintéticos.
- Los widgets se midieron mediante RemoteViews en el dispositivo y se probaron sus accesos. Las etiquetas del widget siguen el idioma del lanzador y el aviso de IA sigue el de FinAI. El escritorio del usuario no se modificó para anclar ni redimensionar widgets.
- El pase final de formato añadió la prueba regional y se validó en la instalación aislada y con la regresión local completa. Las pruebas de Sheets, Drive y Gemini se habían completado antes de ese ajuste de presentación.
- Se retiraron los dos paquetes temporales y la copia de intercambio de QA con su contraseña efímera. Se actualizó FinAI Dev con el APK estándar de desarrollo y se verificó la vuelta a Personal · EUR. La versión de Google Play sigue en la 58.
- No se publicaron compilaciones ni se desplegó el backend. La comprobación de los cálculos fiscales se limita a su coherencia interna.
