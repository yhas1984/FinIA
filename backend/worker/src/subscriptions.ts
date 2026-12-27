import type { Deps } from "./deps";
import type { EntitlementDoc, Env, FirebaseUser } from "./env";
import { assertActiveUser, ensureUserProfile } from "./account-state";
import { entitlementsForUid, hasManagedAiAccess, normalizeEntitlement, readEntitlement } from "./entitlements";
import { ApiError } from "./errors";
import { requireFirebaseUser, requireSession } from "./auth";
import { checkRateLimit } from "./rate-limit";
import {
  decodePlayIntegrity,
  GoogleApiError,
  playAcknowledgeProduct,
  playAcknowledgeSubscription,
  playGetProduct,
  playGetSubscription,
  type PlaySubscriptionV2,
} from "./google";
import {
  buildQuotaDoc,
  ensureQuota,
  quotaPath,
  quotaPayload,
  readQuota,
} from "./quota-store";
import {
  computePeriod,
  isAnnualPlan,
  limitesPayload,
  periodForEntitlement,
  quotaContext,
  quotaHeaders,
  quotaView,
  type PeriodInfo,
} from "./quota";
import { createSessionToken } from "./session";
import {
  activeDevices,
  assertSessionDevice,
  mergeDevices,
  requireDeviceHash,
  requiresDeviceRecovery,
  touchDeviceUsage,
} from "./devices";
import {
  PURCHASE_TOKEN_RE,
  isPlainObject,
  isoSeconds,
  jsonResponse,
  parseJsonBody,
  readLimitedText,
  sha256Base64Url,
} from "./util";

function allowedPackages(env: Env): string[] {
  return [env.PLAY_PACKAGE_NAME, env.PLAY_PACKAGE_NAME_DEV].filter(Boolean) as string[];
}

function configuredSubscriptionIds(env: Env): string[] {
  return env.PLAY_SUBSCRIPTION_IDS.split(",")
    .map((value) => value.trim())
    .filter(Boolean);
}

interface ParsedVerifyBody {
  purchase_token: string;
  package_name?: string;
  product_type: "subs" | "inapp";
  product_id?: string;
  base_plan_id?: string;
  play_integrity_token?: string;
}

function parseVerifyBody(raw: string): ParsedVerifyBody {
  const body = parseJsonBody(raw);
  if (!isPlainObject(body)) {
    throw new ApiError(400, "ENTRADA_INVALIDA", "El cuerpo debe ser un objeto JSON.");
  }
  const purchaseToken = body.purchase_token;
  if (typeof purchaseToken !== "string" || !PURCHASE_TOKEN_RE.test(purchaseToken)) {
    throw new ApiError(400, "ENTRADA_INVALIDA", "purchase_token ausente o con formato inválido.");
  }
  const productType = body.product_type ?? "subs";
  if (productType !== "subs" && productType !== "inapp") {
    throw new ApiError(400, "ENTRADA_INVALIDA", "product_type debe ser 'subs' o 'inapp'.");
  }
  return {
    purchase_token: purchaseToken,
    package_name: typeof body.package_name === "string" ? body.package_name : undefined,
    product_type: productType,
    product_id: typeof body.product_id === "string" ? body.product_id : undefined,
    base_plan_id: typeof body.base_plan_id === "string" ? body.base_plan_id : undefined,
    play_integrity_token:
      typeof body.play_integrity_token === "string" ? body.play_integrity_token : undefined,
  };
}

function playStateToEstado(state: string | undefined, expiryMs: number, nowMs: number): string {
  if (state === "SUBSCRIPTION_STATE_ACTIVE") return "ACTIVA";
  if (state === "SUBSCRIPTION_STATE_IN_GRACE_PERIOD") return "EN_GRACIA";
  if (state === "SUBSCRIPTION_STATE_CANCELED" && nowMs < expiryMs) return "CANCELADA_CON_ACCESO";
  throw new ApiError(403, "SIN_SUSCRIPCION", "La suscripción no está activa.");
}

async function checkPlayIntegrity(
  env: Env,
  deps: Deps,
  packageName: string,
  token: string | undefined,
): Promise<void> {
  if (env.REQUIRE_PLAY_INTEGRITY !== "true") return;
  if (!token) throw new ApiError(403, "INTEGRIDAD_FALLIDA", "Falta el token de Play Integrity.");
  let payload;
  try {
    payload = await decodePlayIntegrity(env, deps.fetch, packageName, token);
  } catch (error) {
    if (error instanceof GoogleApiError) {
      throw new ApiError(403, "INTEGRIDAD_FALLIDA", "Play Integrity rechazó la petición.");
    }
    throw error;
  }
  const timestamp = Number(payload.requestDetails?.timestampMillis ?? 0);
  const fresh = timestamp > 0 && Math.abs(deps.now() - timestamp) <= 5 * 60 * 1000;
  const valid =
    payload.requestDetails?.requestPackageName === packageName &&
    payload.appIntegrity?.appRecognitionVerdict === "PLAY_RECOGNIZED" &&
    payload.deviceIntegrity?.deviceRecognitionVerdict?.includes("MEETS_DEVICE_INTEGRITY") === true &&
    payload.accountDetails?.appLicensingVerdict === "LICENSED" &&
    fresh;
  if (!valid) throw new ApiError(403, "INTEGRIDAD_FALLIDA", "Verificación de integridad no superada.");
}

async function acknowledgeSubscriptionIfNeeded(
  env: Env,
  deps: Deps,
  packageName: string,
  productId: string,
  purchaseToken: string,
  play: PlaySubscriptionV2,
): Promise<void> {
  if (play.acknowledgementState !== "ACKNOWLEDGEMENT_STATE_PENDING") return;
  try {
    await playAcknowledgeSubscription(env, deps.fetch, packageName, productId, purchaseToken);
  } catch (error) {
    if (error instanceof GoogleApiError && (error.status === 400 || error.status === 409)) return;
    throw new ApiError(502, "ERROR_INTERNO", "Google Play no confirmó el reconocimiento de la compra.");
  }
}

async function acknowledgeProductIfNeeded(
  env: Env,
  deps: Deps,
  packageName: string,
  productId: string,
  purchaseToken: string,
  acknowledgementState: number | undefined,
): Promise<void> {
  if (acknowledgementState !== 0) return;
  try {
    await playAcknowledgeProduct(env, deps.fetch, packageName, productId, purchaseToken);
  } catch (error) {
    if (error instanceof GoogleApiError && (error.status === 400 || error.status === 409)) return;
    throw new ApiError(502, "ERROR_INTERNO", "Google Play no confirmó el reconocimiento de la compra.");
  }
}

// A restored purchase is no longer an anonymous record awaiting removal.
function linkedFields(raw: Record<string, unknown> | null) {
  const fields = { ...raw };
  delete fields.retener_hasta_ms;
  return fields;
}

function ensureEntitlementOwner(ent: EntitlementDoc | null, uid: string): void {
  if (ent && ent.uid && ent.uid !== uid) {
    throw new ApiError(403, "SIN_SUSCRIPCION", "La compra ya está vinculada a otra cuenta.");
  }
}

function subscriptionPayload(ent: EntitlementDoc, quota: Awaited<ReturnType<typeof ensureQuota>>) {
  const view = quotaView(quota.escaneos_usados, quota.consultas_usadas);
  return {
    suscripcion: {
      product_id: ent.product_id,
      base_plan_id: ent.base_plan_id,
      estado: ent.estado,
      subscription_state_play: ent.subscription_state_play,
      auto_renovacion: ent.auto_renovacion,
      fin_periodo_play: ent.fin_periodo_ms > 0 ? isoSeconds(ent.fin_periodo_ms) : null,
    },
    periodo: quota.periodo,
    fecha_reinicio: isoSeconds(quota.reinicia_en_ms),
    cuota_restante: { escaneos: view.escaneosRestantes, consultas: view.consultasRestantes },
    cuota_usada: { escaneos: quota.escaneos_usados, consultas: quota.consultas_usadas },
    limites: limitesPayload(),
    aviso_80_por_ciento: view.aviso80,
  };
}

export async function verifySubscription(
  request: Request,
  env: Env,
  deps: Deps,
): Promise<Response> {
  const user = await requireFirebaseUser(request, env, deps);
  checkRateLimit(user.uid, env, deps.now());
  const body = parseVerifyBody(await readLimitedText(request, 8 * 1024));
  await ensureUserProfile(deps.firestore, user, deps.now());
  // La cabecera es obligatoria: sin ella no se emite sesión, ni siquiera legacy.
  const deviceHash = await requireDeviceHash(request);
  // Sustituir a otro móvil con los 3 slots ocupados exige confirmación explícita. Un token
  // caducado en un móvil expulsado llamaba a /verify y lo reañadía sin avisar.
  const wantsRecovery = new URL(request.url).searchParams.get("recover") === "true";

  if ((body.product_type ?? "subs") === "inapp") {
    return verifyInApp(env, deps, user, body);
  }

  const packageName = body.package_name ?? env.PLAY_PACKAGE_NAME;
  if (!allowedPackages(env).includes(packageName)) {
    throw new ApiError(400, "ENTRADA_INVALIDA", "package_name no permitido.");
  }
  const productId = body.product_id;
  if (!productId || !configuredSubscriptionIds(env).includes(productId)) {
    throw new ApiError(400, "ENTRADA_INVALIDA", "product_id de suscripción no permitido.");
  }

  await checkPlayIntegrity(env, deps, packageName, body.play_integrity_token);

  let play: PlaySubscriptionV2;
  try {
    play = await playGetSubscription(env, deps.fetch, packageName, body.purchase_token);
  } catch (error) {
    if (error instanceof GoogleApiError) {
      if (error.status === 400 || error.status === 404) {
        throw new ApiError(403, "SIN_SUSCRIPCION", "Google Play no reconoce esta suscripción.");
      }
      throw new ApiError(502, "ERROR_INTERNO", "Google Play no respondió al verificar la suscripción.");
    }
    throw error;
  }

  const lineItem = play.lineItems?.[0];
  if (!lineItem || lineItem.productId !== productId || !lineItem.expiryTime) {
    throw new ApiError(403, "SIN_SUSCRIPCION", "La compra no contiene la suscripción esperada.");
  }
  const nowMs = deps.now();
  const expiryMs = Date.parse(lineItem.expiryTime);
  if (!Number.isFinite(expiryMs)) {
    throw new ApiError(502, "ERROR_INTERNO", "Google Play devolvió una fecha de fin inválida.");
  }
  const estado = playStateToEstado(play.subscriptionState, expiryMs, nowMs);
  await acknowledgeSubscriptionIfNeeded(env, deps, packageName, productId, body.purchase_token, play);

  const startMs = play.startTime ? Date.parse(play.startTime) : nowMs;
  const safeStartMs = Number.isFinite(startMs) ? startMs : nowMs;
  const basePlanId = lineItem.offerDetails?.basePlanId ?? body.base_plan_id ?? null;
  const allowedBasePlans = (env.PLAY_BASE_PLAN_IDS ?? "mensual,anual")
    .split(",")
    .map((value) => value.trim())
    .filter(Boolean);
  if (!basePlanId || !allowedBasePlans.includes(basePlanId)) {
    throw new ApiError(400, "ENTRADA_INVALIDA", "base_plan_id no permitido.");
  }
  const annual = isAnnualPlan(basePlanId, safeStartMs, expiryMs);
  const testPurchase = play.testPurchase != null;
  const period: PeriodInfo = computePeriod(safeStartMs, expiryMs, nowMs, annual, testPurchase);
  const tokenHash = await sha256Base64Url(body.purchase_token);
  const linkedHash = play.linkedPurchaseToken ? await sha256Base64Url(play.linkedPurchaseToken) : null;
  const nowIso = isoSeconds(nowMs);
  const existing = await readEntitlement(deps.firestore, tokenHash);
  ensureEntitlementOwner(existing, user.uid);
  if (requiresDeviceRecovery(existing, deviceHash, nowMs) && !wantsRecovery) {
    throw new ApiError(
      403,
      "DISPOSITIVO_NO_VINCULADO",
      "Este móvil no está vinculado. Confirma la sustitución para recuperar el slot.",
    );
  }

  const quota = await deps.firestore.runTransaction(async (tx) => {
    await assertActiveUser(tx, user.uid);
    const currentRaw = await tx.get(`entitlements/${tokenHash}`);
    const currentEnt = normalizeEntitlement(currentRaw);
    ensureEntitlementOwner(currentEnt, user.uid);
    // Revalidación dentro de la transacción: el entitlement pudo cambiar desde la lectura.
    if (requiresDeviceRecovery(currentEnt, deviceHash, nowMs) && !wantsRecovery) {
      throw new ApiError(
        403,
        "DISPOSITIVO_NO_VINCULADO",
        "Este móvil no está vinculado. Confirma la sustitución para recuperar el slot.",
      );
    }
    if (currentEnt?.estado === "REVOCADA") {
      throw new ApiError(403, "SIN_SUSCRIPCION", "Esta compra fue revocada y no se puede reactivar.");
    }
    if (currentEnt?.estado === "REEMPLAZADA") {
      throw new ApiError(403, "SIN_SUSCRIPCION", "Esta compra fue reemplazada por otra.");
    }

    let inheritedEscaneos = 0;
    let inheritedConsultas = 0;
    const currentQuota = await tx.get(quotaPath(tokenHash, period.periodo));
    if (currentQuota) {
      inheritedEscaneos = Number(currentQuota.escaneos_usados ?? 0);
      inheritedConsultas = Number(currentQuota.consultas_usadas ?? 0);
    }

    if (linkedHash) {
      const oldData = await tx.get(`entitlements/${linkedHash}`);
      const oldEnt = normalizeEntitlement(oldData);
      if (oldData && oldEnt) {
        if (oldEnt.uid && oldEnt.uid !== user.uid) {
          throw new ApiError(
            403,
            "SIN_SUSCRIPCION",
            "La compra anterior pertenece a otra cuenta y no se puede migrar.",
          );
        }
        if (
          oldEnt.estado === "REEMPLAZADA" &&
          oldEnt.reemplazada_por_token_hash !== tokenHash
        ) {
          throw new ApiError(403, "SIN_SUSCRIPCION", "La compra anterior ya fue reemplazada.");
        }
        const oldPeriod = periodForEntitlement(oldEnt, nowMs);
        if (oldPeriod.periodo === period.periodo) {
          const oldQuota = await tx.get(quotaPath(linkedHash, oldPeriod.periodo));
          if (oldQuota) {
            inheritedEscaneos = Math.max(inheritedEscaneos, Number(oldQuota.escaneos_usados ?? 0));
            inheritedConsultas = Math.max(inheritedConsultas, Number(oldQuota.consultas_usadas ?? 0));
          }
        }
        tx.set(`entitlements/${linkedHash}`, {
          ...oldData,
          estado: "REEMPLAZADA",
          reemplazada_por_token_hash: tokenHash,
          updated_at: nowIso,
        });
      }
    }

    const ent: EntitlementDoc = {
      token_hash: tokenHash,
      tokenHash,
      uid: user.uid,
      tipo: "subscription",
      product_id: productId,
      base_plan_id: basePlanId,
      estado,
      subscription_state_play: play.subscriptionState ?? null,
      auto_renovacion: lineItem.autoRenewingPlan?.autoRenewEnabled === true,
      inicio_ciclo_ms: safeStartMs,
      fin_periodo_ms: expiryMs,
      periodo: period.periodo,
      fecha_reinicio_ms: period.reiniciaMs,
      ai_incluida: true,
      compra_prueba: testPurchase,
      linked_from_token_hash: linkedHash,
      dispositivos: mergeDevices(currentEnt, deviceHash, nowMs),
      created_at: currentEnt?.created_at || nowIso,
      updated_at: nowIso,
    };
    tx.set(`entitlements/${tokenHash}`, { ...linkedFields(currentRaw), ...ent });

    const freshQuota = buildQuotaDoc(ent, tokenHash, period, {
      escaneos: inheritedEscaneos,
      consultas: inheritedConsultas,
    });
    tx.set(quotaPath(tokenHash, period.periodo), freshQuota as unknown as Record<string, unknown>);
    return freshQuota;
  });

  const session = await createSessionToken(
    env,
    {
      uid: user.uid,
      tokenHash,
      pkg: packageName,
      dev: deviceHash,
    },
    nowMs,
  );
  return jsonResponse(
    {
      ok: true,
      session_token: session.token,
      expira_en: isoSeconds(session.expMs),
      ...subscriptionPayload(
        {
          token_hash: tokenHash,
          uid: user.uid,
          tipo: "subscription",
          product_id: productId,
          base_plan_id: basePlanId,
          estado,
          subscription_state_play: play.subscriptionState ?? null,
          auto_renovacion: lineItem.autoRenewingPlan?.autoRenewEnabled === true,
          inicio_ciclo_ms: safeStartMs,
          fin_periodo_ms: expiryMs,
          periodo: period.periodo,
          fecha_reinicio_ms: period.reiniciaMs,
          ai_incluida: true,
          created_at: nowIso,
          updated_at: nowIso,
        },
        quota,
      ),
    },
    200,
    quotaHeaders(quota),
  );
}

async function verifyInApp(
  env: Env,
  deps: Deps,
  user: FirebaseUser,
  body: ParsedVerifyBody,
): Promise<Response> {
  const packageName = body.package_name ?? env.PLAY_PACKAGE_NAME;
  if (!allowedPackages(env).includes(packageName)) {
    throw new ApiError(400, "ENTRADA_INVALIDA", "package_name no permitido.");
  }
  if (!body.product_id || body.product_id !== env.PLAY_LEGACY_INAPP_ID) {
    throw new ApiError(400, "ENTRADA_INVALIDA", "product_id de pago único no permitido.");
  }
  const productId = body.product_id;

  await checkPlayIntegrity(env, deps, packageName, body.play_integrity_token);

  let purchase;
  try {
    purchase = await playGetProduct(env, deps.fetch, packageName, productId, body.purchase_token);
  } catch (error) {
    if (error instanceof GoogleApiError) {
      if (error.status === 400 || error.status === 404) {
        throw new ApiError(403, "SIN_SUSCRIPCION", "Google Play no reconoce esta compra.");
      }
      throw new ApiError(502, "ERROR_INTERNO", "Google Play no respondió al verificar la compra.");
    }
    throw error;
  }

  if (purchase.purchaseState !== 0) {
    throw new ApiError(403, "SIN_SUSCRIPCION", "La compra no está activa.");
  }
  await acknowledgeProductIfNeeded(
    env,
    deps,
    packageName,
    productId,
    body.purchase_token,
    purchase.acknowledgementState,
  );

  const tokenHash = await sha256Base64Url(body.purchase_token);
  const nowIso = isoSeconds(deps.now());
  const existing = await readEntitlement(deps.firestore, tokenHash);
  ensureEntitlementOwner(existing, user.uid);
  if (existing?.estado === "REVOCADA") {
    throw new ApiError(403, "SIN_SUSCRIPCION", "Esta compra fue revocada y no se puede reactivar.");
  }
  await deps.firestore.runTransaction(async (tx) => {
    await assertActiveUser(tx, user.uid);
    const currentRaw = await tx.get(`entitlements/${tokenHash}`);
    const currentEnt = normalizeEntitlement(currentRaw);
    ensureEntitlementOwner(currentEnt, user.uid);
    if (currentEnt?.estado === "REVOCADA") {
      throw new ApiError(403, "SIN_SUSCRIPCION", "Esta compra fue revocada y no se puede reactivar.");
    }
    const ent = {
      ...linkedFields(currentRaw),
      token_hash: tokenHash,
      // Legacy camelCase fields consumed by backend/billing (Cloud Run).
      tokenHash,
      packageName,
      productId,
      orderId:
        purchase.orderId ??
        (typeof currentRaw?.orderId === "string" ? currentRaw.orderId : null),
      status: "active",
      updatedAt: deps.now(),
      installId:
        typeof currentRaw?.installId === "string" ? currentRaw.installId : null,
      uid: user.uid,
      tipo: "one_time",
      product_id: productId,
      base_plan_id: null,
      estado: "ACTIVA",
      subscription_state_play: null,
      auto_renovacion: false,
      inicio_ciclo_ms: Number(purchase.purchaseTimeMillis ?? deps.now()),
      fin_periodo_ms: 0,
      periodo: null,
      fecha_reinicio_ms: null,
      ai_incluida: false,
      created_at: currentEnt?.created_at || nowIso,
      updated_at: nowIso,
    };
    tx.set(`entitlements/${tokenHash}`, ent);
  });

  return jsonResponse({
    ok: true,
    tipo: "one_time",
    product_id: productId,
    estado: "ACTIVA",
    vinculado_uid: user.uid,
  });
}

/**
 * Renueva el token de sesión (24 h) con el Firebase ID token y una suscripción
 * vinculada a la cuenta. Es la vía de recuperación de un móvil sin la compra local
 * de Play: no depende del `purchase_token`, solo de la titularidad en Firestore.
 */
export async function renewSession(
  request: Request,
  env: Env,
  deps: Deps,
): Promise<Response> {
  const user = await requireFirebaseUser(request, env, deps);
  checkRateLimit(user.uid, env, deps.now());
  await ensureUserProfile(deps.firestore, user, deps.now());

  const packageName = request.headers.get("x-app-package") ?? env.PLAY_PACKAGE_NAME;
  if (!allowedPackages(env).includes(packageName)) {
    throw new ApiError(400, "ENTRADA_INVALIDA", "X-App-Package no permitido.");
  }

  // La ruta de recuperación ocupa un slot igual que /verify; la cabecera es obligatoria.
  const deviceHash = await requireDeviceHash(request);
  // Renovar no puede sustituir a otro móvil. Solo la recuperación confirmada en la app
  // («Recuperar este móvil») envía recover=true.
  const wantsRecovery = new URL(request.url).searchParams.get("recover") === "true";

  const nowMs = deps.now();
  const active = (await entitlementsForUid(deps.firestore, user.uid))
    .map((row) => normalizeEntitlement(row.data))
    .filter((ent): ent is EntitlementDoc => Boolean(ent))
    .filter((ent) => ent.tipo === "subscription" && hasManagedAiAccess(ent, nowMs))
    .sort((a, b) => b.fin_periodo_ms - a.fin_periodo_ms)[0];
  if (!active) {
    throw new ApiError(403, "SIN_SUSCRIPCION", "No hay una suscripción activa vinculada a esta cuenta.");
  }

  const tokenHash = active.token_hash;
  await deps.firestore.runTransaction(async (tx) => {
    await assertActiveUser(tx, user.uid);
    const path = `entitlements/${tokenHash}`;
    const raw = await tx.get(path);
    const current = normalizeEntitlement(raw);
    if (!current || current.uid !== user.uid || !hasManagedAiAccess(current, nowMs)) {
      throw new ApiError(
        403,
        "SIN_SUSCRIPCION",
        "No hay una suscripción activa vinculada a esta cuenta.",
      );
    }
    if (requiresDeviceRecovery(current, deviceHash, nowMs) && !wantsRecovery) {
      throw new ApiError(
        403,
        "DISPOSITIVO_NO_VINCULADO",
        "Este móvil no está vinculado. Confirma la sustitución para recuperar el slot.",
      );
    }
    // Con slot libre entra sin más; con los 3 ocupados, solo tras recover=true.
    tx.set(path, {
      ...(raw ?? {}),
      dispositivos: mergeDevices(current, deviceHash, nowMs),
      updated_at: isoSeconds(nowMs),
    });
  });

  const session = await createSessionToken(
    env,
    {
      uid: user.uid,
      tokenHash: active.token_hash,
      pkg: packageName,
      dev: deviceHash,
    },
    nowMs,
  );
  const period = periodForEntitlement(active, nowMs);
  const quota = await ensureQuota(deps.firestore, active, active.token_hash, period);
  return jsonResponse(
    {
      ok: true,
      session_token: session.token,
      expira_en: isoSeconds(session.expMs),
      ...subscriptionPayload(active, quota),
    },
    200,
    quotaHeaders(quota),
  );
}

/**
 * Comprueba si este móvil sigue entre los 3 slots, sin emitir token ni modificar la lista.
 * La app lo llama cuando el token local ha caducado: si el móvil fue expulsado, debe recibir
 * el flujo de recuperación explícito y no reañadirse en silencio con /verify o /session.
 * No toca `visto_en_ms`: comprobar no es usar.
 */
export async function checkDeviceSlot(
  request: Request,
  env: Env,
  deps: Deps,
): Promise<Response> {
  const user = await requireFirebaseUser(request, env, deps);
  checkRateLimit(user.uid, env, deps.now());

  const packageName = request.headers.get("x-app-package") ?? env.PLAY_PACKAGE_NAME;
  if (!allowedPackages(env).includes(packageName)) {
    throw new ApiError(400, "ENTRADA_INVALIDA", "X-App-Package no permitido.");
  }
  const deviceHash = await requireDeviceHash(request);
  const nowMs = deps.now();

  const active = (await entitlementsForUid(deps.firestore, user.uid))
    .map((row) => normalizeEntitlement(row.data))
    .filter((ent): ent is EntitlementDoc => Boolean(ent))
    .filter((ent) => ent.tipo === "subscription" && hasManagedAiAccess(ent, nowMs))
    .sort((a, b) => b.fin_periodo_ms - a.fin_periodo_ms)[0];
  if (!active) {
    throw new ApiError(403, "SIN_SUSCRIPCION", "No hay una suscripción activa vinculada a esta cuenta.");
  }
  if (!activeDevices(active, nowMs).some((item) => item.id_hash === deviceHash)) {
    throw new ApiError(
      403,
      "DISPOSITIVO_NO_VINCULADO",
      "Este móvil ya no está entre los 3 vinculados a la suscripción.",
    );
  }
  return jsonResponse({ ok: true, vinculado: true });
}

export async function subscriptionStatus(
  request: Request,
  env: Env,
  deps: Deps,
): Promise<Response> {
  const session = await requireSession(request, env, deps);
  let ent = await readEntitlement(deps.firestore, session.th);
  if (!ent || ent.uid !== session.sub) {
    throw new ApiError(403, "SIN_SUSCRIPCION", "No hay una suscripción vinculada a esta sesión.");
  }
  await assertActiveUser(deps.firestore, session.sub);
  const nowMs = deps.now();
  await assertSessionDevice(request, session, ent, nowMs);
  // Usar /status también mantiene vivo el slot frente a la LRU, con una escritura por hora.
  if (session.dev) {
    ent = await touchDeviceUsage(deps, ent, session.dev, nowMs);
  }

  const url = new URL(request.url);
  const wantsRefresh = url.searchParams.get("refrescar") === "true";
  const purchaseToken = request.headers.get("x-purchase-token");
  if (wantsRefresh && purchaseToken) {
    if (!PURCHASE_TOKEN_RE.test(purchaseToken)) {
      throw new ApiError(400, "ENTRADA_INVALIDA", "X-Purchase-Token inválido.");
    }
    if ((await sha256Base64Url(purchaseToken)) !== session.th) {
      throw new ApiError(403, "SIN_SUSCRIPCION", "El token de compra no pertenece a esta sesión.");
    }
    const packageName = session.pkg;
    let play: PlaySubscriptionV2;
    try {
      play = await playGetSubscription(env, deps.fetch, packageName, purchaseToken);
    } catch (error) {
      if (error instanceof GoogleApiError) {
        throw new ApiError(403, "SIN_SUSCRIPCION", "Google Play ya no reconoce la suscripción.");
      }
      throw error;
    }
    const lineItem = play.lineItems?.[0];
    if (!lineItem?.expiryTime) {
      throw new ApiError(403, "SIN_SUSCRIPCION", "La suscripción no está activa.");
    }
    const expiryMs = Date.parse(lineItem.expiryTime);
    if (!Number.isFinite(expiryMs)) {
      throw new ApiError(502, "ERROR_INTERNO", "Google Play devolvió una fecha de fin inválida.");
    }
    const estado = playStateToEstado(play.subscriptionState, expiryMs, nowMs);
    const startMs = play.startTime ? Date.parse(play.startTime) : ent.inicio_ciclo_ms;
    const safeStart = Number.isFinite(startMs) ? startMs : nowMs;
    const period = computePeriod(
      safeStart,
      expiryMs,
      nowMs,
      isAnnualPlan(lineItem.offerDetails?.basePlanId ?? ent.base_plan_id, safeStart, expiryMs),
      play.testPurchase != null,
    );
    const nowIso = isoSeconds(nowMs);
    ent = await deps.firestore.runTransaction(async (tx) => {
      await assertActiveUser(tx, session.sub);
      const currentRaw = await tx.get(`entitlements/${session.th}`);
      const currentEnt = normalizeEntitlement(currentRaw);
      if (!currentRaw || !currentEnt || currentEnt.uid !== session.sub ||
          currentEnt.estado === "REVOCADA" || currentEnt.estado === "REEMPLAZADA") {
        throw new ApiError(403, "SIN_SUSCRIPCION", "No hay una suscripción vinculada a esta sesión.");
      }
      const updated: EntitlementDoc = {
        ...currentEnt,
        compra_prueba: play.testPurchase != null,
        estado,
        subscription_state_play: play.subscriptionState ?? null,
        auto_renovacion: lineItem.autoRenewingPlan?.autoRenewEnabled === true,
        inicio_ciclo_ms: safeStart,
        fin_periodo_ms: expiryMs,
        periodo: period.periodo,
        fecha_reinicio_ms: period.reiniciaMs,
        updated_at: nowIso,
      };
      tx.set(`entitlements/${session.th}`, { ...currentRaw, ...updated });
      const quota = await tx.get(quotaPath(session.th, period.periodo));
      if (!quota) {
        tx.set(
          quotaPath(session.th, period.periodo),
          buildQuotaDoc(updated, session.th, period) as unknown as Record<string, unknown>,
        );
      }
      return updated;
    });
  }

  const period = periodForEntitlement(ent, nowMs);
  const existingQuota = await readQuota(deps.firestore, session.th, period.periodo);
  if (!hasManagedAiAccess(ent, nowMs)) {
    const context = existingQuota
      ? quotaContext(period, existingQuota.escaneos_usados, existingQuota.consultas_usadas)
      : undefined;
    throw new ApiError(403, "SIN_SUSCRIPCION", "La suscripción no está activa.", { context });
  }
  const quota = await ensureQuota(deps.firestore, ent, session.th, period);
  return jsonResponse(
    {
      ok: true,
      estado: ent.estado,
      suscripcion: {
        product_id: ent.product_id,
        base_plan_id: ent.base_plan_id,
        estado: ent.estado,
        auto_renovacion: ent.auto_renovacion,
        fin_periodo_play: ent.fin_periodo_ms > 0 ? isoSeconds(ent.fin_periodo_ms) : null,
      },
      periodo: quota.periodo,
      ...quotaPayload(quota),
      limites: limitesPayload(),
      fallback: { modo_manual_disponible: true, byok_disponible: true },
    },
    200,
    quotaHeaders(quota),
  );
}
