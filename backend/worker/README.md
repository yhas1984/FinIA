# FinAI Worker · cuenta, suscripción IA y proxy Gemini

Worker de Cloudflare para FinAI. Sustituye el proxy de IA planteado sobre Cloud Run y mantiene
`backend/billing/` intacto para los clientes antiguos de `finai_premium`.

- **Cuenta (Fase B):** perfil mínimo en Firestore y borrado de cuenta con reautenticación.
- **Suscripción IA:** verificación server-side de Google Play (`subscriptionsv2` y `purchases.products`),
  vinculación al `uid`, migración de `linkedPurchaseToken` y sesión de 24 h.
- **Proxy IA:** OCR de tickets/facturas/nóminas/PDF y chat, con cuota mensual atómica, idempotencia,
  reembolso ante fallos del proveedor y enrutado de modelos en servidor.
- **Local-first:** los movimientos, tickets, PDFs, NIFs e importes **no se guardan** en Firestore,
  D1, KV, R2 ni en la caché de Cloudflare. Solo viven en RAM durante la petición y en Room en el
  dispositivo. La idempotencia guarda estado/hash, nunca el cuerpo de la respuesta.

## Endpoints

| Método | Ruta | Auth | Descripción |
|---|---|---|---|
| `GET` | `/` | — | Salud `{ "status": "ok" }` |
| `GET` | `/healthz` | — | Salud `{ "status": "ok" }` |
| `GET` | `/v2/account/profile` | Firebase ID token | Perfil mínimo + resumen de `entitlements` |
| `PUT` | `/v2/account/profile` | Firebase ID token | `profile_type`: `particular` \| `autonomo` |
| `DELETE` | `/v2/account` | Firebase ID token + `auth_time <= 300 s` | Borra perfil, desvincula compras y borra el usuario de Firebase Auth |
| `POST` | `/v2/subscriptions/verify` | Firebase ID token + `X-Device-Instance-Id` | Verifica `subs` o `inapp`, reconoce la compra, ocupa un slot de dispositivo y emite `session_token`. `?recover=true` confirma la sustitución cuando los 3 slots están ocupados |
| `POST` | `/v2/subscriptions/session` | Firebase ID token + `X-Device-Instance-Id` | Renueva la sesión por titularidad de la cuenta sin la compra local. Con los 3 slots ocupados exige `?recover=true`; es la vía de «Recuperar este móvil» |
| `GET` | `/v2/subscriptions/device` | Firebase ID token + `X-Device-Instance-Id` | Comprueba sin mutar si este móvil ocupa slot: `200` o `403 DISPOSITIVO_NO_VINCULADO`. No emite token ni toca `visto_en_ms` |
| `GET` | `/v2/subscriptions/status` | `session_token` + `X-Device-Instance-Id` | Estado, `suscripcion` (`product_id`, `base_plan_id`, `estado`) y cuota; `?refrescar=true` + `X-Purchase-Token` revalida contra Play |
| `POST` | `/v2/ai/ocr` | `session_token` | `multipart/form-data` con `archivo` y `metadata` |
| `POST` | `/v2/ai/chat` | `session_token` | Consultas, comandos de voz o chat |

Cabeceras de cuota en respuestas de suscripción e IA:
`X-FinAI-Periodo`, `X-FinAI-Escaneos-Restantes`, `X-FinAI-Consultas-Restantes`,
`X-FinAI-Aviso-80`, `X-FinAI-Fecha-Reinicio`.

Códigos estables: `TOKEN_INVALIDO`, `REAUTH_REQUIRED`, `SIN_SUSCRIPCION`,
`DISPOSITIVO_NO_VINCULADO`, `INTEGRIDAD_FALLIDA`, `ENTRADA_INVALIDA`, `CONFLICTO_IDEMPOTENCIA`,
`DOCUMENTO_ILEGIBLE`, `CUOTA_AGOTADA`, `RATE_LIMITED`, `ERROR_PROVEEDOR_IA`. Se añade
`ERROR_INTERNO` para fallos de Play/Firebase no clasificables; el cliente debe tratarlo como
error temporal.

`DISPOSITIVO_NO_VINCULADO` (403) no significa que la suscripción esté inactiva: este móvil ya
no está entre los 3 slots. La app conserva la suscripción, explica el caso y ofrece
«Recuperar este móvil», que llama a `POST /v2/subscriptions/session?recover=true` tras
confirmación. Renovar un token caducado nunca sustituye a otro móvil: con los 3 slots
ocupados, `verify` y `session` responden `403 DISPOSITIVO_NO_VINCULADO` salvo `recover=true`.
Antes de renovar, la app consulta `GET /v2/subscriptions/device` para detectar el caso sin
mutar la lista.

## Autenticación

1. **Firebase ID token** (RS256) en `Authorization: Bearer ...` para cuenta y `verify`.
   Se valida contra el JWKS oficial cacheado en el isolate: `iss`, `aud`, `sub`, `exp` y firma.
2. **Session token** HS256 emitido por `verify` y `session`, TTL 24 h, claims
   `{ sub, th, pkg, ai, dev, iat, exp, iss }`. Se usa en `status` y en `/v2/ai/*`.
3. `POST /v2/ai/*` exige además `X-Idempotency-Key` (UUID v4) y `X-App-Package`.
4. `X-Device-Instance-Id` es obligatoria en `verify`, `session`, `status` y `/v2/ai/*` para
   tokens nuevos. Se guarda su SHA-256 (nunca el identificador en claro) y se conservan como
   máximo 3 dispositivos simultáneos por compra. La LRU expulsa al que lleva más tiempo sin
   usarse; usar `status` o la IA también actualiza `visto_en_ms` (una escritura por hora).
   El móvil expulsado recibe `403 DISPOSITIVO_NO_VINCULADO` y puede recuperar el slot con
   `POST /session?recover=true` tras confirmarlo en la app; no se le borra la suscripción.
   `GET /device` permite comprobar el slot sin escribir ni renovar nada.
5. **Sin ventana de gracia (decisión definitiva):** `verify` y `session` exigen
   `X-Device-Instance-Id` desde el primer día del despliegue. No existe una fecha de gracia:
   aceptar peticiones sin cabecera permitía obtener un token sin `dev` y saltarse el límite de
   3 dispositivos y la LRU. Una app 1.9.14 conserva su token legacy sin `dev` hasta que caduque
   (máximo 24 h) y `status` y `/v2/ai/*` lo siguen aceptando; después debe actualizarse. El
   despliegue del Worker debe ir antes que la publicación de la app 1.9.15.

## Cuota y modelos

- 150 escaneos + 150 consultas por ciclo mensual.
- Solo cuando Google Play devuelve [`testPurchase`](https://developers.google.com/android-publisher/api-ref/rest/v3/purchases.subscriptionsv2)
  se usa el período `test_<vencimiento en milisegundos UTC>`. Una nueva consulta del mismo
  ciclo conserva el consumo. Las renovaciones aceleradas del mismo día tienen cuotas
  independientes. La aplicación no puede activar este modo mediante el cuerpo de la petición.
- Imagen: 1 escaneo. PDF: `ceil(páginas / 5)`, máximo 20 páginas.
- Aviso al 80 % (`>= 120`) en cabecera y `aviso_80_por_ciento`.
- Al 100 %: `429 CUOTA_AGOTADA` con `fecha_reinicio` y `fallback` a modo manual/BYOK.
- OCR: `gemini-helium` como modelo principal (con `thinkingLevel` `low`/`medium` según
  `perfil_ocr` y `mediaResolution` alta) y respaldo automático a `gemini-3.8-flash` si la
  respuesta no valida, el modelo no está disponible (`404`), supera el límite por
  modelo/RPM/RPD (`429`), falla temporalmente (`5xx`) o agota el tiempo de espera, dentro de un
  presupuesto total de 50 s (subida de PDF, intento principal y respaldo) y con limpieza de
  Files API en `waitUntil`. No reintenta ni cambia de modelo ante errores de autenticación
  (`401`/`403`), petición inválida (`400`) o cuota global de facturación/gasto (`429` global).
- Chat: `gemini-helium` como modelo principal y `gemini-3.8-flash` como respaldo automático,
  protegido por lista permitida en `GEMINI_CHAT_MODEL` para evitar desvíos de cuota/coste. La
  lista conserva `gemini-4-hydrogen` mientras siga disponible para permitir rollback por
  variable sin desplegar código. Máximo 6 turnos / 12 mensajes, 2.000 caracteres por mensaje y
  16.000 totales. Acepta el formato canónico `{ rol, texto }` y, defensivamente, strings
  (`["hola"]` → `{ rol: "user", texto: "hola" }`). Si el proveedor rechaza la autenticación
  o la petición, agota la cuota global o supera el tiempo de espera, el Worker devuelve
  la consulta reservada sin llamar al modelo de respaldo.
- Los PDFs grandes (> 1,5 MiB por defecto) se suben a la Files API de Gemini para no convertir
  10 MiB a Base64 en el Worker; se borran al terminar. La URL de subida se valida contra el
  origen oficial de Gemini antes de enviar la API key.

## Firestore

Base configurable con `FIRESTORE_DATABASE_ID` (`finai` o `(default)`).

1. `users/{uid}`: `uid`, `email`, `auth_providers`, `profile_type`, `created_at`, `updated_at`.
2. `entitlements/{token_hash}`: vínculo `uid`, `tipo` (`subscription`/`one_time`), producto,
   estado, fin de periodo, `ai_incluida`, dispositivos recientes. **Nunca** guarda el
   `purchaseToken`; solo su SHA-256 en base64url (el mismo `token_hash` que usa
   `backend/billing`, para conservar a los compradores previos de `finai_premium`).
3. `ai_quotas/{token_hash}_{periodo}`: contadores atómicos y fechas del ciclo. Solo
   `token_hash`/periodo; **nunca** guarda `uid`.
4. `ai_idempotency/{idempotency_key}`: estado `en_vuelo`/`completado`, hash de la petición,
   unidades y código HTTP. **No guarda el cuerpo** con datos del ticket/factura. Una clave ya
   completada devuelve `409 CONFLICTO_IDEMPOTENCIA` sin volver a cobrar; una reserva `en_vuelo`
   huérfana se libera tras un lease de 2 minutos.

El borrado de cuenta guarda una marca de revocación en `deleted_accounts/{sha256(uid)}` (SHA-256
en base64url, sin `uid` ni correo en claro), elimina `users/{uid}` cuando Auth confirma el borrado y limpia `uid`,
`vinculado_uid`, `orderId` y dispositivos de los entitlements. `ai_quotas` no escribe `uid`
(la limpieza defensiva elimina el campo en documentos legacy) y `ai_idempotency` conserva `uid`
solo para el aislamiento 409, quitándolo al borrar. La marca dura 48 h tras confirmar Auth y 30 días solo si Auth
falló y hay que reintentar; el Cron la purga al vencer. El registro mínimo de compra
(`token_hash`, producto, estado, fechas) se conserva 5 años.

Los perfiles con `deleted_at` escritos por la versión anterior del Worker se tratan como
eliminados (`410 CUENTA_ELIMINADA` al leer el perfil y `403 SIN_SUSCRIPCION` al verificar o usar
la IA) y nunca se resucitan. El script `scripts/migrate-legacy-tombstones.mjs` los migra a
`deleted_accounts/{sha256(uid)}` y elimina `users/{uid}` (ver «Migración única»).

Las operaciones de cuota usan una transacción de Firestore (`beginTransaction` + `batchGet` +
`commit`) y reintentan ante `ABORTED`. El Cron diario (`03:00 UTC`) pagina la limpieza de
idempotencia, expira suscripciones, revoca compras anuladas con `voidedpurchases.list` y purga
cuotas de más de 60 días, entitlements desvinculados cuyo `retener_hasta_ms` venció y marcas
`deleted_accounts` vencidas. No puede revalidar el estado individual de una suscripción sin el
`purchaseToken`; para eso están `verify` y `status?refrescar=true`.

## Secretos y configuración

`wrangler.toml` contiene solo variables no sensibles. Los secretos se cargan con:

```bash
npx wrangler secret put GEMINI_API_KEY
npx wrangler secret put GOOGLE_SERVICE_ACCOUNT_JSON
npx wrangler secret put SESSION_TOKEN_SECRET
```

`SESSION_TOKEN_SECRET` debe tener al menos 32 caracteres aleatorios. `PLAY_BASE_PLAN_IDS`
(`mensual,anual`) limita los planes base aceptados; el valor de Play tiene prioridad sobre el
`base_plan_id` que envíe el cliente.

La cuenta de servicio necesita acceso a Android Publisher, Firestore, Firebase Authentication
(Identity Toolkit) y Play Integrity. `GOOGLE_SERVICE_ACCOUNT_JSON` es el JSON completo con
`client_email` y `private_key`; nunca se sube al repositorio.

`REQUIRE_PLAY_INTEGRITY=false` hasta que Play Console y la API estén vinculados de extremo a
extremo. Cuando se active, se exige `PLAY_RECOGNIZED`, `MEETS_DEVICE_INTEGRITY`, `LICENSED` y
un `timestampMillis` de menos de 5 minutos.

## Desarrollo y pruebas

```bash
cd backend/worker
npm ci --no-audit --no-fund
npm run typecheck
npm test
npx wrangler deploy --dry-run
```

La suite usa un Firestore en memoria y un `fetch` simulado para Play, Gemini, OAuth, JWKS y
Firebase Auth. Cubre estados de `subscriptionsv2`, `linkedPurchaseToken`, Play Integrity,
concurrencia de cuota, idempotencia, reembolsos 5xx vs 422, enrutado OCR `gemini-helium` con
respaldo `gemini-3.8-flash` ante JSON inválido, 404, 429, 5xx y timeout, protección de cuota
global y lista permitida de chat, validación de archivos/chat, cuenta y borrado, CORS y
auditoría de logs.

## Migración única de tombstones legacy

El commit `c478a45` guardó el tombstone dentro de `users/{uid}`. Antes de desplegar sobre una
base que haya usado esa versión, ejecuta el script desde `backend/worker` (dry-run por defecto):

```bash
GOOGLE_APPLICATION_CREDENTIALS=/ruta/cuenta-servicio.json \
FIREBASE_PROJECT_ID=finai-501616 FIRESTORE_DATABASE_ID=finai \
node scripts/migrate-legacy-tombstones.mjs

# Revisa el recuento y aplica:
GOOGLE_APPLICATION_CREDENTIALS=/ruta/cuenta-servicio.json \
FIREBASE_PROJECT_ID=finai-501616 FIRESTORE_DATABASE_ID=finai \
node scripts/migrate-legacy-tombstones.mjs --apply
```

Solo lee `users` con `deleted_at`, es idempotente y no imprime `uid` ni correo; con `--verbose`
muestra únicamente el hash. No necesita secretos del Worker y no toca `backend/billing`.

## Despliegue

El [informe de suscripciones de prueba](../../SUSCRIPCION-GOOGLE-PLAY.md) identifica la versión
de `finai-ai-proxy` que corrige las renovaciones posteriores al [despliegue inicial](../../DESPLIEGUE-CLOUDFLARE.md).
Estos comandos consultan la versión activa y preparan otra sin cambiar el tráfico.

```bash
cd backend/worker
npm ci
npm run typecheck
npm test
npx wrangler deployments status --name finai-ai-proxy
npx wrangler versions upload --name finai-ai-proxy --strict --keep-vars --dry-run
```

En un entorno nuevo hay que crear la suscripción `finai_ai_150` en Play Console, vincular
la cuenta de servicio, confirmar la base Firestore (`finai` o `(default)`) y cargar los secretos.

Para publicar, ejecuta el último comando sin `--dry-run`. Comprueba los enlaces a recursos,
la configuración, `GET /healthz` y las solicitudes CORS de chat y OCR en la URL de vista previa.
Antes de activar la versión, comprueba que el despliegue de origen sigue siendo el esperado.
Con el identificador de versión validado en `VERSION_ID`, ejecuta
`npx wrangler versions deploy "${VERSION_ID}@100%" --name finai-ai-proxy`.
Verifica de nuevo el porcentaje de tráfico y las respuestas HTTP en producción.

## Limitaciones conocidas

- El rate limit por usuario/minuto es en memoria del isolate (best-effort en Workers Free).
  Cubre `/v2/ai/*`, `/v2/subscriptions/verify` y `/v2/account/*`. Para un límite global estricto
  haría falta Durable Objects o Firestore, con coste adicional.
- El Cron revoca compras anuladas con `voidedpurchases.list` y expira suscripciones por fecha,
  pero no revalida el estado individual de cada suscripción contra Play sin su `purchaseToken`.
  Esa revalidación explícita está en `verify` y `status?refrescar=true`.
- `backend/billing/` (Cloud Run) sigue siendo el backend legacy de `finai_premium`; este Worker
  no sirve `/v1/*`.
