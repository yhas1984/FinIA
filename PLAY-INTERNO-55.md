# FinAI 1.9.23 · Prueba interna de Google Play

El 27 de diciembre de 2026 a las 14:41, hora de Madrid, [Play Console](https://play.google.com/console/) indicó que el código 55 estaba disponible para los verificadores internos. La cuenta de servicio permitió preparar la edición y devolvió HTTP 403 al confirmarla. La publicación se completó en Play Console con la cuenta del desarrollador. Android Publisher confirmó después la huella del paquete y las [notas de la versión](marketing/playstore/release-notes-1.9.23.txt) en español de España, español de Latinoamérica e inglés de EE. UU.

| Canal | Código anterior | Código confirmado |
|---|---:|---:|
| Interno | 53 | 55 |
| Alfa | 53 | 53 |
| Beta | 42 | 42 |
| Producción | 54 | 54 |

[Resultados de la verificación](dev-docs/verificacion-play-interno-55.json) · [Prueba anterior de suscripción](SUSCRIPCION-GOOGLE-PLAY.md)

## Compilación y distribución

- El paquete `com.gastos.ingresos` ocupa 12.790.090 bytes. Su SHA-256 es `d099d484f293c1d5c76709f93b29ad1b6095cbe5436d1d5b9403fa456f74894b`.
- El AAB usa Android 8 como mínimo y apunta a API 37. Se conservó la configuración de facturación del código 54. Se validaron la firma, el manifiesto, la estructura del paquete y la igualdad de los permisos con la versión anterior.
- Se ejecutaron 1.460 pruebas unitarias en 11 módulos sin errores ni omisiones. Lint de publicación no encontró incidencias.
- Play mostró una advertencia sobre la ausencia de símbolos de depuración nativos. Los binarios ARM64 de AndroidX Graphics Path y DataStore no contienen secciones de símbolos de depuración. El paquete incluye el mapa de ofuscación de R8 para las trazas de Kotlin y Java.

## Dispositivo y libro privado

Se usó un NE2213 con Android 16 conectado por ADB. Google generó los APK de distribución que corresponden a su procesador y densidad. Se compararon su certificado y el sello de Play con la instalación de la versión 54. La actualización por ADB conservó la fecha de primera instalación y los datos. La protección de la aplicación pidió completar la instalación desde Play Store.

FinAI Dev 55 reutilizó la autorización de Google y exigió el libro privado de pruebas ya vinculado. Se verificaron las ocho hojas, las fórmulas, los valores de los modelos 303 y 130 antes y después de restaurar, y la subida, descarga y comprobación de la copia en Drive. Una prueba temporal consultó el estado del dispositivo sin renovar sesiones, solicitar compras ni cambiar la vinculación. La primera consulta confirmó que el periodo de la prueba anterior ya no estaba activo.

La actualización final se completó en Play Store a las 15:03:40. Android confirmó el instalador `com.android.vending` y la versión 55. Las huellas del APK base y de los módulos de procesador y densidad coincidieron con los [APK generados por Google](https://developers.google.com/android-publisher/api-ref/rest/v3/generatedapks/list).

## Renovación de la suscripción de prueba

A las 15:05:37 se confirmó una única compra mensual de prueba de `finai_ai_150`. Play mostró la tarjeta de prueba y el aviso de que no habría cargos. La cuenta anterior de Play ya tenía el plan activo al seleccionarla de nuevo, por lo que se descartó una compra adicional.

| Fuente | Vencimientos sucesivos en Madrid |
|---|---|
| Estado del servidor para la misma compra de prueba | 15:10:37 → 15:15:37 → 15:20:37 |
| Próximo pago en Play Store en el móvil | 15:15 → 15:20 → 15:25 |

El avance de los vencimientos confirma las [renovaciones aceleradas de Play](https://developer.android.com/google/play/billing/test/subscriptions). El servidor identificó la compra como prueba con renovación automática. Su titular interno y el identificador de instalación asociado difieren de los de la prueba anterior. El identificador por sí solo no permite identificar otro teléfono físico.

La primera vinculación manual previa al primer vencimiento indicó que la compra pertenecía a otra cuenta. Se mantuvieron las sesiones de FinAI, Dev y Sheets. La cuenta interna de ambas aplicaciones coincidía con la de la prueba anterior. La nueva titular no figuraba en el selector de Play del móvil. Al reanudar el mismo proceso de FinAI 55 tras la segunda renovación, seguía visible el conflicto de titularidad. Dev no tenía un periodo activo ni antes ni después de reanudar FinAI.

La prueba gestionada terminó en la apertura de sesión con HTTP 403 `SIN_SUSCRIPCION`. No llegó a usar IA. El restablecimiento de cuota en esta instalación queda pendiente de una sesión del titular legítimo. No se transfirió la compra ni se alteraron permisos. Las tres comprobaciones del libro y Drive pasaron de nuevo después del intento.
