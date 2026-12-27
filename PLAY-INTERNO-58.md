# FinAI 1.9.26 · Consultas desde Inicio sin contratar IA

El 27 de diciembre de 2026 a las 17:11 de Madrid, [Google Play](https://play.google.com/console/) indicó que la versión 58 estaba disponible para los verificadores internos. Android Publisher confirmó el estado `completed`, la huella del AAB y las [notas en tres idiomas](marketing/playstore/release-notes-1.9.26.txt). Los otros canales conservaron sus versiones, producción 54, alfa 53 y beta 42.

## Paquete de publicación

Se recuperó la configuración local de facturación de FinAI en `scripts/.env`, excluido de Git y accesible solo para el usuario propietario. Se verificaron la URL de Cloud Run, el emisor, el identificador de clave y la clave pública RSA tanto en la configuración como en el código empaquetado. La verificación de compras sigue siendo obligatoria. Los servicios de facturación y de IA respondieron HTTP 200 a sus controles de disponibilidad. Esta prueba no realizó compras.

El AAB de `com.gastos.ingresos` superó la validación con bundletool y la verificación de firma con jarsigner. El certificado de subida coincide con el de la 57. El manifiesto solo cambió de versión. Pasaron 1.476 pruebas JVM. Los informes Lint de Release de la app, ajustes y chat no contienen incidencias. Play advirtió que faltan símbolos de depuración nativos para diagnosticar fallos. El archivo de mapeo de R8 sí se adjuntó.

SHA-256 del AAB publicado `b51e8e2524dec85ea36b1a214ca6836bd858cd847d0d3f6d92dc983f32605c40`.

## Comprobación de la 58 distribuida por Play

La tienda del OnePlus NE2213 actualizó FinAI de la 57 a la 58. ADB confirmó el instalador `com.android.vending` y la fecha de primera instalación original. Se compararon el APK base y las divisiones instaladas del propietario y del usuario temporal. Ambos usaron los mismos archivos.

FinAI Dev reutilizó la autorización existente del libro independiente. [La prueba de origen](app/src/androidTest/java/com/gastos/di/LiveLocalSpendingTest.kt) verificó el libro antes y después de exportar y releer tres tiques y cinco líneas sintéticas. Se restauró el escenario de QA en Sheets. La copia cifrada se importó únicamente en el usuario temporal del móvil. El asistente consultó los movimientos guardados en la base local.

En la pantalla de [perfiles](dev-docs/validation/2026-12-27/play-58/welcome.png) se eligió Particular y después [empezar en manual por 0 €](dev-docs/validation/2026-12-27/play-58/manual.png). El botón de [Inicio](dev-docs/validation/2026-12-27/play-58/inicio.png) abrió el [asistente en modo local](dev-docs/validation/2026-12-27/play-58/asistente.png) sin clave ni suscripción. Se escribieron las tres frases en la misma conversación.

| Texto introducido | Importe esperado y obtenido |
|---|---:|
| [cuanto he gastado este mes?](dev-docs/validation/2026-12-27/play-58/pregunta-1.png) | 9,40 € |
| [mi gasto de este mes](dev-docs/validation/2026-12-27/play-58/pregunta-2.png) | 9,40 € |
| [cuanto gaste en banana este mes.](dev-docs/validation/2026-12-27/play-58/pregunta-3.png) | 3,35 € |

El asistente sumó las líneas de 2,20 € y 1,15 €. Excluyó el batido y el tique de otro mes. Mostró 1,58 kg, de los que 0,58 kg se dedujeron de la otra etiqueta del mismo producto y periodo. Los importes se calcularon de forma independiente de la unidad inferida.

[Inicio después de las consultas](dev-docs/validation/2026-12-27/play-58/inicio-despues.png) siguió mostrando dos gastos por 9,40 € en total. Se comprobó que la clave seguía sin configurar. Tras volver al propietario se retiraron el usuario de pruebas, la copia y su contraseña. El móvil conservó la versión 58.

[Resultados de la verificación y respuestas completas](dev-docs/verificacion-play-interno-58.json) · [Pruebas previas de desarrollo](dev-docs/validation/2026-12-27/chat-local/README.md)
