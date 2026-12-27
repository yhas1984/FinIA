# FinAI · Consultas locales desde Inicio

27 de diciembre de 2026 · OnePlus NE2213 · Android 16 (API 36) · ADB

El asistente se abre desde [Inicio](dashboard.png) y permite [consultas locales](home-chat.png) sin clave de Gemini ni suscripción. El escáner y su widget mantienen sus requisitos de acceso a la IA.

## Resultados en pantalla

| Texto introducido | Importe esperado y obtenido | Evidencia |
|---|---:|---|
| cuanto he gastado este mes? | 9,40 € | [Primera respuesta](answer-1.png) |
| mi gasto de este mes | 9,40 € | [Segunda respuesta](answer-2.png) |
| cuanto gaste en banana este mes. | 3,35 € | [Desglose de banana](answer-3.png) |

El desglose suma 1,15 € y 2,20 €. La cantidad se muestra como **1,58 kg**. La línea «Banana KG» indica 1 kg. Para «BANANA» se infieren 0,58 kg porque el otro tique del mismo producto y periodo indica una única unidad compatible. Si falta esa evidencia, la fracción se muestra sin unidad. El importe procede de los tiques y es independiente de esa inferencia. Se excluyeron el batido y los 40 € del mes anterior.

## Aislamiento y comprobaciones

1. FinAI Dev usó el permiso existente del libro independiente de Google Sheets. Se exportaron y releyeron tres tiques sintéticos y cinco líneas de producto. Se contrastaron identificadores, fechas, importes y cantidades. Dos tiques correspondían al mes en curso.
2. Se restauró una copia cifrada de esos registros en el paquete aislado `com.gastos.ingresos.uitest.dev`. La prueba partió de un historial vacío, sin sesión de Sheets, clave ni plan activo. El asistente consultó la base local.
3. La prueba abrió Inicio, pulsó el asistente y envió las tres preguntas. Se comprobó cada respuesta en pantalla y en el historial, y se verificó que los datos financieros permanecieran intactos. Las dos ejecuciones pasaron.
4. Se restableció y verificó el libro de pruebas. Se retiraron el paquete aislado, la copia temporal y su contraseña. La aplicación de Google Play se mantuvo en la versión 57.

## Regresión

| Comprobación | Resultado final |
|---|---|
| Android JVM | 1.476 pruebas superadas, incluidas 113 del módulo de chat |
| Backend | 176 pruebas del Worker y 7 de facturación superadas. Comprobación de tipos correcta |
| Lint | 12 módulos en Debug y Release, 24 informes sin incidencias |
| Kotlin y R8 | Compilación con avisos de Kotlin tratados como errores y minificación Release correctas |
| Dispositivo | 161 pruebas superadas de 162 ejecutadas. Una bloqueada por falta de suscripción |

Se cuenta la última ejecución completa de cada método. La prueba de precios con Gemini superó los cuatro casos tras un error temporal del servicio. Esta prueba se hizo por separado en Dev. El recorrido de integración con el libro completó sus 24 pasos.

La prueba de chat y escaneo con cuota gestionada devolvió `HTTP 403 SIN_SUSCRIPCION`. No se hizo ninguna compra. Se comprobó la reutilización del permiso de Google ya concedido y se omitió el método interactivo que vuelve a abrir el selector de cuentas.

La generación del AAB quedó bloqueada por la configuración de facturación de Release. Faltaban `FINAI_BILLING_BACKEND_URL`, `FINAI_BILLING_ENTITLEMENT_ISSUER`, `FINAI_BILLING_ENTITLEMENT_KEY_ID` y `FINAI_BILLING_ENTITLEMENT_PUBLIC_KEY_PEM`. No se publicó una nueva versión.

[Resultados por módulo y método de prueba](resultados.json)
