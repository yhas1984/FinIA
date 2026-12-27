# FinAI · Despliegue del Worker y pruebas de regresión

27 de diciembre de 2026 · [Resultados por módulo y método](dev-docs/verificacion-cloudflare.json) · [Estado del servicio](https://finai-ai-proxy.ymiydev.workers.dev/healthz)

La nueva versión de `finai-ai-proxy` empezó a recibir el 100 % del tráfico a las 13:14:43, hora de Madrid. La publicación incluye la gestión de errores de Gemini en el chat y las correcciones pendientes de cuenta, suscripciones, cuotas y acceso concurrente a Firestore. Si Gemini rechaza las credenciales o la petición, o se agota la cuota global, el chat devuelve la unidad reservada sin llamar al modelo de respaldo.

| Referencia de Cloudflare | Identificador |
|---|---|
| Versión publicada | `05033954-01a1-48d4-8945-2f86ffc5a147` |
| Despliegue | `91643683-f11c-4f78-a27a-4a278e6efb9b` |
| Versión anterior para una posible reversión | `8b79060b-db66-4dd3-a276-4ea38eca284b` |

Se comparó el paquete preparado con el que generó Wrangler para la carga. Ambos tenían el mismo SHA-256, incluido en los resultados. Se conservaron las variables, los nombres de los secretos y la configuración de ejecución. No se modificaron el DNS, los disparadores programados ni el servicio de facturación de Cloud Run. La aplicación Android no se publicó.

## Comprobaciones del servicio

En la vista previa y en producción, `GET /healthz` y `GET /` devolvieron HTTP 200 y `{"status":"ok"}`. Las peticiones `OPTIONS` a `/v2/ai/chat` y `/v2/ai/ocr` devolvieron HTTP 204. Se verificaron el origen `https://finai.finkit.eu`, el método POST y las cabeceras solicitadas. Al terminar las pruebas se consultaron de nuevo el despliegue y los cuatro puntos de acceso.

Las pruebas del Worker simularon los servicios externos. Se repitieron 123 de ellas en local con el código HTTP del paquete publicado y una instancia nueva por prueba. Las 62 de IA, 40 de suscripciones y 21 de cuenta pasaron. La prueba móvil usó Gemini real con la clave configurada en FinAI Dev y datos sintéticos. Quedó fuera de esta batería la prueba de extremo a extremo del chat con una suscripción real de pago.

## Resultados posteriores al despliegue

| Batería | Pruebas superadas |
|---|---:|
| Android en JVM, incluidas 40 del libro fiscal | 1.455 |
| Worker de Cloudflare | 158 |
| Facturación | 7 |
| Móvil · datos, interfaz, Wallet e informes, lector | 84 + 39 + 13 + 5 |
| Móvil · integración con Google y pruebas opcionales | 3 + 14 |
| **Total sin contar repeticiones** | **1.778** |

Pasaron la validación de tipos de TypeScript y la compilación de Kotlin con advertencias tratadas como errores. Se verificó el descarte de los métodos TLS inseguros en R8. Lint no encontró incidencias en los doce módulos bajo la [configuración del proyecto](CORRECCIONES-LINT-BIBLIOTECAS.md).

El NE2213 con Android 16 ejecutó 158 pruebas distintas por ADB. Se comprobaron los estados finales de cada método y las 14 pruebas opcionales con [el verificador del proyecto](scripts/check-optional-adb.py). Se reutilizó el permiso vigente de Google con `reuseExistingGrant`. El paso interactivo `authorize`, que abre el selector de cuenta, quedó fuera de la batería. Se usó una instalación aislada para la interfaz y se probó el controlador de demostración sin grabar pantalla.

Se importaron 1.000 filas en 4,68 s y 10.000 en 58,81 s. La copia de prueba con 320 MiB de imágenes sin comprimir tardó 2,73 s en generarse. La validación y cancelación de su restauración tardaron 3,10 s y conservaron los datos locales.

## Libro privado de pruebas y Drive

La aplicación comprobó el identificador y la marca privada del libro independiente antes de escribir en él. Las ocho hojas quedaron sin errores de celda. La sincronización repetida conservó los datos, fórmulas personales, notas, filtros y gráficos sin duplicar movimientos. Se comprobaron las altas, ediciones y eliminaciones. La migración superó nueve comprobaciones en una copia temporal que se eliminó al terminar.

| Fase con datos sintéticos | Modelo 303 | Modelo 130 |
|---|---:|---:|
| Inicial | 21,00 € | 18,00 € |
| Tras editar ingresos y deducciones | 52,50 € | 54,00 € |
| Tras restaurar | 21,00 € | 18,00 € |

En Drive se verificaron la subida y descarga de archivos, la suma de comprobación, la recuperación y la conservación de las copias anteriores.

## Incidencias de Gemini en el móvil

En los dos primeros recorridos el proveedor indicó cuota diaria agotada (HTTP 429) en los dos modelos principales. Flash-Lite respondió con un error temporal (HTTP 503) durante la segunda captura del primer recorrido y la sexta del segundo. Se activó la pausa de reintentos del cliente. Faltaron datos para las comprobaciones posteriores de duplicados, chat y Drive. Pasaron 13 de 24 pasos en el primer intento y 17 de 24 en el segundo.

Se ejecutaron las pruebas locales del teléfono antes de repetir el recorrido sin cambiar el código ni sus comprobaciones. En el tercer intento pasaron los 24 pasos. Flash-Lite completó las lecturas válidas y el documento con fecha e importe ilegibles quedó pendiente de revisión. La segunda foto de la misma factura se detectó como duplicada. Se volvió a comprobar el libro y Drive después de cada intento.

Para evitar consumo adicional, se conservaron los resultados válidos de las pruebas de PDF, IVA mixto, capturas, precios y recuperación de borradores. Los registros de los lotes con IA mostraron 40 solicitudes a modelos entre todos los intentos, con 26 respuestas válidas, nueve avisos de cuota diaria, tres errores temporales y dos rechazos del documento ilegible. Estos recuentos no determinan el coste facturado. En el último recorrido, los dos modelos principales aún indicaban que se había agotado la cuota diaria para la clave de prueba.
