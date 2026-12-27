# FinAI · Suscripción gestionada con Google Play

27 de diciembre de 2026 · [Resultados por prueba y ciclo](dev-docs/verificacion-suscripcion-play.json) · [Despliegue anterior](DESPLIEGUE-CLOUDFLARE.md)

En el NE2213 con Android 16 conectado por ADB se completó una sola compra de prueba del plan mensual `finai_ai_150`. La pantalla de Google Play identificó la tarjeta de prueba y confirmó que no habría ningún cargo. La instalación de Play (1.9.22) mostró la suscripción vinculada con 150 escaneos y 150 consultas. Tras las renovaciones, la ficha de FinAI en Google Play mostró la suscripción caducada.

La compra se hizo desde el paquete de distribución. FinAI Dev usó la cuenta interna de esa instalación, la autorización de Sheets que ya tenía y el libro privado de pruebas. Google documenta los [requisitos de las compras de prueba](https://developer.android.com/google/play/billing/test/setup) y las [renovaciones aceleradas](https://developer.android.com/google/play/billing/test/subscriptions).

## Prueba de extremo a extremo

Los tres primeros intentos desde Dev recibieron HTTP 403 `SIN_SUSCRIPCION` antes de consumir cuota. Las cuentas internas de FinAI eran distintas. Con autorización del usuario se cerró solo la sesión interna de Dev y se seleccionó la coincidencia exacta en Google. El informe omite correos, credenciales, vínculos privados y datos de compra que permitan identificar al usuario.

Se revalidó la misma compra en la aplicación de Play mediante «Vincular mi suscripción». Dev abrió una sesión del servicio gestionado, comprobó la vinculación del dispositivo y consultó el estado del plan. El Worker confirmó la marca [`testPurchase` de Google Play](https://developers.google.com/android-publisher/api-ref/rest/v3/purchases.subscriptionsv2). En cada ciclo el chat resolvió la suma de 10 y 7, y el lector extrajo 12,50 € de un tique sintético.

| Fin del ciclo en Madrid | Escaneos antes y después | Consultas antes y después | Repetición del mismo mensaje |
|---|---:|---:|---|
| 13:58:10 | 150 → 149 | 150 → 149 | HTTP 409, sin consumo adicional |
| 14:03:10 | 150 → 149 | 150 → 149 | HTTP 409, sin consumo adicional |

Una lectura posterior del estado confirmó el saldo en ambos casos. El reinicio de la cuota coincidió con el vencimiento comunicado por Play. La prueba comprobó la identidad del libro al entrar y al salir y comparó los registros antes y después. Los datos contables permanecieron iguales. Las solicitudes gestionadas pasaron por Cloudflare sin usar la clave personal de Gemini.

## Correcciones

- **Cuotas.** El Worker distinguía los periodos mensuales por fecha, lo que podía agrupar varias renovaciones de prueba del mismo día. Ahora distingue cada vencimiento exacto cuando Google identifica una compra de prueba. Se mantienen los periodos ordinarios para las demás compras. Una fecha inválida de Google al actualizar el estado produce un error controlado.
- **Renovación en Android.** Al terminar el periodo de Play, FinAI vuelve a comprobar la suscripción aunque el token siga vigente o la última actualización sea reciente. Las peticiones concurrentes comparten la renovación de sesión. Se limita la frecuencia de los reintentos y se respeta la desvinculación de dispositivos.
- **Duplicados.** Dos fotografías de una factura sintética con IVA mixto llegaron a guardarse dos veces en la base aislada. La primera lectura contenía `ESP`. Se reprodujo en pruebas la diferencia entre `ESP`, `ES` y el nombre del país. La segunda lectura original no se conservó, por lo que su formato exacto queda sin confirmar. La comparación reconoce los códigos equivalentes, conserva los valores impresos y mantiene separados países e identificadores fiscales distintos.

El Worker `finai-ai-proxy` empezó a servir el 100 % del tráfico con la versión `6054a068-9aa8-4566-a156-9c64016767fe` a las 13:50:46 de Madrid. La versión anterior era `05033954-01a1-48d4-8945-2f86ffc5a147`. Se conservaron los enlaces a recursos y la configuración de ejecución. La corrección de Android está instalada en Dev. El refresco automático se probó en la JVM. La versión de Play conservó el flujo manual y no se publicó una actualización de Android.

## Regresión

| Batería | Pruebas superadas |
|---|---:|
| Android en JVM, incluidas 40 del libro fiscal | 1.460 |
| Worker de Cloudflare | 162 |
| Facturación | 7 |
| Móvil · datos, interfaz, Wallet e informes, lector | 84 + 39 + 13 + 5 |
| Móvil · Google y pruebas opcionales | 3 + 15 |
| **Total sin contar repeticiones** | **1.788** |

En el móvil se verificaron los estados individuales de 159 métodos. Se reutilizó el permiso vigente de Google con `reuseExistingGrant`. El paso interactivo `IndependentSheetsAuditTest#authorize` quedó fuera de la batería. Las pruebas de interfaz se ejecutaron con un paquete aislado y la demostración se probó sin grabar pantalla.

Se validaron los tipos de TypeScript y se compiló Android con las advertencias de Kotlin tratadas como errores. Lint no detectó incidencias en los doce módulos bajo la [configuración del proyecto](CORRECCIONES-LINT-BIBLIOTECAS.md). La comprobación de R8 verificó el descarte de los métodos inseguros de TLS en la compilación de publicación.

Se repitieron 127 de las pruebas del Worker en local con el paquete publicado y servicios externos simulados. Las respuestas a las comprobaciones de salud y CORS coincidieron en la vista previa y en producción. Las dos ejecuciones gestionadas del móvil usaron el servicio real.

La importación de 1.000 filas tardó 4,59 s y la de 10.000 filas, 58,45 s. Se generó la copia con 320 MiB de imágenes sin comprimir en 2,73 s. La validación y cancelación de su restauración tardaron 3,17 s. Se comprobó que los datos locales seguían intactos.

## Libro independiente y Drive

Se comprobaron las ocho hojas sin errores de celda. La sincronización repetida conservó los datos, fórmulas, notas, filtros y gráficos. La migración superó nueve comprobaciones, incluidas las fórmulas para tres configuraciones regionales. En Drive se verificaron la subida, descarga, integridad, restauración y conservación de las copias anteriores.

| Fase con datos sintéticos | Modelo 303 | Modelo 130 |
|---|---:|---:|
| Inicial | 21,00 € | 18,00 € |
| Edición de ingresos y deducciones | 52,50 € | 54,00 € |
| Restauración | 21,00 € | 18,00 € |

## Recorrido con la clave propia de Gemini

En el primer recorrido pasaron 20 de 24 pasos. El fallo de duplicados afectó a tres comprobaciones de Drive. Tras corregirlo, dos modelos respondieron con HTTP 429 por cuota diaria y en dos recorridos distintos el modelo de respaldo devolvió HTTP 503. En el primero falló una captura y la aplicación pausó las llamadas. Pasaron 13 de los 24 pasos. En el siguiente pasaron 23 pasos. Falló la petición para registrar un ingreso de 35 €. La prueba leía el último ingreso existente de 121 €, lo que podía confundirse con un importe guardado incorrectamente.

Se reforzó [la validación del chat](app/src/androidTest/java/com/gastos/di/LiveAccountJourneyTest.kt) para exigir un único movimiento nuevo del tipo correcto y localizarlo por su identificador antes de comprobar los importes. Cuando el modelo de respaldo devolvió HTTP 503 en la primera captura del siguiente intento, pasaron 8 de 24 pasos. Las comprobaciones del chat distinguieron correctamente la ausencia de nuevos registros.

La opción `-e retryTemporaryGemini true` de la prueba aislada permite usar las acciones de reintento de la interfaz tras un fallo temporal. Espera 35 s y, si vuelve a fallar, 70 s. Admite dos reintentos por operación y cuatro en todo el recorrido. Comprueba los gastos, ingresos y productos antes y después de cada espera. Las respuestas de cuota agotada y los errores de validación no activan esta opción. La aplicación conserva su política habitual de llamadas a Gemini.

La ejecución final superó los 24 pasos. Se observaron dos respuestas de cuota diaria agotada y cuatro fallos temporales del modelo de respaldo. Se recuperaron los borradores del documento con IVA mixto, la nómina y la factura emitida. El documento ilegible quedó pendiente de revisión. Se detectaron las fotos duplicadas y el chat guardó una sola vez tanto el gasto de 12,50 € como el ingreso de 35 €. La fecha imposible no generó ningún movimiento. Al acabar se verificaron de nuevo el libro restaurado y Drive.

La disponibilidad de Gemini y la cuota de la clave propia siguen dependiendo del proveedor. Los tiempos del recorrido incluyen las esperas, que sumaron 175 s. Las pruebas de PDF, facturas con impuestos mixtos, capturas directas, precios por unidad y recuperación de borradores también pasaron.

## Cómo repetir la comprobación gestionada

Se necesita una suscripción de prueba mensual vigente, ya vinculada a la misma cuenta interna de FinAI en ambas instalaciones, y un libro de auditoría privado ya vinculado a Dev. Hay que confirmar la tarjeta de prueba y el aviso de ausencia de cargos en Play antes de usar estos parámetros. Cada ejecución satisfactoria consume un escaneo y una consulta del cupo de prueba.

```sh
adb shell am instrument -w -r \
  -e liveSheetsAudit true -e existingOnly true \
  -e liveManagedSubscription true -e playTestConfirmed true \
  -e class com.gastos.di.LiveManagedSubscriptionTest \
  com.gastos.ingresos.dev.test/androidx.test.runner.AndroidJUnitRunner
```

[La prueba](app/src/androidTest/java/com/gastos/di/LiveManagedSubscriptionTest.kt) no inicia compras. Rechaza una sesión sin el indicador de prueba del servidor, un vencimiento que no sea acelerado y un libro distinto del de auditoría. El [verificador de las pruebas opcionales](scripts/check-optional-adb.py) acepta `--managed` para exigir los 15 métodos. Hay que pasarle los registros de una ejecución completa de cada grupo. Comprueba los estados individuales, las omisiones y los duplicados.
