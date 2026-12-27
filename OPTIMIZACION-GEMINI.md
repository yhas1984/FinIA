# Gemini en FinAI · Rendimiento y validación del escaneo

27 de diciembre de 2026 · [Resultados y tiempos](dev-docs/verificacion-gemini.json) · [Mediciones anteriores](dev-docs/verificacion-opcionales.json)

En ocho lecturas de documentos sintéticos, la suma de tiempos en el NE2213 pasó de **224,39 s a 46,20 s**. La mediana pasó de 24,30 s a 2,28 s. La disponibilidad de Google cambió entre rondas. Para medir el efecto del código se hizo también una comparación con fallos idénticos.

## Comparación controlada

Se ejecutaron dos versiones del cliente Kotlin, la inicial y la actual, con el mismo transporte simulado y reloj virtual. Los tres documentos eran distintos. Entre lecturas hubo 40 segundos de inactividad que no se cuentan en el tiempo de respuesta. El primer modelo devolvía 408 tras 45 segundos, el segundo 503 tras 22 segundos y el tercero completaba la lectura en 2 segundos.

| Resultado de la simulación | Anterior | Actual |
|---|---:|---:|
| Documentos leídos | 3 | 3 |
| Solicitudes a modelos | 9 | 5 |
| Primera espera | 69 s | 69 s |
| Segunda y tercera espera, cada una | 69 s | 2 s |
| Tiempo acumulado | 207 s | 73 s |

El cliente evitó cuatro solicitudes y 134 segundos de espera en esta secuencia. La primera lectura puede seguir tardando si aún no hay información sobre el estado de los modelos. El [ensayo de regresión](feature/ai/src/test/java/com/gastos/feature/ai/GeminiFallbackTest.kt) reproduce ese escenario. Otra prueba comprueba que [ocho lecturas idénticas simultáneas](feature/ai/src/test/java/com/gastos/feature/ai/InFlightScansTest.kt) comparten una operación y que una relectura posterior hace una nueva solicitud.

## Mediciones con Gemini real

Las duraciones vienen de los informes privados de las pruebas. Se usaron los mismos tipos de documentos y métodos de medición de la ronda anterior. Los tiempos se suman dentro de cada grupo.

| Grupo | Casos | Antes | Ahora |
|---|---:|---:|---:|
| PDF de dos páginas | 1 | 70,97 s | 2,88 s |
| Impuestos mixtos de España y Canadá | 2 | 9,41 s | 4,48 s |
| Captura directa de recibo, factura y nómina | 3 | 51,24 s | 6,54 s |
| Relectura de dos borradores | 2 | 92,78 s | 32,30 s |
| **Lecturas de documentos** | **8** | **224,39 s** | **46,20 s** |
| Instrucciones de chat sobre precios | 4 | 36,57 s | 8,17 s |

Las cuatro instrucciones sobre precios bajaron en tiempo total, aunque su mediana subió de 1,94 a 2,11 s. En los grupos finales con IA hubo 28 intentos para 22 operaciones. Se registraron 21 respuestas válidas, cinco rechazos por cuota diaria, un error 503 y un rechazo de la extracción del documento deliberadamente ilegible. El primer recorrido, que detectó el problema de duplicados, supuso otros 12 intentos. Cada lote de instrumentación reinicia el proceso y sus pausas en memoria.

Los dos modelos principales notificaron límites de cuota y las lecturas válidas se completaron con Flash-Lite. Las solicitudes pueden consumir cuota. Estos recuentos no permiten determinar el número de tokens facturados, el coste ni la precisión para documentos ajenos a la prueba.

## Cambios

- El [cliente de Gemini](feature/ai/src/main/java/com/gastos/feature/ai/GeminiRestClient.kt) intenta cada modelo una sola vez. Las solicitudes de texto pasan de cuatro intentos en 90 segundos a tres en 54. Se respeta la espera de Google y se corta el intento si excede el presupuesto. Una respuesta en directo que ya está visible se conserva sin volver a enviarla.
- [La disponibilidad por clave](feature/ai/src/main/java/com/gastos/feature/ai/GeminiAvailability.kt) se comparte en memoria durante el proceso. Tras un fallo temporal, se priorizan los modelos operativos durante cinco minutos. Pasada la pausa inicial, los modelos en recuperación quedan disponibles como último recurso. La cuota diaria de un modelo lo pausa durante 30 minutos. Una restricción global pausa la clave durante cinco minutos.
- [El escaneo](feature/ai/src/main/java/com/gastos/feature/ai/AIService.kt) conserva la resolución alta, todas las páginas del PDF, ambos perfiles de lectura, las instrucciones, el esquema y los controles fiscales. Mantiene 45 segundos por intento y 135 en total. Se reutiliza el cuerpo de la solicitud en los respaldos y se aprovecha el resultado del análisis que validó la respuesta.
- [Las lecturas simultáneas](feature/ai/src/main/java/com/gastos/feature/ai/InFlightScans.kt) solo se agrupan si coinciden contenido, clave, perfil, instrucciones, moneda y petición. Cancelar un lector permite continuar a los demás. Cuando termina el último, se libera la solicitud. No se guarda una caché de documentos en este mecanismo.
- [El chat del Worker](backend/worker/src/ai.ts) deja de enviar solicitudes de respaldo tras fallos de autenticación, solicitudes inválidas o cuota global agotada. En esos casos devuelve la unidad reservada. Se validó localmente con el proveedor simulado. No se desplegó el servicio.

## Corrección de duplicados y comprobación fiscal

En el primer recorrido se guardó dos veces la misma factura sintética en la base de datos temporal porque Gemini alternó entre «Espana» y «España». [El comparador](core/domain/src/main/java/com/gastos/domain/model/DocumentDuplicates.kt) reconoce también el código ISO y los nombres en español e inglés de los países fiscales admitidos. Se mantienen los campos impresos y los controles de emisor, número, ejercicio e importe. Países distintos siguen separados. Sin identificación fiscal concluyente se pide revisar la coincidencia.

La limpieza inicial se detuvo al detectar una foto que no estaba en la lista prevista. Se comprobó que la carpeta era privada, que pertenecía a esta ejecución y que las imágenes restantes coincidían con los identificadores y sumas de comprobación de la prueba antes de eliminarlas. El recorrido comprueba ahora el conjunto de imágenes antes de subirlas. La repetición superó los 24 pasos y la segunda foto de la factura no creó otro movimiento.

El libro privado de QA conservó sus ocho pestañas y quedó sin errores de celda. La migración superó nueve comprobaciones en una copia temporal que se eliminó después. Se repitieron la sincronización y la restauración. Los resultados sintéticos de los modelos 303 y 130 pasaron de 21 € y 18 € a 52,50 € y 54 € y volvieron a los valores iniciales.

## Recuento final

| Grupo | Superadas |
|---|---:|
| Android JVM, incluidas las 40 fiscales | 1.455 |
| Worker y facturación | 158 + 7 |
| Móvil · datos, interfaz, Wallet y lector | 84 + 39 + 13 + 5 |
| Móvil · Google y pruebas opcionales | 3 + 14 |
| **Total** | **1.778** |

Se cuentan los métodos una sola vez. Se repitieron el recorrido que falló y la verificación final de Google. Se mantuvieron los resultados de las lecturas de IA ya superadas para evitar consumo adicional. El móvil ejecutó 158 pruebas por USB con Android 16, sin fallos ni omisiones en los lotes finales. Se reutilizó la autorización existente. El selector interactivo de cuenta quedó fuera de la batería. El control de demostración se probó sin grabar pantalla. Las pruebas usaron datos sintéticos y una instalación aislada para la interfaz.

Las comprobaciones de TypeScript, Kotlin con advertencias tratadas como errores y descarte de R8 pasaron. Lint no registró incidencias en los doce módulos bajo la [configuración existente](CORRECCIONES-LINT-BIBLIOTECAS.md). La versión de prueba quedó instalada en FinAI Dev. No se publicó la aplicación.
