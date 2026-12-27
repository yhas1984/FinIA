# 💰 FinAI

**Asistente financiero personal para Android** con inteligencia artificial integrada (Gemini), escaneo de facturas desde el chat, comandos por voz y chat conversacional. Pensado para gestión de gastos, ingresos y facturación, con moneda y configuración fiscal adaptables. El alta manual empieza con IVA 0 % editable y conserva los impuestos reales de documentos escaneados o guardados. Incluye extracción multi-país (MX, AR, CO, CL, PE, US…).

> 🌐 **Idiomas** — La app está disponible en **español** e **inglés** y sigue el idioma del sistema. | Read this in [**English**](README.en.md).

---

## ✨ Características principales

- 🤖 **Asistente IA (Gemini)** — chat conversacional con memoria local; streaming solo en Premium e instrucciones personalizables.
- 📷 **Escaneo de facturas y nóminas** — desde el propio chat (cámara o galería): registra directamente el total o líquido leído, conservando proveedor, fecha, número, impuestos y productos disponibles. Los desgloses incompletos o con diferencias no bloquean el registro ni crean una revisión pendiente. Mantiene la detección de duplicados.
- 🎙️ **Comandos por voz** — registra gastos, ingresos o consulta tu balance hablando (SpeechRecognizer de Android, es-ES).
- 💬 **Chat con streaming** — el asistente responde en tiempo real, recordando el contexto de la conversación.
- 🛒 **Consultas inteligentes** — entiende periodos ("esta semana", "en julio"), productos concretos ("agua", "café") y aclara ambigüedades mostrando las coincidencias exactas antes de decidir.
- 📊 **Dashboard** — resumen de ingresos, gastos, balance, actividad de los últimos 7 días, desglose por categoría y calendario financiero mensual configurable.
- 🏷️ **Categorías y subcategorías** — catálogo persistente para gastos e ingresos, con creación, renombrado y archivo; cada subcategoría pertenece a su categoría. Las reglas locales por comercio se aplican a registros futuros. Las etiquetas y UUID viajan a Sheets y al respaldo.
- 🧾 **Edición manual** de gastos e ingresos, con consulta de productos y desglose fiscal. Las líneas de producto aún no se editan desde la app.
- ☁️ **Google Sheets: exportación + sincronización multimoneda** — Libro continuo con Facturas Recibidas, Ingresos, Productos, Impuestos, Resumen y Análisis personal, con filtros por mes/año e importes originales y convertidos.
- 🔄 **Sincronización FinAI → Sheets** — altas, ediciones y borrados se identifican por UUID y se envían al libro y cuenta concretos. Las columnas y hojas personales se conservan. Los cambios en Sheets no se importan a la app.
- ☁️ **Google Drive** — subida automática de las imágenes de gastos e ingresos si Premium y Google están conectados, con reintento y limpieza del temporal de cámara.
- 🗑️ **Fotos remotas** — borrar una factura local no elimina automáticamente su foto de Drive; la copia remota se conserva, salvo que se marque expresamente la opción de borrado del archivo remoto.
- 💎 **Premium** (pago único vía Google Play Billing, con flag debug independiente) — amplía la memoria del asistente de 3 a 10 turnos y desbloquea Sheets/Drive.
- 🔐 **Backup recuperable** — archivo `.finai` cifrado para todos; copia automática versionada en Google Drive para Premium.
- 📄 **Documentos PDF** — importa desde el chat o comparte a FinAI; un documento por archivo, hasta 20 páginas y 10 MiB. Gemini recibe el PDF original y la previsualización se renderiza en un proceso aislado.
- 📄 **Informes CSV y PDF** filtrados por periodo, tipo, categoría y subcategoría, con totales parciales si falta alguna tasa.
- 💳 **Google Wallet opcional** — captura local de avisos compatibles de pagos futuros, desactivada inicialmente. Requiere consentimiento y acceso a notificaciones de Android. No guarda textos originales ni los envía a Gemini; no infiere impuestos ni el país del comercio. La fecha corresponde al aviso de pago y se distingue de la fecha impresa de un recibo.
- 🎯 **Límites mensuales** — por categoría de gasto y moneda, con repetición mensual y aviso opcional; los ingresos no reducen el gasto calculado.
- ↩️ **Correcciones en el chat** — selección explícita ante ambigüedad, operaciones idempotentes y deshacer durante 30 días si no hubo otra edición. Un importe ajustado conserva su desglose original y queda marcado.
- 🌓 **Tema claro/oscuro/sistema**.

---

## 🛠️ Stack técnico

| Capa | Tecnología |
|---|---|
| **UI** | Jetpack Compose (BOM `2026.12.00`), Material 3, Navigation Compose `2.10.2` |
| **DI** | Hilt `2.61` |
| **Persistencia** | Room `2.8.5` (SQLite), DataStore Preferences `1.3.0`, EncryptedSharedPreferences (API key) |
| **IA** | API REST de Gemini mediante OkHttp |
| **Voz** | SpeechRecognizer de Android (es-ES) |
| **Cámara** | `ActivityResultContracts.TakePicture` (app de cámara del sistema) + FileProvider |
| **Sheets** | Google Sheets API v4 + AuthorizationClient (Play Services Auth `22.0.0`), acceso a archivos mediante `drive.file` |
| **Backup** | WorkManager `2.12.0`, Drive `appDataFolder` (`drive.appdata`), AES-256-GCM + PBKDF2 |
| **Monetización** | Google Play Billing `9.2.1` |
| **Asincronía** | Kotlin Coroutines `1.11.0` |

---

## 🏗️ Arquitectura

Arquitectura **modular multi-módulo** en 3 capas (clean-ish), con inyección de dependencias vía Hilt y patrón repositorio:

```
┌──────────────────────────────────────────────────────────┐
│  :app   → MainActivity, navegación (NavHost + BottomBar), │
│           DI modules, tema, migraciones Room              │
├──────────────────────────────────────────────────────────┤
│  :feature:*  (8 módulos)                                  │
│   dashboard · invoices · incomes · chatbot · voice · ai   │
│   · settings · backup                                     │
├──────────────────────────────────────────────────────────┤
│  :core:domain   → modelos de dominio + interfaces repo    │
│  :core:data     → Room (entidades, DAOs), impl repos      │
│  :core:common   → utilidades (fechas, SafeLog)            │
└──────────────────────────────────────────────────────────┘
```

### Modelos de dominio principales
- **`Invoice`** — factura/gasto (fecha, proveedor, tipo, número de factura, total, base imponible, IVA, IRPF, NIF emisor/receptor, categoría, subcategoría, imagen, OCR).
- **`Income`** — ingreso (concepto, monto, devengado/neto, fuente, categoría, subcategoría, IVA/IRPF).
- **`Product`** — línea de factura (descripción, cantidad, precio unitario, subtotal).
- **`CountryFiscalConfig`** — configuración fiscal por país (IVA, IRPF, formato NIF).

---

## 🤖 Inteligencia Artificial (Gemini)

Con clave propia, FinAI prueba primero `gemini-helium` y dispone de `gemini-3.8-flash` y `gemini-3.5-flash-lite` como respaldo. Cada modelo recibe como máximo una solicitud por operación. El chat y las consultas tienen un límite de 54 segundos. El escaneo conserva los 135 segundos, la resolución alta y los perfiles rápido y detallado. Las lecturas idénticas que coinciden en el tiempo comparten una solicitud. Una relectura posterior es independiente.

FinAI recuerda temporalmente los fallos por clave y modelo durante la sesión. Respeta las esperas indicadas por Google y detiene los reintentos ante credenciales inválidas, bloqueos de seguridad o límites globales conocidos. Si el chat ya mostró texto, se conserva para que el usuario decida si quiere reintentarlo. La disponibilidad y el coste dependen del proyecto de Google. El servicio gestionado usa su propia configuración de modelos y cuotas.

### Configuración
1. Obtén tu propia clave API en **[Google AI Studio](https://aistudio.google.com/apikey)**. La disponibilidad de modelos, cuotas y posibles costes depende de tu cuenta de Google.
2. En la app: **Ajustes → Gemini → Configurar API Key**. La guía explica cómo obtenerla y validarla. El registro manual no requiere IA.
3. La key se valida automáticamente al guardarla y se aplica al instante (sin reiniciar). Se almacena cifrada con EncryptedSharedPreferences.

### Nuevas acciones

Ejemplos: «crea la categoría Forza y la subcategoría Gasolina», «cambia la categoría del último gasto a Forza / Gasolina» o «deshaz la última corrección». El cambio de categoría puede convertirse en una regla para futuros movimientos solo al confirmarlo. Una factura posterior puede vincularse a un pago de Wallet con elección explícita, conservando el UUID y un único gasto.

### Capacidades del asistente
- **Chat conversacional** con memoria (3 turnos gratis, 10 con Premium) y respuestas en streaming.
- **Instrucciones personalizables** — define el tono, la moneda por defecto, el comportamiento, etc.
- **Registro natural** — *"gasté 20€ en café"*, *"cobré 1500€ de nómina"*.
- **Consultas** — *"¿cuánto gasté este mes?"*, *"mi balance de la semana"*, *"¿cuánto gasté en Alimentación / Supermercado?"*. La IA clasifica la consulta y el cálculo se hace localmente, con filtros por comercio, producto, categoría y subcategoría; el resultado financiero se excluye del contexto posterior del modelo.
- **Productos** — permite listar productos por comercio, agrupar variantes como «pan» y solicitar coincidencias exactas cuando la descripción es específica.
- **OCR de documentos** — foto de factura, ticket o nómina desde el chat. Usa una respuesta JSON estructurada, redimensionado hasta 2048 px, JPEG de calidad 88 y resolución multimedia alta. Los campos fiscales opcionales ilegibles se conservan como `null` en lugar de inventarse o convertirse en cero.

> ⚠️ Tus mensajes se envían a la API de Gemini para procesarse. El historial del chat se guarda localmente y se incluye en la copia de seguridad de la app.

---

## ☁️ Google Sheets: exportación y sincronización

Desde **Backup** puedes vincular tu cuenta de Google:

- **Permisos de Google** — FinAI usa `drive.file` para el libro y las fotos y `drive.appdata` para las copias privadas cifradas. OpenID y el correo verificado identifican la cuenta elegida. Tras actualizar desde Google Sign-In, vuelve a conectar la misma cuenta para recuperar tu libro. Al cerrar sesión se borra la selección de cuenta y se conserva el vínculo del libro.
- **Un libro continuo** — seis hojas funcionales: *Facturas Recibidas* (gastos), *Ingresos*, *Productos*, *Impuestos*, *Resumen* y *Análisis personal*. No se crea un archivo por mes. En Resumen, año y mes admiten `0` para todos; las tablas tienen filtros.
- **Sincronizar cambios** — un toque comprueba y actualiza los datos del libro vinculado, incluidos productos, impuestos y borrados pendientes, en una operación conjunta. El botón espera la confirmación de Google y muestra el resultado real. Cada documento se identifica por UUID y los reintentos no duplican filas. La cola visible pertenece a la cuenta y al libro actuales; la sincronización en segundo plano omite documentos sin cambios ya confirmados.
- **Impuestos fieles** — se exportan los componentes disponibles y su relación con documento o producto, incluyendo retenciones. Lo desconocido queda vacío. Bruto y neto solo se muestran cuando se conocen.
- **Resumen remoto** — las fórmulas usan las filas del libro. Los cambios que siguen en el teléfono se muestran como pendientes en la app. Las conversiones ausentes producen totales parciales o no disponibles.
- **Datos personales del libro** — se actualizan solo columnas gestionadas por FinAI. Borrar un documento vacía sus celdas gestionadas y conserva las columnas personales, sin desplazar filas. El contenido en *Análisis personal* queda a cargo del usuario.
- **Migración al esquema 9** — mantiene libro y enlace. Antes de reconstruir, verifica una copia de recuperación privada en el teléfono, con hojas, valores, fórmulas y formatos; no crea otro libro en Drive. Una versión desconocida, superior o una identidad antigua ambigua detiene la operación.
- **Un vínculo duradero** — un libro en la papelera o inaccesible produce un error concreto, sin crear un sustituto. Si se interrumpe la creación inicial, FinAI busca el archivo marcado antes de volver a intentarlo y conserva su enlace antes de escribir datos.
- **Un teléfono escritor** — el libro guarda el identificador de la instalación encargada de sincronizar. Para cambiarlo, restaura primero los datos en el nuevo teléfono y usa la transferencia explícita en Opciones avanzadas. Detén la sincronización del anterior antes de transferir; no es edición concurrente entre dispositivos.
- **Abrir en Sheets** — disponible siempre que exista un libro vinculado, incluso sin exportar durante la sesión actual.

La app no importa las ediciones de Sheets. Para mantener los movimientos sincronizados, edítalos en FinAI; utiliza columnas y hojas personales para anotaciones y análisis propios.

---

## 🔐 Backup y recuperación

FinAI usa un formato portable `.finai` para que una copia sobreviva a la desinstalación y pueda recuperarse en otro dispositivo:

1. **Backup manual gratuito** — configura una contraseña de recuperación y exporta el archivo con el selector de Android a Drive, Descargas, USB u otra ubicación elegida por ti.
2. **Contenido** — conserva facturas, productos, ingresos, categorías fiscales, historial del chat, UUID, referencias a imágenes de Drive, identidad de operaciones de texto/voz y ajustes no sensibles. La exportación manual empieza en **solo datos**; la opción **completa** añade las fotografías locales y descarga las remotas necesarias. Si falta alguna, no se presenta como completa.
3. **Datos excluidos** — no copia la API key de Gemini, credenciales OAuth, estado Premium ni caché de tipos de cambio.
4. **Cifrado** — el contenido se cifra con AES-256-GCM; la clave de datos se protege mediante PBKDF2 y la contraseña elegida por el usuario.
5. **Restauración** — selecciona el archivo, revisa el resumen y confirma. La operación valida y descifra toda la copia antes de reemplazar los datos actuales en una única transacción de Room.
6. **Formato 4** — catálogo, reglas, límites, identidad de pagos y correcciones se incluyen como metadatos opcionales. Se conservan lectores de formatos 1–3. El acceso a notificaciones, las claves API y Premium no se restauran. Wallet queda desactivado tras restaurar.
7. **Premium Drive** — crea una copia automática **solo de datos y referencias, sin fotografías** aproximadamente cada 24 horas cuando hay red y batería suficiente, y conserva las cinco versiones más recientes en el espacio privado `appDataFolder` de Google Drive (scope `drive.appdata`).
7. **Imágenes** — gastos e ingresos se sincronizan por separado. Al abrir una imagen restaurada, se descarga a una caché privada por cuenta (100 MiB). Borrar un movimiento conserva su imagen de Drive salvo consentimiento explícito para ese archivo y cuenta. La restauración nunca solicita borrados remotos. Se siguen leyendo los respaldos antiguos con fotografías.
8. **Nueva instalación** — activa Premium, conecta la misma cuenta Google, elige una copia e introduce la contraseña de recuperación.

> ⚠️ FinAI no guarda la contraseña en Drive y no puede recuperarla. Sin ella no es posible descifrar el backup después de desinstalar la app.

---

## 📱 Pantallas y navegación

**Navegación principal (Bottom Bar):**
| Tab | Descripción |
|---|---|
| 📊 **Dashboard** | Resumen financiero con KPIs y gráfico de 7 días |
| 🧾 **Facturas** | Listado, filtro y edición de facturas/gastos |
| 💵 **Ingresos** | Listado y edición de ingresos |

**Pantallas secundarias:** Chat (con escaneo de documentos y voz integrados) · Ajustes · Premium · Backup · Editar factura/ingreso.

---

## ⚙️ Requisitos

- **Android 8.0 (API 26)+**
- SDK de compilación **37.1** y API objetivo **37**
- Java 17
- Una clave propia de Gemini de Google AI Studio; disponibilidad, cuotas y costes según el proyecto del usuario

### Permisos
- `CAMERA` — fotografiar facturas desde el chat
- `RECORD_AUDIO` — comandos por voz
- `INTERNET` — llamadas a la API de Gemini y a la API de Sheets/Drive
- Acceso opcional a notificaciones de Android — solo avisos compatibles de Google Wallet, tras consentimiento explícito
- `POST_NOTIFICATIONS` — avisos opcionales de límites mensuales, en Android 13 o posterior

Los pagos automáticos se configuran en **Ajustes → Google Pay / Wallet**. El interruptor controla la captura en FinAI; el acceso a notificaciones se concede por separado en Android. Si falta ese permiso, la pantalla lo indica y permite abrir sus ajustes. Apagar el interruptor detiene la captura aunque Android mantenga el permiso concedido.

---

## 🚀 Compilación

El proyecto usa el **Gradle Wrapper** (Java 17 requerido):

```bash
# Debug APK
./gradlew :app:assembleDebug

# Instalar en dispositivo conectado
./gradlew :app:installDebug
# o con adb:
adb install -r app/build/outputs/apk/debug/app-debug.apk

# Release APK
./gradlew :app:assembleRelease

# Android App Bundle (.aab) — para Play Store / distribución
./gradlew :app:bundleDebug      # → app/build/outputs/bundle/debug/app-debug.aab
./gradlew :app:bundleRelease    # → app/build/outputs/bundle/release/app-release.aab

# Lint
./gradlew :app:lintDebug

# Tests unitarios
./gradlew testDebugUnitTest
```

### Release con verificación de compras (billing)

El release compila en modo *fail-closed*: exige las variables de entorno del
backend de verificación (`FINAI_BILLING_BACKEND_URL`,
`FINAI_BILLING_ENTITLEMENT_ISSUER`, `FINAI_BILLING_ENTITLEMENT_KEY_ID`,
`FINAI_BILLING_ENTITLEMENT_PUBLIC_KEY_PEM`). Si faltan, `bundleRelease` falla
con un error claro para evitar publicar un AAB sin verificación.

El flujo recomendado usa el script preparado (lee `scripts/.env`, plantilla en
`scripts/.env.example`):

```bash
cp scripts/.env.example scripts/.env   # rellena los valores reales (URL, issuer, key id, clave pública)
./scripts/build_release.sh             # valida las env vars y compila el AAB
```

> La clave pública se deriva de `finai-entitlement-private-key` (Secret Manager,
> proyecto `finai-501616`) con `openssl pkey -pubout`. Nunca se commitea.

### Validación funcional reciente

La [verificación de las bibliotecas](CORRECCIONES-LINT-BIBLIOTECAS.md) incluye las pruebas unitarias, Android Lint de todos los módulos y el descarte de los auxiliares TLS de Google por R8.

```bash
./gradlew testDebugUnitTest lintDebug :app:assembleDebug
./gradlew :app:minifyReleaseWithR8
./gradlew -PisolatedUiTests=true :app:assembleDebug :app:assembleDebugAndroidTest :feature:ai:assembleDebugAndroidTest
```

La última orden genera los paquetes aislados para las pruebas de interfaz. Las pruebas reales de Sheets y Drive se ejecutan por separado en FinAI Dev, con el libro privado de QA. Consulta el [desglose de resultados](dev-docs/verificacion-lint.json) y los [antecedentes de validación](dev-docs/implementation/finai-reliability-progress.md).

Room utiliza el esquema **21** y la cola remota el esquema **5**.

> El `signingConfigs.release` lee credenciales de variables de entorno (`FINAI_KEYSTORE_FILE`, `FINAI_KEYSTORE_PASSWORD`, `FINAI_KEY_ALIAS`, `FINAI_KEY_PASSWORD`) o de `gradle.properties`; nunca se hardcodean en el repo.
>
> Si usas Android Studio, abre el proyecto y pulsa **Run ▶**. Asegúrate de tener el **Android SDK** configurado (`local.properties` con `sdk.dir`).

---

## 💎 Premium y verificación de compras

El estado Premium se valida contra un backend propio desplegado en **Cloud Run**
(`backend/billing/`), además de Google Play Billing:

- El cliente solicita una compra (`finai_premium`) y envía el *purchase token* al
  backend (`POST /v1/entitlements:verify`), que lo valida contra la API de
  Google Play Android Publisher, reconoce la compra y devuelve un JWT firmado
  con RSA (issuer `finai-billing`, key ID `2026-01`).
- La app verifica ese JWT con la clave pública embebida antes de activar
  Premium (revocaciones persistentes vía `/v1/entitlements:reconcile` con Cloud
  Scheduler y OIDC).
- **Play Integrity** está implementado pero desactivado
  (`FINAI_BILLING_PLAY_INTEGRITY_ENABLED=false`) hasta validar el vínculo
  extremo a extremo con Play Console.
- Los builds de debug conservan el flag local `debugSetPremium` y no exigen el
  backend; los de release fallan si la configuración del backend falta.

---

## 📂 Estructura del proyecto

```
FinAI/
├── app/                      # Aplicación (MainActivity, nav, DI, theme, migraciones)
├── core/
│   ├── domain/               # Modelos + interfaces de repositorio + use cases
│   ├── data/                 # Room: entidades, DAOs, impl de repositorios
│   └── common/               # Utilidades compartidas (fechas, SafeLog)
├── feature/
│   ├── dashboard/            # Pantalla principal
│   ├── invoices/             # Facturas/gastos (lista + edición)
│   ├── incomes/              # Ingresos (lista + edición)
│   ├── chatbot/              # Chat con el asistente (texto, voz y escaneo)
│   ├── voice/                # Reconocimiento de voz
│   ├── ai/                   # Servicio IA (Gemini): prompts, parseo, OCR
│   ├── settings/             # Ajustes, API key (cifrada), Premium/Billing
│   └── backup/               # Backup cifrado manual/Drive, CSV/PDF y Sheets
├── backend/
│   └── billing/              # Cloud Run de verificación de compras + runbook
├── marketing/
│   └── playstore/            # Textos ASO (es-ES/en-US/es-419), checklist, storyboard
├── scripts/
│   ├── build_release.sh      # Compila el AAB con la config de billing (.env)
│   └── .env.example          # Plantilla de variables del backend (no commitear .env)
├── gradle/
│   └── libs.versions.toml    # Catálogo de versiones
└── settings.gradle.kts       # Definición de módulos
```

---

## 🔐 Privacidad

- Los datos financieros se almacenan **localmente** en tu dispositivo (Room/SQLite).
- Los **mensajes al asistente** se envían a la API de Gemini para su procesamiento.
- Las imágenes y PDF elegidos para leer se envían a Gemini; con Premium y Google conectado, el original guardado se sube a Drive.
- La exportación/sincronización con Google Sheets usa el scope limitado `drive.file`: solo permite acceder a archivos creados o expresamente autorizados para FinAI, sin acceso general a todo Drive.
- Los permisos de Google pueden revocarse en cualquier momento desde [myaccount.google.com/permissions](https://myaccount.google.com/permissions). FinAI sigue funcionando con almacenamiento local.
- La API key de Gemini se guarda **cifrada** en el dispositivo (EncryptedSharedPreferences) y no se comparte.
- El backup manual `.finai` está cifrado; Premium puede guardar hasta cinco copias cifradas en el espacio privado de Drive y eliminarlas desde la app.
- Los logs con datos financieros solo se emiten en builds de debug (`SafeLog`).

---

## 📜 Licencia

Proyecto privado. Todos los derechos reservados.

---

**FinAI** · v1.6.0 (build 15) · Hecho con ❤️ en Kotlin + Jetpack Compose
