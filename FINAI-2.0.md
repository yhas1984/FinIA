# FinAI 2.0.0 · Android 59

## Cómo probar el cambio

En Inicio, toca la pastilla que hay a la derecha del logotipo. El selector permite elegir español o inglés y abrir los ajustes de región y moneda. En España permite cambiar entre Personal y Autónomo. En los demás países, entre Personal y Negocio. FinAI se vuelve a abrir al cambiar de espacio.

| Espacio | Inicio | Tercera pestaña |
|---|---|---|
| Personal | Balance del mes, presupuesto por moneda, movimientos recientes y posibles pagos recurrentes | Análisis con calendario y detalle por día |
| Negocio fuera de España | Balance mensual de la empresa, presupuesto y movimientos propios | Análisis de ingresos y gastos sin el cierre fiscal español |
| Autónomo en España | Resultado trimestral, documentos revisados y actividad profesional | Cierre trimestral, pendientes por motivo, libros de gastos e ingresos y estimaciones |

El país seleccionado determina la disponibilidad de Autónomo. Un idioma, una moneda o un tique español no activan por sí solos el perfil fiscal. Para las estimaciones se necesita además confirmar la configuración fiscal. Cambiar la región de Personal conserva la moneda hasta que se acepta la sugerencia de cambio.

El espacio Negocio admite un nombre opcional de hasta 60 caracteres. Se puede indicar al empezar o al abrirlo por primera vez desde Personal. Para cambiarlo, abre el selector desde Negocio y pulsa «Guardar nombre». Si se deja vacío, se muestra «Negocio» en español o «Business» en inglés. El nombre se incluye en la copia, pero no identifica el libro en Drive.

Se permite un espacio personal y otro profesional. Al crear el segundo se toman como valores iniciales el país y la moneda del primero. Cada espacio conserva después su propia configuración. Por ejemplo, Personal puede usar VES y «Café Caracas» puede usar USD. Cambiar de país en Personal no transforma un negocio existente en un autónomo ni al revés.

Un gasto recurrente es una sugerencia basada en cargos iguales de tres meses consecutivos. No genera movimientos. Si faltan tipos de cambio, el resumen señala que faltan datos.

## Continuidad de los datos

Al actualizar, la app conserva las rutas locales anteriores. Los movimientos ya registrados permanecen juntos en el espacio de origen. El otro espacio empieza vacío. Cada espacio utiliza su propia base de datos, cola de sincronización, borradores, imágenes, historial del asistente, preferencias de presupuesto y destino de Sheets. La cuenta de FinAI, la suscripción, la clave de IA y el idioma se comparten.

Las copias de la 2.0 identifican el tipo de espacio. Si ya hay un espacio elegido y no coincide, se rechaza la restauración. Las copias antiguas sin esa etiqueta requieren comprobar manualmente el destino. Un libro anterior sin marca de espacio solo se reconoce como propio del espacio original.

## Comprobación reproducible

- La [prueba del libro independiente](app/src/androidTest/java/com/gastos/di/LiveLocalSpendingTest.kt) usa una base en memoria y un libro de pruebas con autorización separada. Contrasta los datos de Sheets antes de preparar la copia temporal.
- La [prueba desde Inicio](app/src/androidTest/java/com/gastos/di/LocalSpendingHomeUiTest.kt) abre esa copia en el paquete aislado sin clave, suscripción ni conexión de Sheets. Verifica los importes, el histórico de consultas y que el conjunto de datos financieros permanezca intacto.
- Las [pruebas de espacios](app/src/androidTest/java/com/gastos/di/WorkspaceUiTest.kt) comprueban la disponibilidad por país y el contenido tras volver a abrir cada espacio. La comprobación de reapertura se ejecuta una vez en cada espacio.
- Las [pruebas de Negocio en Venezuela](app/src/androidTest/java/com/gastos/di/BusinessSpaceUiTest.kt) usan solo la aplicación aislada. La etapa `first` parte de una instalación limpia. En otro recorrido, `prepare`, `business`, `personal` y `reopen` se ejecutan por separado, alternando los espacios desde Inicio entre etapas. Se comprueba que Personal conserva un presupuesto de 425 VES y «Café Caracas» uno de 130 USD al cambiar de espacio, editar el nombre y volver a abrir la aplicación.
- La [prueba de migración](app/src/androidTest/java/com/gastos/di/LiveSheetsRecoveryTest.kt) trabaja sobre una copia privada. Ante una interrupción puede reconocer la copia temporal y recuperar el enlace original mediante las marcas de auditoría, propiedad y permisos. Si no puede verificar el destino, se detiene.

Los importes siguientes son sintéticos. Los gastos mensuales son 6,20 € y 3,20 €. La banana figura en dos líneas de 1,15 € y 2,20 €. La compra de 40 € corresponde al mes anterior. El batido queda fuera de la consulta de banana. El importe procede de las líneas registradas y la interfaz señala cuándo se ha estimado la unidad.

| Desde Inicio | Resultado |
|---|---:|
| [cuanto he gastado este mes?](dev-docs/validation/2026-12-27/finai-2.0/consulta-1.png) | 9,40 € |
| [mi gasto de este mes](dev-docs/validation/2026-12-27/finai-2.0/consulta-2.png) | 9,40 € |
| [cuanto gaste en banana este mes.](dev-docs/validation/2026-12-27/finai-2.0/banana.png) | 3,35 € |
| Comparación de banana con noviembre | 40,00 € en noviembre y variación de −36,65 € |
| [Línea resaltada al abrir el tique QA B](dev-docs/validation/2026-12-27/finai-2.0/tique.png) | 1 kg a 2,20 €/kg |

## Resultados del 27 de diciembre de 2026

Se consolidó la última ejecución completa de cada prueba durante el desarrollo. [Galería del OnePlus](dev-docs/validation/2026-12-27/finai-2.0/index.html) · [Inventario de pruebas por ADB](dev-docs/validation/2026-12-27/finai-2.0/pruebas-adb.json)

| Grupo | Resultado |
|---|---|
| Android | 1.483 pruebas unitarias superadas. Compilación Kotlin con avisos como errores y optimización R8 correctas. |
| Lint | 12 módulos en debug y release, sin incidencias. |
| Backend | 176 pruebas del Worker y 7 de facturación superadas. |
| OnePlus NE2213 | 165 de 167 métodos superados. La prueba de reapertura se verificó en los dos espacios. |
| Cuota gestionada | El servidor devolvió 403 SIN_SUSCRIPCION para la cuenta de Dev. No se repitió la compra. |
| Autorización interactiva | Se omitió el selector de Google. Se verificó el permiso existente mediante reuseExistingGrant. |

El APK de pruebas aislado y la copia temporal con su contraseña se retiraron tras la validación. FinAI Dev 2.0.0, código 59, permanece instalada. La aplicación distribuida por Google Play no se modificó.
