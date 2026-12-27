# FinAI 1.9.24 · Consultas de gastos

## Corrección

«¿Cuánto he gastado este mes?» podía recibir una respuesta de conversación general. La ruta de IA gestionada enviaba el mensaje en modo de chat. El cálculo local solo se activaba al recibir una acción estructurada de consulta. El historial podía contener cifras comentadas y omitir compras registradas.

[El analizador de preguntas](feature/chatbot/src/main/java/com/gastos/feature/chatbot/SpendingQuestion.kt) reconoce consultas directas de gastos con un periodo explícito, también sin acentos y en inglés. [El asistente](feature/chatbot/src/main/java/com/gastos/feature/chatbot/ChatbotViewModel.kt) consulta los gastos guardados en el dispositivo antes de comprobar la configuración de IA. La consulta mensual general evita cargar productos e ingresos. Si se pide un producto, [Room filtra las líneas](core/data/src/main/java/com/gastos/local/dao/ProductDao.kt) por fecha del tique y tipo de movimiento.

En la consulta de banana se suman los importes de las líneas registradas con impuestos. Se respeta el subtotal impreso aunque la cantidad multiplicada por el precio unitario necesite redondeo. Se reconocen mayúsculas, plurales simples y unidades como «kg». Una descripción compuesta como «batido de banana» queda fuera de las coincidencias exactas. Si solo hay coincidencias parciales, se pide confirmación. Si faltan datos de impuestos o conversión se avisa de que el cálculo está incompleto. Si falta el detalle de un tique, el importe del producto no puede deducirse del total de la compra.

## Comprobaciones

[Pruebas del analizador](feature/chatbot/src/test/java/com/gastos/feature/chatbot/SpendingQuestionTest.kt) · [Pruebas del chat](feature/chatbot/src/test/java/com/gastos/feature/chatbot/ChatbotViewModelTest.kt) · [Prueba con el libro privado](app/src/androidTest/java/com/gastos/di/LiveLocalSpendingTest.kt) · [Resultados](dev-docs/verificacion-play-interno-56.json)

Se ejecutaron 1.469 pruebas unitarias de Android en 11 módulos, incluidas 105 del asistente. Las nueve pruebas nuevas incluyen la ruta gratuita sin clave, la ruta Pro sin llamadas al modelo y la detección de datos de IVA incompletos.

En el NE2213 conectado por ADB, FinAI Dev 56 utilizó el libro independiente ya vinculado, la base Room aislada y el modelo de vista real del chat sin clave de IA. Se exportaron datos sintéticos al libro. Un mensaje anterior mencionaba 900 €. El primer tique, de 6,20 €, contenía 1,15 € de banana y 5,05 € de batido de banana. El segundo, de 3,20 €, contenía 2,00 € de banana más 0,20 € de impuesto y 1,00 € de pan. Se añadieron un tique a un milisegundo del inicio del mes y un ingreso independiente.

| Pregunta | Resultado sintético comprobado |
|---|---:|
| cuanto he gastado este mes? | 9,40 € |
| cuanto gaste en banana este mes. | 3,35 € |
| ¿Cuánto he gastado este mes en bananas? | 3,35 € |
| ¿Cuánto gasté en banana el mes pasado? | 40,00 € |

El conjunto de datos financieros permaneció idéntico durante las preguntas. Se restauró el escenario de pruebas y volvieron a pasar las comprobaciones del permiso, las ocho hojas y la copia en Drive. Estos importes solo corresponden a los tiques sintéticos. El resultado en cada móvil depende de los movimientos guardados allí.

## Reproducción en FinAI Dev

Con el APK de pruebas normal y el libro privado de auditoría ya vinculado, se puede repetir la comprobación sin iniciar compras ni configurar Gemini.

```sh
adb shell am instrument -w -r \
  -e liveSheetsAudit true -e existingOnly true \
  -e class com.gastos.di.LiveLocalSpendingTest \
  com.gastos.ingresos.dev.test/androidx.test.runner.AndroidJUnitRunner
```

## Publicación y nueva comprobación de la suscripción

[Google Play](https://play.google.com/console/) publicó la 56 a las 15:29 de Madrid el 27 de diciembre de 2026. Se comprobó el SHA-256 del paquete y sus tres traducciones con Android Publisher. Producción siguió en la 54, alfa en la 53 y beta en la 42. Al igual que en la [55](PLAY-INTERNO-55.md), Play avisó de la falta de símbolos nativos.

Tras obtener una coincidencia exacta con el titular de la compra, se cambió únicamente la sesión interna de Dev. La instalación de Play conservó su sesión. El libro privado se verificó antes y después de la prueba gestionada. Con el periodo que vencía a las 15:35:37 de Madrid, el saldo inicial era de 150 consultas y 150 escaneos. El periodo anterior terminó con dos consultas usadas. Los contadores del servidor y el móvil confirman que el periodo nuevo empezó con las cuotas completas. Una consulta y la lectura de un tique sintético de 12,50 € dejaron 149 unidades de cada tipo. Repetir la petición produjo HTTP 409 y no descontó una segunda consulta.

En la comprobación posterior con Dev 57 a las 15:39, el servidor seguía mostrando el vencimiento de las 15:35:37. La solicitud de sesión devolvió HTTP 403 `SIN_SUSCRIPCION`. No se verificó otro restablecimiento tras ese vencimiento. No se repitió la compra y no se cambió el titular. El cambio de periodos de Play y el reinicio comprobado no acreditan que la aplicación de distribución y Dev renovaran por sí solas la sesión en el último vencimiento.
