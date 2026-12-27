# FinAI 1.9.25 · Gastos en el asistente

[Resultados verificados](dev-docs/verificacion-play-interno-57.json) · [Pruebas del libro y del saldo de la suscripción](PLAY-INTERNO-56.md) · [Renovaciones de Google Play](PLAY-INTERNO-55.md)

## Qué cambia

La [versión 56](PLAY-INTERNO-56.md) resolvía «cuanto he gastado este mes?» pero dejaba fuera «mi gasto de este mes». Se amplió [el reconocimiento de consultas](feature/chatbot/src/main/java/com/gastos/feature/chatbot/SpendingQuestion.kt) a expresiones cortas, peticiones como «muéstrame mis gastos de este mes», y productos antes o después del periodo. El chat consulta las facturas de gasto guardadas localmente dentro de los mismos límites del mes natural que usa Inicio. Usa la moneda configurada y señala las líneas sin conversión o con IVA desconocido. Una descripción de producto debe figurar en las líneas de los tiques para poder sumar su importe.

Las consultas compatibles se ejecutan sin clave, sin enviar la pregunta a Gemini y sin consumir cuota de IA. La interpretación de preguntas más complejas puede usar IA. El escáner conserva su flujo.

## Compatibilidad del servidor

En clientes anteriores que envían la pregunta en modo de conversación al [Worker gestionado](backend/worker/src/ai.ts), la respuesta podía mezclar cifras de mensajes anteriores sin consultar el libro. [La clasificación del último mensaje](backend/worker/src/spending.ts) distingue el total mensual de una consulta con filtros y de una conversación normal.

- Para un total mensual reconocido se devuelve una acción de consulta que Android ejecuta sobre sus movimientos. Se comprueban la sesión, el dispositivo y la clave de idempotencia. La operación consume cero unidades de IA.
- En preguntas con filtros se solicita una consulta estructurada a Gemini usando la pregunta actual. El historial de importes anteriores queda fuera. El servidor no recibe el libro.
- El cambio del Worker afecta al servicio gestionado. Los clientes que usan una clave propia necesitan actualizar Android para obtener las nuevas reglas locales.

Cloudflare activó la versión `dffcead6-745f-4d37-aef2-51430b284f41` al 100 % el 27 de diciembre de 2026 a las 15:38:33 de Madrid. La anterior era `6054a068-9aa8-4566-a156-9c64016767fe`. Se compararon el paquete, los parámetros de ejecución y los enlaces a recursos. Las pruebas de salud y CORS devolvieron los estados esperados en vista previa y producción. No se modificaron las rutas de OCR ni los permisos de Google.

## Verificación

- Pasaron 1.470 pruebas unitarias en 11 módulos de Android, 106 de ellas del asistente. La firma de publicación y los permisos coinciden con la versión anterior.
- Se comprobó TypeScript y pasaron las 176 pruebas del Worker antes y después del despliegue. Se repitieron 141 pruebas locales sobre el paquete subido con servicios externos simulados. Las pruebas del Worker incluyen cuota agotada, reenvíos y el aislamiento de la pregunta respecto a cifras de conversaciones anteriores.
- [La prueba móvil](app/src/androidTest/java/com/gastos/di/LiveLocalSpendingTest.kt) usó un libro existente reservado para pruebas y una base Room aislada. El asistente recibió un historial con un importe ficticio de 900 €. Las tres variantes de total mensual devolvieron 9,40 €. Las dos consultas de banana devolvieron 3,35 € este mes y la del mes anterior devolvió 40,00 €. Son datos sintéticos. No se consultaron los documentos personales del usuario.
- La primera repetición de la auditoría de Sheets tras el cambio de cuenta de Dev se detuvo dos veces al detectar una discrepancia de identidad. La renovación silenciosa del permiso de pruebas había seleccionado otra cuenta de Google. Se ajustó [la sesión de auditoría de Dev](feature/backup/src/debug/java/com/gastos/feature/backup/SheetsAuditSession.kt) para exigir el identificador original antes de guardar el permiso y se conservó el vínculo del libro. Las cuatro pruebas finales pasaron con restauración del escenario, incluidas las ocho hojas y la copia en Drive.

En el periodo de prueba que terminó a las 15:35:37 se comprobaron en Dev el reinicio del contador de consultas respecto al periodo anterior, el escaneo y el rechazo de la petición repetida. A las 15:39 la apertura de sesión gestionada devolvió HTTP 403 `SIN_SUSCRIPCION`. El último vencimiento conocido por el servidor seguía siendo el de las 15:35:37. La nueva ruta del chat gestionado se comprobó con pruebas del paquete publicado. Queda sin verificar una consulta real a esa ruta con la suscripción después del último vencimiento.

## Prueba del chat en la instalación de Google Play

El 27 de diciembre de 2026 se comprobó por ADB que el usuario temporal del OnePlus NE2213 usaba los mismos APK de `com.gastos.ingresos` 57 (1.9.25) instalados por `com.android.vending` que el propietario. [La prueba de Dev](app/src/androidTest/java/com/gastos/di/PlaySpendingFixture.kt) verificó el libro privado de QA, releyó tres facturas y cinco líneas de Sheets y creó una copia cifrada con esos datos. Tras comprobar la restauración del escenario original en Sheets, se importó la copia en el perfil Particular del usuario temporal. El chat de Play calculó las respuestas sobre la base local.

| Texto introducido en la interfaz de Play | Resultado comprobado |
|---|---|
| [cuanto he gastado este mes?](dev-docs/validation/2026-12-27/play-57/consulta-1.png) | 9,40 € en dos transacciones |
| [mi gasto de este mes](dev-docs/validation/2026-12-27/play-57/consulta-2.png) | 9,40 € en dos transacciones |
| [cuanto gaste en banana este mes.](dev-docs/validation/2026-12-27/play-57/banana-pregunta.png) | 3,35 € por dos líneas de 1,15 € y 2,20 € |

El importe de banana excluyó el batido de 5,05 € y los 40 € del mes anterior. [Inicio y Estadísticas](dev-docs/validation/2026-12-27/play-57/inicio-despues.png) mantuvieron los 9,40 € tras las tres consultas. Se volvió al usuario propietario y se eliminaron el usuario temporal, las copias de prueba y su clave.

**Incidencia de acceso pendiente.** Sin clave ni suscripción, el botón de Inicio muestra [la selección del servicio de IA](dev-docs/validation/2026-12-27/play-57/acceso-desde-inicio.png). «Seguir en manual» cierra esa selección y devuelve al panel. Para probar las consultas locales se abrió el asistente mediante «Compartir con FinAI» con una imagen de prueba sin importes. La imagen no generó ningún gasto. La cantidad de banana aparece como «1.58 uds» pese a que la configuración regional es española.

## Distribución en Google Play

El 27 de diciembre de 2026 a las 15:46 de Madrid, [Play Console](https://play.google.com/console/) marcó la 57 como disponible para los verificadores internos. Android Publisher confirmó el estado `completed`, la huella SHA-256 `b233014f216fc3b7c1534e3c6d96e0e0792aab06504c34cd4e677142d1a9490d` y las [notas en tres idiomas](marketing/playstore/release-notes-1.9.25.txt). Producción permanece en la 54, alfa en la 53 y beta en la 42. Play volvió a advertir de la ausencia de símbolos de depuración nativos. Lint de publicación y de depuración de la app, el chat y la biblioteca de copias no encontró incidencias.
