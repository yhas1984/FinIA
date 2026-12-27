# Auditoría técnica de FinAI 1.9.22

> **Informe histórico.** Las observaciones de esta página corresponden a `769f746`. El [informe de correcciones y revisión de Sheets](AUDITORIA-SHEETS-Y-CORRECCIONES.md) recoge los resultados posteriores. Las pruebas del parche ya están integradas en la rama de trabajo y se han ampliado. Aplica el parche solo en una copia de la revisión original.

**Revisión** `769f746` · **Rama** `chore/release-v54` · **Versión** 54 · **Fecha** 26 de diciembre de 2026 UTC

**Recomendación de publicación.** Corregir los cuatro hallazgos de prioridad alta antes de distribuir esta compilación. Los informes pueden omitir ingresos o inflar importes. El backend puede volver a vincular datos de una cuenta eliminada. Si esta versión ya está en uso, conviene cotejar los CSV y resúmenes afectados con los movimientos originales y revisar los registros de compra que conserven vínculos tras una baja.

La revisión detectó **nueve hallazgos**. Diez pruebas nuevas reprodujeron ocho de ellos en entornos aislados. El de Wallet se identificó por lectura del código y requiere confirmación en dispositivo. Ninguna prueba usó compras, documentos o cuentas reales. Los resultados describen la revisión del repositorio. Se desconoce la frecuencia de estos casos en producción.

| Prioridad | Área | Resultado observado | Evidencia |
|---|---|---|---|
| Alta · 1 | Informe CSV | Un ingreso de 1.000 € produce solo la cabecera y un mensaje de éxito | Prueba del ViewModel |
| Alta · 2 | Libro y resumen | Una base de 100 € pasa a 200 € cuando dos cargos comparten base | Dos pruebas de cálculo |
| Alta · 3 | Libro de gastos | Dos representaciones de una misma factura neta muestran 106 € y 121 € | Prueba del generador |
| Alta · 4 | Borrado de cuenta | El identificador eliminado reaparece en una compra | Dos pruebas de concurrencia simulada |
| Media · 5 | Borrado por lotes | Con 501 registros de idempotencia queda uno vinculado | Prueba de límite |
| Media · 6 | Suscripción de IA | Después de 24 meses se reutiliza una cuota vencida | Prueba del calendario |
| Media · 7 | Restauración de compra | Una compra activa hereda la fecha de purga de su anterior vínculo | Prueba con reloj simulado |
| Media · 8 | Estado de suscripción | La pantalla recibe el error inicial tras una renovación satisfactoria | Prueba del repositorio |
| Media · 9 | Google Wallet | La primera conexión puede importar avisos anteriores a la activación | Revisión estática |

## 1. El informe general CSV omite movimientos

La pantalla [Informes](feature/backup/src/main/java/com/gastos/feature/backup/BackupScreen.kt#L131) ofrece filtros de gasto e ingreso, vista previa, guardado y envío. Las tres rutas llegan a [BackupViewModel.kt, líneas 731–752](feature/backup/src/main/java/com/gastos/feature/backup/BackupViewModel.kt#L731), donde elegir CSV fuerza `generateLedger`. El [libro de recibidas](feature/backup/src/main/java/com/gastos/feature/backup/FinancialReportWriter.kt#L150) solo admite gastos con suficiente información fiscal. Existe un [generador general](feature/backup/src/main/java/com/gastos/feature/backup/FinancialReportWriter.kt#L109) que sí incluye ingresos, productos y totales.

**Prueba.** Con Pro activo, un único ingreso sintético de 1.000 € y filtro de ingresos, `exportToCsv` devolvió éxito y escribió únicamente la cabecera del libro. Los movimientos originales siguen en la base de datos.

**Corrección.** Seleccionar el documento independientemente del formato. En Informes, usar `generateReport` para CSV y PDF. Reservar `generateLedger` para la opción de gestoría. Probar las tres acciones con ingresos, gastos sin desglose y categorías mixtas. Informar al usuario si el filtro deja el informe vacío.

## 2. El libro y el resumen duplican bases compartidas

El [modelo de impuestos](core/domain/src/main/java/com/gastos/domain/model/DocumentTaxes.kt#L15) admite varios cargos sobre la misma base. El [generador](feature/backup/src/main/java/com/gastos/feature/backup/FinancialReportWriter.kt#L159) emite una fila por cargo y suma su base y cuota. El [resumen](feature/backup/src/main/java/com/gastos/feature/backup/FiscalSummary.kt#L327) agrega todas las bases de los [componentes](feature/backup/src/main/java/com/gastos/feature/backup/FiscalSummary.kt#L522). No comprueba si esas bases se solapan.

**Prueba.** Con base 100 €, cargos 21 € y 5,20 € y total 126,20 €, el libro emitió importes de 121 € y 105,20 €. Suman **226,20 €**. El resumen calculó una base de **200 €**. Ambas pruebas usaron una sola factura.

**Corrección.** Separar la base del documento de las bases de sus componentes. Distinguir los conceptos fiscales y reconciliar cada documento antes de incluirlo. Si la relación entre bases es ambigua, indicar revisión. Evitar deduplicar solo por igualdad numérica, porque dos líneas independientes pueden tener la misma base.

## 3. El importe del libro cambia al añadir el desglose de una retención

En [FinancialReportWriter.kt, líneas 159–203](feature/backup/src/main/java/com/gastos/feature/backup/FinancialReportWriter.kt#L159), la rama con cargos completos emite base más cuota. La rama con campos agregados comprueba además la retención y puede elegir el neto. Ambas escriben la misma columna «Monto».

**Prueba.** Base 100 €, cuota 21 €, retención 15 € y total registrado 106 €. Sin componentes detallados se exportaron 106 €. Al añadir el desglose equivalente se exportaron 121 €.

**Corrección.** Definir el significado de «Monto» una sola vez. Exportar el bruto, la retención y el neto por separado cuando estén disponibles. Verificar que cambiar la representación de una factura mantiene sus importes y que una retención solo se aplica una vez.

## 4. Una operación en curso puede deshacer la anonimización

La [rutina de baja](backend/worker/src/account.ts#L156) elimina el perfil, registra la baja y sustituye los datos de compra por un registro mínimo. La [política del proyecto](docs/privacy.html#L152) prevé retirar el identificador de usuario, pedido y dispositivos. Se reprodujeron dos secuencias independientes.

- **Tarea diaria.** La [tarea de expiración](backend/worker/src/cron.ts#L167) leyó una compra, la baja terminó correctamente y la tarea volvió a guardar la versión antigua con el identificador. El [cliente REST](backend/worker/src/firestore.ts#L221) envía el documento completo sin condicionar la escritura a la versión leída. Firestore reemplaza los campos existentes al actualizar sin máscara. [Referencia de Firestore](https://firebase.google.com/docs/firestore/reference/rest/v1/Write)
- **Verificación de compra.** El Worker [comprueba la cuenta](backend/worker/src/subscriptions.ts#L199) antes de consultar Play. En la prueba, la baja terminó durante la consulta. La [transacción posterior](backend/worker/src/subscriptions.ts#L452) volvió a guardar el identificador de la cuenta eliminada. Ambas operaciones devolvieron HTTP 200. No se recreó el perfil de usuario.

**Corrección.** Comprobar el marcador de baja y el perfil activo dentro de cada transacción que asocia una compra. En las tareas programadas, releer el documento y comprobar su versión y estado antes de modificarlo. Actualizar solo los campos de estado necesarios. Probar también el cruce con una renovación y con la conciliación de reembolsos.

## 5. El borrado no continúa después de los primeros 500 registros

[Account.ts, líneas 165–195](backend/worker/src/account.ts#L165) limita cada consulta a 500 documentos sin paginar. Al sembrar 501 registros de idempotencia con el mismo identificador, la baja devolvió éxito y quedó un registro vinculado. El caso simula un volumen alto. La limpieza programada por vencimiento puede eliminar el registro más tarde.

**Corrección.** Registrar la baja antes de empezar a limpiar, procesar lotes reanudables hasta agotar cada colección y comprobar que quedan cero referencias antes de marcar la tarea como completa. Cubrir 499, 500 y 501 documentos e interrupciones entre lotes.

## 6. El cálculo de la cuota mensual se detiene en el mes 24

El [Worker](backend/worker/src/subscriptions.ts#L246) parte de la fecha de concesión de la suscripción que comunica Google Play. [Referencia de Google Play](https://developers.google.com/android-publisher/api-ref/rest/v3/purchases.subscriptionsv2)

[Quota.ts, líneas 22–60](backend/worker/src/quota.ts#L22) trata como anual también una duración superior a 60 días y limita el avance del periodo a 24 pasos. El [servicio de IA](backend/worker/src/ai.ts#L93) usa el intervalo resultante para leer los contadores.

**Prueba.** Para un alta el 8 de enero de 2024, vencimiento el 8 de enero de 2027 y consulta el 9 de febrero de 2026, devolvió del 8 de diciembre de 2025 al 8 de enero de 2026. Correspondía del 8 de febrero al 8 de marzo de 2026. Esto puede arrastrar consumo anterior y mostrar una fecha de reinicio pasada.

**Corrección.** Calcular el índice mensual desde el inicio y ajustar los límites al día de renovación y al vencimiento. Para toda suscripción activa, exigir que la fecha actual esté dentro del intervalo. Probar años bisiestos, días 29–31 y los meses 24, 25 y 36.

## 7. La purga de una baja puede retirar el vínculo de una compra restaurada

La [baja](backend/worker/src/account.ts#L176) añade `retener_hasta_ms`. Al restaurar una compra, las rutas de [pago único](backend/worker/src/subscriptions.ts#L459) y [suscripción](backend/worker/src/subscriptions.ts#L352) mezclan los campos anteriores con los nuevos. La [purga diaria](backend/worker/src/cron.ts#L197) usa la fecha heredada.

**Prueba.** Tras borrar la primera cuenta y restaurar el pago único con una nueva, comprobé que el vínculo estaba activo. Al adelantar el reloj al vencimiento de la retención, la purga eliminó el registro. Esto afecta al vínculo en Firestore, sin modificar la compra en Google Play.

**Corrección.** Retirar el campo de retención al volver a vincular y exigir que el documento siga desvinculado al eliminarlo. Verificar tanto pagos únicos como suscripciones.

## 8. La renovación correcta devuelve el error anterior

En [AccountSubscriptionManager.kt, líneas 206–220](core/data/src/main/java/com/gastos/data/account/AccountSubscriptionManager.kt#L206) se aplica el resultado del reintento, pero se devuelve la respuesta original. [AccountViewModel.kt](feature/settings/src/main/java/com/gastos/feature/settings/AccountViewModel.kt#L95) usa ese valor para mostrar el aviso.

**Prueba.** Tras un 401, una renovación correcta y un segundo estado activo, el gestor habilitó la IA y devolvió `TOKEN_INVALIDO` al llamador.

**Corrección.** Devolver el resultado del segundo intento tras aplicar el estado. Comprobar que la pantalla y el estado persistido coinciden cuando la renovación tiene éxito, falla por red o confirma una baja.

## 9. Wallet puede recuperar avisos anteriores a la activación

**Pendiente de validación en dispositivo.** La [interfaz](app/src/main/res/values/automation_strings.xml#L37) anuncia nuevos avisos y el [README](README.md#L27) describe pagos futuros. [AutomationScreen.kt](app/src/main/java/com/gastos/automation/AutomationScreen.kt#L134) activa la captura antes de abrir el permiso. Al conectar, [WalletNotificationService.kt](app/src/main/java/com/gastos/WalletNotificationService.kt#L34) busca avisos de hasta seis horas de antigüedad y les asigna la sesión actual. El [almacén](core/data/src/main/java/com/gastos/storage/WalletPaymentStore.kt#L41) guarda un identificador de sesión sin hora de activación. Android devuelve los avisos que sigan visibles al consultar la lista activa. [Referencia de Android](https://developer.android.com/reference/android/service/notification/NotificationListenerService#getActiveNotifications())

**Corrección y prueba.** Guardar el inicio de cada activación y usarlo como límite inferior en la recuperación y en la recepción en vivo. Verificar que un aviso pendiente de antes del consentimiento se descarta y que otro posterior, recibido durante una desconexión, se importa una sola vez.

## Comprobaciones y alcance

| Comprobación | Resultado |
|---|---|
| Android, `testDebugUnitTest` | 1.366 pruebas superadas en 11 módulos, 0 omitidas. Se forzó la ejecución de las tareas de prueba. Voz carece de pruebas unitarias propias. |
| Android, `:app:assembleDebug` | Compilación correcta. APK `com.gastos.ingresos.dev`, versión `1.9.22-dev`, SDK mínimo 26 y objetivo 36. |
| Android, `:app:lintDebug` | 0 errores y 44 advertencias en el análisis regenerado sin conexión. |
| Servicio de facturación Kotlin, `./gradlew -p backend/billing test` | 7 pruebas superadas. |
| Worker, `npm run typecheck` y `npm test` | Tipos correctos y 137 pruebas superadas. |
| Pruebas nuevas en copias temporales | 5 en Android y 5 en el Worker. Las 10 fallaron en las aserciones indicadas. Están separadas de las 1.510 existentes. |

**Cobertura.** Se priorizaron informes y cálculos, tratamiento de datos locales, consentimiento, facturación, cuotas, restauración de compras y eliminación de cuentas. También se revisaron el manifiesto, configuración de compilación, flujos de copia y documentación. Las pruebas Android fueron de JVM, con servicios simulados. Las del Worker usaron Firestore en memoria y respuestas simuladas de Google. No se validaron una versión firmada, el despliegue, las operaciones reales de Drive, Play, Firebase o Gemini ni la interfaz en dispositivo. El entorno no tenía aceleración KVM ni un emulador configurado. La revisión de importes comprueba la coherencia interna de los datos y carece de alcance jurídico o tributario.

**Interpretación de lint.** Dos avisos `TrustAllX509TrustManager` proceden de `google-http-client:1.45.2`. Las llamadas revisadas en [Sheets](feature/backup/src/main/java/com/gastos/feature/backup/SheetsExportService.kt#L405), [copias](feature/backup/src/main/java/com/gastos/feature/backup/CloudBackupService.kt#L184) y [fotos](feature/backup/src/main/java/com/gastos/feature/backup/InvoiceDriveService.kt#L233) usan el constructor estándar de transporte. No encontré que la app active el modo señalado por lint. Los avisos de versiones disponibles dependen de la caché local.

**Prevención.** La [integración continua](.github/workflows/android.yml#L35) comprueba Android y algunas regresiones en emulador. Añadir la verificación de tipos y las pruebas de ambos servicios, junto con los casos adjuntos una vez corregidos. Mantener al menos una prueba que atraviese el ViewModel hasta el CSV, porque las pruebas directas de cada generador pueden pasar aunque la pantalla elija el equivocado.

### Reproducción en una copia de trabajo

El [parche de pruebas](AUDITORIA-1.9.22-pruebas.patch) añade cuatro archivos de test. Se verificó su aplicación y se compararon sus archivos con los ejecutados. No se aplicó al código de la aplicación. Para repetir las comprobaciones en una copia de `769f746` con SDK Android 36, JDK 17 y Node 22, colocar el parche en la raíz y ejecutar los bloques por separado. En esta revisión, los comandos de pruebas nuevas terminan con código de error por las discrepancias documentadas.

```bash
git apply --check AUDITORIA-1.9.22-pruebas.patch
git apply AUDITORIA-1.9.22-pruebas.patch
./gradlew :feature:backup:testDebugUnitTest --tests '*Audit*Test' \
  :core:data:testDebugUnitTest --tests '*AuditRefreshTest' --continue --max-workers=2
```

```bash
cd backend/worker
npm ci --ignore-scripts --no-audit --no-fund
npm run typecheck
npm test -- test/audit.test.ts
```

**Criterio para cerrar los hallazgos.** Hacer que pasen los diez casos sin perder la cobertura anterior. Confirmar la activación de Wallet en Android. En un entorno de pruebas de Firestore, comprobar las dos secuencias de borrado concurrente y verificar que no quedan referencias al identificador eliminado.
