import { beforeAll, beforeEach, describe, expect, it } from "vitest";
import { handleRequest } from "../src/index";
import { resetFirebaseCaches } from "../src/firebase";
import { resetGoogleCaches } from "../src/google";
import { resetSessionKeyCache } from "../src/session";
import { resetRateLimiter } from "../src/rate-limit";
import { createSessionToken } from "../src/session";
import { sha256Base64Url, sha256Hex } from "../src/util";
import type { Deps } from "../src/deps";
import type { Env } from "../src/env";
import {
  jsonBody,
  makeDeps,
  makeEnv,
  makeKeys,
  MemoryFirestore,
  MockFetch,
  NOW,
  PERIOD_END,
  productPurchase,
  request,
  signFirebaseToken,
  subscriptionPlay,
  uuid,
  type TestKeys,
} from "./helpers";

let keys: TestKeys;
const PURCHASE = "purchase_token_abcdefghijklmnop123456";
const UID = "uid-sub";

beforeAll(async () => {
  keys = await makeKeys();
});

describe("subscription verification and status", () => {
  let env: Env;
  let db: MemoryFirestore;
  let mock: MockFetch;
  let deps: Deps;
  let firebaseToken: string;

  beforeEach(async () => {
    resetFirebaseCaches();
    resetGoogleCaches();
    resetSessionKeyCache();
    resetRateLimiter();
    env = makeEnv({ GOOGLE_SERVICE_ACCOUNT_JSON: keys.serviceAccountJson });
    db = new MemoryFirestore();
    mock = new MockFetch({ keys, env, now: () => NOW });
    deps = makeDeps(env, db, mock);
    firebaseToken = await signFirebaseToken(env, keys, { uid: UID });
  });

  function verify(
    body: Record<string, unknown>,
    headers: Record<string, string> = { "x-device-instance-id": "device-0001" },
    path = "/v2/subscriptions/verify",
  ) {
    return handleRequest(
      request(path, {
        method: "POST",
        token: firebaseToken,
        headers,
        ...jsonBody(body),
      }),
      env,
      deps,
    );
  }

  async function subscribe(): Promise<{ session: string; body: Record<string, unknown> }> {
    mock.playSubscription = subscriptionPlay();
    const response = await verify({
      package_name: "com.gastos.ingresos",
      product_type: "subs",
      product_id: "finai_ai_150",
      base_plan_id: "mensual",
      purchase_token: PURCHASE,
    });
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    return { session: String(body.session_token), body };
  }

  it("verifies an active subscription and stores a linked entitlement", async () => {
    mock.playSubscription = subscriptionPlay();
    const response = await verify({
      package_name: "com.gastos.ingresos",
      product_type: "subs",
      product_id: "finai_ai_150",
      base_plan_id: "mensual",
      purchase_token: PURCHASE,
    });
    expect(response.status).toBe(200);
    expect(response.headers.get("x-finai-periodo")).toBe("2026-12-08_2027-01-08");
    expect(response.headers.get("x-finai-escaneos-restantes")).toBe("150");
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.ok).toBe(true);
    expect(body.session_token).toBeTruthy();
    expect(body.periodo).toBe("2026-12-08_2027-01-08");
    expect((body.cuota_restante as Record<string, number>).escaneos).toBe(150);
    const subscription = body.suscripcion as Record<string, unknown>;
    expect(subscription.estado).toBe("ACTIVA");
    expect(subscription.product_id).toBe("finai_ai_150");

    const hash = await sha256Base64Url(PURCHASE);
    const ent = db.docs.get(`entitlements/${hash}`);
    expect(ent?.uid).toBe(UID);
    expect(ent?.tipo).toBe("subscription");
    expect(ent?.ai_incluida).toBe(true);
  });

  it.each(["verify", "status"])("isolates accelerated Play test renewals via %s", async (route) => {
    const testPeriod = (minutes: number) => subscriptionPlay({
      testPurchase: {},
      startTime: new Date(NOW - 60_000).toISOString(),
      lineItems: [{
        productId: "finai_ai_150",
        expiryTime: new Date(NOW + minutes * 60_000).toISOString(),
        offerDetails: { basePlanId: "mensual" },
      }],
    });
    const body = { product_type: "subs", product_id: "finai_ai_150", purchase_token: PURCHASE };
    mock.playSubscription = testPeriod(4);
    const first = await verify(body);
    expect(first.status).toBe(200);
    const session = String((await first.json() as { session_token: string }).session_token);
    const initialPeriod = first.headers.get("x-finai-periodo");
    const path = `ai_quotas/${await sha256Base64Url(PURCHASE)}_${initialPeriod}`;
    db.docs.set(path, { ...db.docs.get(path), consultas_usadas: 1, escaneos_usados: 3 });
    const status = (refresh: boolean) => handleRequest(
      request("/v2/subscriptions/status" + (refresh ? "?refrescar=true" : ""), {
        token: session,
        headers: { "x-device-instance-id": "device-0001", "x-purchase-token": PURCHASE },
      }), env, deps,
    );
    const same = await status(true);
    expect(same.headers.get("x-finai-consultas-restantes")).toBe("149");
    expect(same.headers.get("x-finai-escaneos-restantes")).toBe("147");
    mock.playSubscription = testPeriod(9);
    const renewed = route === "verify" ? await verify(body) : await status(true);
    expect(renewed.status).toBe(200);
    const newPeriod = renewed.headers.get("x-finai-periodo");
    expect(newPeriod).not.toBe(initialPeriod);
    expect(newPeriod).toBe(`test_${NOW + 9 * 60_000}`);
    expect(renewed.headers.get("x-finai-consultas-restantes")).toBe("150");
    expect(renewed.headers.get("x-finai-escaneos-restantes")).toBe("150");
    expect(renewed.headers.get("x-finai-fecha-reinicio")).toBe("2026-12-08T12:09:00Z");
    expect((await status(false)).headers.get("x-finai-periodo")).toBe(newPeriod);
    expect(db.docs.get(path)?.consultas_usadas).toBe(1);
    expect((await verify(body)).headers.get("x-finai-periodo")).toBe(newPeriod);
  });

  it("keeps the normal period even when the caller claims a test purchase with a short expiry", async () => {
    mock.playSubscription = subscriptionPlay({
      lineItems: [{
        productId: "finai_ai_150",
        expiryTime: new Date(NOW + 5 * 60_000).toISOString(),
        offerDetails: { basePlanId: "mensual" },
      }],
    });
    const result = await verify({
      product_type: "subs", product_id: "finai_ai_150", purchase_token: PURCHASE,
      testPurchase: {}, compra_prueba: true,
    });
    expect(result.status).toBe(200);
    expect(result.headers.get("x-finai-periodo")).toBe("2026-12-08_2026-12-08");
  });

  it("does not overwrite a verified period with an invalid Play renewal date", async () => {
    const { session } = await subscribe();
    const path = `entitlements/${await sha256Base64Url(PURCHASE)}`;
    const before = db.docs.get(path);
    mock.playSubscription = subscriptionPlay({
      lineItems: [{ productId: "finai_ai_150", expiryTime: "invalid" }],
    });
    const response = await handleRequest(request("/v2/subscriptions/status?refrescar=true", {
      token: session,
      headers: { "x-device-instance-id": "device-0001", "x-purchase-token": PURCHASE },
    }), env, deps);
    expect(response.status).toBe(502);
    expect(db.docs.get(path)).toEqual(before);
  });

  it("acknowledges a pending subscription", async () => {
    mock.playSubscription = subscriptionPlay({
      acknowledgementState: "ACKNOWLEDGEMENT_STATE_PENDING",
    });
    const response = await verify({
      product_type: "subs",
      product_id: "finai_ai_150",
      purchase_token: PURCHASE,
    });
    expect(response.status).toBe(200);
    const ack = mock.calls.find((call) => call.url.includes(":acknowledge"));
    expect(ack).toBeTruthy();
    expect(ack?.url).toContain("/purchases/subscriptions/finai_ai_150/tokens/");
  });

  it("accepts grace period and cancelled-with-access states", async () => {
    mock.playSubscription = subscriptionPlay({
      subscriptionState: "SUBSCRIPTION_STATE_IN_GRACE_PERIOD",
    });
    const grace = await verify({
      product_type: "subs",
      product_id: "finai_ai_150",
      purchase_token: PURCHASE,
    });
    expect(grace.status).toBe(200);
    expect(((await grace.json()) as Record<string, unknown>).suscripcion).toMatchObject({
      estado: "EN_GRACIA",
    });

    resetGoogleCaches();
    mock.playSubscription = subscriptionPlay({
      subscriptionState: "SUBSCRIPTION_STATE_CANCELED",
      lineItems: [
        {
          productId: "finai_ai_150",
          expiryTime: "2026-12-20T12:00:00Z",
          offerDetails: { basePlanId: "mensual" },
        },
      ],
    });
    const cancelled = await verify({
      product_type: "subs",
      product_id: "finai_ai_150",
      purchase_token: "purchase_token_zzzzzzzzzzzzzzzzzzzz",
    });
    expect(cancelled.status).toBe(200);
    expect(((await cancelled.json()) as Record<string, unknown>).suscripcion).toMatchObject({
      estado: "CANCELADA_CON_ACCESO",
    });
  });

  it.each(["ON_HOLD", "PAUSED", "EXPIRED", "PENDING"])(
    "rejects %s subscriptions with SIN_SUSCRIPCION",
    async (state) => {
      mock.playSubscription = subscriptionPlay({
        subscriptionState: `SUBSCRIPTION_STATE_${state}`,
      });
      const response = await verify({
        product_type: "subs",
        product_id: "finai_ai_150",
        purchase_token: PURCHASE,
      });
      expect(response.status).toBe(403);
      expect(((await response.json()) as Record<string, unknown>).codigo).toBe("SIN_SUSCRIPCION");
    },
  );

  it("rejects an invalid subscription body over 8 KiB before parsing it", async () => {
    const response = await handleRequest(
      request("/v2/subscriptions/verify", {
        method: "POST",
        token: firebaseToken,
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ purchase_token: PURCHASE, pad: "x".repeat(9 * 1024) }),
      }),
      env,
      deps,
    );
    expect(response.status).toBe(413);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe("ENTRADA_INVALIDA");
  });

  it("rejects an unknown Play purchase", async () => {
    mock.playSubscription = null;
    const response = await verify({
      product_type: "subs",
      product_id: "finai_ai_150",
      purchase_token: PURCHASE,
    });
    expect(response.status).toBe(403);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe("SIN_SUSCRIPCION");
  });

  it("rejects verification for a legacy deleted profile without resurrecting it", async () => {
    db.docs.set(`users/${UID}`, {
      uid: UID,
      email: "legacy@example.com",
      auth_providers: ["google.com"],
      deleted_at: "2026-12-08T10:00:00Z",
    });
    mock.playSubscription = subscriptionPlay();
    const response = await verify({
      package_name: "com.gastos.ingresos",
      product_type: "subs",
      product_id: "finai_ai_150",
      base_plan_id: "mensual",
      purchase_token: PURCHASE,
    });
    expect(response.status).toBe(403);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.codigo).toBe("SIN_SUSCRIPCION");
    expect(body.mensaje).toBe("La cuenta está eliminada.");
    expect(db.docs.get(`users/${UID}`)?.deleted_at).toBe("2026-12-08T10:00:00Z");
    expect([...db.docs.keys()].some((key) => key.startsWith("entitlements/"))).toBe(false);
  });

  it("verifies legacy finai_premium as a one-time purchase", async () => {
    mock.playProduct = productPurchase();
    const response = await verify({
      package_name: "com.gastos.ingresos",
      product_type: "inapp",
      product_id: "finai_premium",
      purchase_token: PURCHASE,
    });
    expect(response.status).toBe(200);
    expect(await response.json()).toMatchObject({
      ok: true,
      tipo: "one_time",
      product_id: "finai_premium",
      estado: "ACTIVA",
      vinculado_uid: UID,
    });
    const hash = await sha256Base64Url(PURCHASE);
    const ent = db.docs.get(`entitlements/${hash}`);
    expect(ent?.tipo).toBe("one_time");
    expect(ent?.ai_incluida).toBe(false);
  });

  it("acknowledges a pending one-time purchase", async () => {
    mock.playProduct = productPurchase({ acknowledgementState: 0 });
    const response = await verify({
      product_type: "inapp",
      product_id: "finai_premium",
      purchase_token: PURCHASE,
    });
    expect(response.status).toBe(200);
    expect(mock.calls.some((call) => call.url.includes("/purchases/products/finai_premium") && call.url.includes(":acknowledge"))).toBe(true);
  });

  it("preserves legacy camelCase finai_premium fields when linking", async () => {
    const legacyToken = "purchase_token_legacy_abcdefghijklmnop";
    const hash = await sha256Base64Url(legacyToken);
    db.docs.set(`entitlements/${hash}`, {
      tokenHash: hash,
      packageName: "com.gastos.ingresos",
      productId: "finai_premium",
      orderId: "GPA.LEGACY-0001",
      status: "active",
      updatedAt: NOW - 1000,
      installId: "install-1",
    });
    mock.playProduct = productPurchase({ orderId: "GPA.LEGACY-0001" });
    const response = await verify({
      product_type: "inapp",
      product_id: "finai_premium",
      purchase_token: legacyToken,
    });
    expect(response.status).toBe(200);
    const ent = db.docs.get(`entitlements/${hash}`);
    expect(ent?.status).toBe("active");
    expect(ent?.tokenHash).toBe(hash);
    expect(ent?.productId).toBe("finai_premium");
    expect(ent?.orderId).toBe("GPA.LEGACY-0001");
    expect(ent?.installId).toBe("install-1");
    expect(ent?.uid).toBe(UID);
  });

  it("migrates quota from linkedPurchaseToken inside the same cycle", async () => {
    mock.playSubscription = subscriptionPlay();
    const first = await verify({
      product_type: "subs",
      product_id: "finai_ai_150",
      purchase_token: "purchase_token_old_abcdefghijklmnop",
    });
    expect(first.status).toBe(200);
    const oldHash = await sha256Base64Url("purchase_token_old_abcdefghijklmnop");
    const quotaKey = [...db.docs.keys()].find((key) => key.startsWith(`ai_quotas/${oldHash}_`));
    expect(quotaKey).toBeTruthy();
    const quota = db.docs.get(quotaKey as string);
    db.docs.set(quotaKey as string, { ...quota, escaneos_usados: 20, consultas_usadas: 7 });

    mock.playSubscription = subscriptionPlay({ linkedPurchaseToken: "purchase_token_old_abcdefghijklmnop" });
    const second = await verify({
      product_type: "subs",
      product_id: "finai_ai_150",
      purchase_token: "purchase_token_new_abcdefghijklmnop",
    });
    expect(second.status).toBe(200);
    const body = (await second.json()) as Record<string, unknown>;
    expect((body.cuota_usada as Record<string, number>).escaneos).toBe(20);
    expect((body.cuota_usada as Record<string, number>).consultas).toBe(7);

    const oldEnt = db.docs.get(`entitlements/${oldHash}`);
    expect(oldEnt?.estado).toBe("REEMPLAZADA");
    const newHash = await sha256Base64Url("purchase_token_new_abcdefghijklmnop");
    expect(db.docs.get(`entitlements/${newHash}`)?.linked_from_token_hash).toBe(oldHash);
  });

  it("rejects a linkedPurchaseToken that belongs to another account", async () => {
    const oldToken = "purchase_token_old_owner_abcdefghijklmnop";
    mock.playSubscription = subscriptionPlay();
    expect(
      (
        await verify({
          product_type: "subs",
          product_id: "finai_ai_150",
          purchase_token: oldToken,
        })
      ).status,
    ).toBe(200);

    const secondUserToken = await signFirebaseToken(env, keys, { uid: "uid-other" });
    mock.playSubscription = subscriptionPlay({ linkedPurchaseToken: oldToken });
    const response = await handleRequest(
      request("/v2/subscriptions/verify", {
        method: "POST",
        token: secondUserToken,
        headers: { "x-device-instance-id": "device-0001" },
        ...jsonBody({
          product_type: "subs",
          product_id: "finai_ai_150",
          purchase_token: "purchase_token_new_owner_abcdefghijklmnop",
        }),
      }),
      env,
      deps,
    );
    expect(response.status).toBe(403);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe("SIN_SUSCRIPCION");
  });

  it("does not reactivate a REEMPLAZADA entitlement with the old token", async () => {
    mock.playSubscription = subscriptionPlay();
    const oldToken = "purchase_token_replaced_old_abcdefghijklmnop";
    expect(
      (
        await verify({
          product_type: "subs",
          product_id: "finai_ai_150",
          purchase_token: oldToken,
        })
      ).status,
    ).toBe(200);

    mock.playSubscription = subscriptionPlay({ linkedPurchaseToken: oldToken });
    expect(
      (
        await verify({
          product_type: "subs",
          product_id: "finai_ai_150",
          purchase_token: "purchase_token_replaced_new_abcdefghijklmnop",
        })
      ).status,
    ).toBe(200);

    mock.playSubscription = subscriptionPlay();
    const reused = await verify({
      product_type: "subs",
      product_id: "finai_ai_150",
      purchase_token: oldToken,
    });
    expect(reused.status).toBe(403);
    expect(((await reused.json()) as Record<string, unknown>).codigo).toBe("SIN_SUSCRIPCION");
  });

  it("keeps three simultaneous devices by replacing the least recently used", async () => {
    mock.playSubscription = subscriptionPlay();
    const body = {
      product_type: "subs",
      product_id: "finai_ai_150",
      purchase_token: PURCHASE,
    };
    for (const device of ["device-0001", "device-0002", "device-0003"]) {
      const response = await verify(body, { "x-device-instance-id": device });
      expect(response.status).toBe(200);
    }
    // Con los 3 slots ocupados, un móvil nuevo no sustituye a nadie sin confirmación.
    const hash = await sha256Base64Url(PURCHASE);
    const blocked = await verify(body, { "x-device-instance-id": "device-0004" });
    expect(blocked.status).toBe(403);
    expect(((await blocked.json()) as Record<string, unknown>).codigo).toBe(
      "DISPOSITIVO_NO_VINCULADO",
    );
    expect(
      (db.docs.get(`entitlements/${hash}`)?.dispositivos as Array<{ id_hash: string }>).map(
        (item) => item.id_hash,
      ),
    ).not.toContain(await sha256Hex("device-0004"));

    // La confirmación explícita («Recuperar este móvil») sí sustituye al más antiguo.
    const fourth = await verify(
      body,
      { "x-device-instance-id": "device-0004" },
      "/v2/subscriptions/verify?recover=true",
    );
    expect(fourth.status).toBe(200);

    const devices = db.docs.get(`entitlements/${hash}`)?.dispositivos as Array<{
      id_hash: string;
    }>;
    expect(devices).toHaveLength(3);
    expect(devices.map((item) => item.id_hash)).toEqual([
      await sha256Hex("device-0002"),
      await sha256Hex("device-0003"),
      await sha256Hex("device-0004"),
    ]);

    const same = await verify(body, { "x-device-instance-id": "device-0002" });
    expect(same.status).toBe(200);
  });

  it("replaces the least recently used device when renewing a session", async () => {
    mock.playSubscription = subscriptionPlay();
    const body = {
      product_type: "subs",
      product_id: "finai_ai_150",
      purchase_token: PURCHASE,
    };
    await verify(body, {
      "x-device-instance-id": "device-0001",
    });
    for (const device of ["device-0002", "device-0003", "device-0004"]) {
      const response = await handleRequest(
        request(device === "device-0004"
          ? "/v2/subscriptions/session?recover=true"
          : "/v2/subscriptions/session", {
          method: "POST",
          token: firebaseToken,
          headers: { "x-device-instance-id": device },
        }),
        env,
        deps,
      );
      expect(response.status).toBe(200);
    }

    const hash = await sha256Base64Url(PURCHASE);
    const devices = db.docs.get(`entitlements/${hash}`)?.dispositivos as Array<{
      id_hash: string;
    }>;
    expect(devices).toHaveLength(3);
    expect(devices.map((item) => item.id_hash)).toEqual([
      await sha256Hex("device-0002"),
      await sha256Hex("device-0003"),
      await sha256Hex("device-0004"),
    ]);

    const sameDevice = await handleRequest(
      request("/v2/subscriptions/session", {
        method: "POST",
        token: firebaseToken,
        headers: { "x-device-instance-id": "device-0002" },
      }),
      env,
      deps,
    );
    expect(sameDevice.status).toBe(200);
  });

  it("does not give an evicted device its slot back without recover=true", async () => {
    mock.playSubscription = subscriptionPlay();
    const body = {
      product_type: "subs",
      product_id: "finai_ai_150",
      purchase_token: PURCHASE,
    };
    for (const device of ["device-0001", "device-0002", "device-0003"]) {
      expect((await verify(body, { "x-device-instance-id": device })).status).toBe(200);
    }
    // El cuarto entra solo con confirmación y expulsa al más antiguo (device-0001).
    expect(
      (
        await verify(
          body,
          { "x-device-instance-id": "device-0004" },
          "/v2/subscriptions/verify?recover=true",
        )
      ).status,
    ).toBe(200);

    const path = `entitlements/${await sha256Base64Url(PURCHASE)}`;
    const before = db.docs.get(path)?.dispositivos as Array<{ id_hash: string }>;
    expect(before.map((item) => item.id_hash)).not.toContain(
      await sha256Hex("device-0001"),
    );

    // Un token caducado en el móvil expulsado llama a /session: sin recover no recupera
    // el slot ni modifica la lista.
    const silent = await handleRequest(
      request("/v2/subscriptions/session", {
        method: "POST",
        token: firebaseToken,
        headers: { "x-device-instance-id": "device-0001" },
      }),
      env,
      deps,
    );
    expect(silent.status).toBe(403);
    expect(((await silent.json()) as Record<string, unknown>).codigo).toBe(
      "DISPOSITIVO_NO_VINCULADO",
    );
    expect(db.docs.get(path)?.dispositivos).toEqual(before);

    // La confirmación explícita sí recupera el slot y sustituye al más antiguo.
    const recovered = await handleRequest(
      request("/v2/subscriptions/session?recover=true", {
        method: "POST",
        token: firebaseToken,
        headers: { "x-device-instance-id": "device-0001" },
      }),
      env,
      deps,
    );
    expect(recovered.status).toBe(200);
    const after = db.docs.get(path)?.dispositivos as Array<{ id_hash: string }>;
    expect(after.map((item) => item.id_hash)).toContain(await sha256Hex("device-0001"));
    expect(after.map((item) => item.id_hash)).not.toContain(await sha256Hex("device-0002"));
  });

  it("checks a device slot without emitting a session or touching the LRU", async () => {
    mock.playSubscription = subscriptionPlay();
    const body = {
      product_type: "subs",
      product_id: "finai_ai_150",
      purchase_token: PURCHASE,
    };
    for (const device of ["device-0001", "device-0002", "device-0003"]) {
      expect((await verify(body, { "x-device-instance-id": device })).status).toBe(200);
    }
    const path = `entitlements/${await sha256Base64Url(PURCHASE)}`;
    const oldTimestamps = [
      NOW - 3 * 60 * 60 * 1000,
      NOW - 2 * 60 * 60 * 1000,
      NOW - 60 * 60 * 1000,
    ];
    db.docs.get(path)!.dispositivos = (
      db.docs.get(path)!.dispositivos as Array<{ id_hash: string }>
    ).map((item, index) => ({ ...item, visto_en_ms: oldTimestamps[index] }));
    const frozen = structuredClone(db.docs.get(path)?.dispositivos);

    const linked = await handleRequest(
      request("/v2/subscriptions/device", {
        token: firebaseToken,
        headers: { "x-device-instance-id": "device-0002" },
      }),
      env,
      deps,
    );
    expect(linked.status).toBe(200);
    const linkedBody = (await linked.json()) as Record<string, unknown>;
    expect(linkedBody.vinculado).toBe(true);
    expect(linkedBody.session_token).toBeUndefined();

    const absent = await handleRequest(
      request("/v2/subscriptions/device", {
        token: firebaseToken,
        headers: { "x-device-instance-id": "device-0004" },
      }),
      env,
      deps,
    );
    expect(absent.status).toBe(403);
    const absentBody = (await absent.json()) as Record<string, unknown>;
    expect(absentBody.codigo).toBe("DISPOSITIVO_NO_VINCULADO");
    expect(absentBody.session_token).toBeUndefined();

    // Comprobar el slot no es usarlo: ni la lista ni visto_en_ms cambian.
    expect(db.docs.get(path)?.dispositivos).toEqual(frozen);
  });

  it("rejects checking a device slot without the device header", async () => {
    await subscribe();
    const response = await handleRequest(
      request("/v2/subscriptions/device", { token: firebaseToken }),
      env,
      deps,
    );
    expect(response.status).toBe(400);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe(
      "ENTRADA_INVALIDA",
    );
  });

  it("revokes the evicted device session on status and AI", async () => {
    mock.playSubscription = subscriptionPlay();
    const body = {
      product_type: "subs",
      product_id: "finai_ai_150",
      purchase_token: PURCHASE,
    };
    const first = await verify(body, { "x-device-instance-id": "device-0001" });
    expect(first.status).toBe(200);
    const firstSession = String(
      ((await first.json()) as Record<string, unknown>).session_token,
    );
    for (const device of ["device-0002", "device-0003", "device-0004"]) {
      const response = await verify(
        body,
        { "x-device-instance-id": device },
        device === "device-0004"
          ? "/v2/subscriptions/verify?recover=true"
          : "/v2/subscriptions/verify",
      );
      expect(response.status).toBe(200);
      if (device === "device-0004") {
        const fourthSession = String(
          ((await response.json()) as Record<string, unknown>).session_token,
        );
        const alive = await handleRequest(
          request("/v2/subscriptions/status", {
            token: fourthSession,
            headers: { "x-device-instance-id": device },
          }),
          env,
          deps,
        );
        expect(alive.status).toBe(200);
      }
    }

    const evicted = await handleRequest(
      request("/v2/subscriptions/status", {
        token: firstSession,
        headers: { "x-device-instance-id": "device-0001" },
      }),
      env,
      deps,
    );
    expect(evicted.status).toBe(403);
    expect(((await evicted.json()) as Record<string, unknown>).codigo).toBe(
      "DISPOSITIVO_NO_VINCULADO",
    );

    const chat = await handleRequest(
      request("/v2/ai/chat", {
        method: "POST",
        token: firstSession,
        headers: {
          "x-idempotency-key": uuid(),
          "x-app-package": env.PLAY_PACKAGE_NAME,
          "x-device-instance-id": "device-0001",
        },
        ...jsonBody({
          modo: "chat",
          mensajes: [{ rol: "user", texto: "hola" }],
          pais_fiscal: "ES",
          moneda_defecto: "EUR",
        }),
      }),
      env,
      deps,
    );
    expect(chat.status).toBe(403);
    expect(((await chat.json()) as Record<string, unknown>).codigo).toBe(
      "DISPOSITIVO_NO_VINCULADO",
    );
  });

  it("rejects a session used from another device or without the header", async () => {
    const { session } = await subscribe();

    const missing = await handleRequest(
      request("/v2/subscriptions/status", { token: session }),
      env,
      deps,
    );
    expect(missing.status).toBe(400);
    expect(((await missing.json()) as Record<string, unknown>).codigo).toBe("ENTRADA_INVALIDA");

    const other = await handleRequest(
      request("/v2/subscriptions/status", {
        token: session,
        headers: { "x-device-instance-id": "device-0002" },
      }),
      env,
      deps,
    );
    expect(other.status).toBe(403);
    expect(((await other.json()) as Record<string, unknown>).codigo).toBe(
      "DISPOSITIVO_NO_VINCULADO",
    );
  });

  it("keeps accepting a legacy session without device until it expires", async () => {
    await subscribe();
    const tokenHash = await sha256Base64Url(PURCHASE);
    const legacy = await createSessionToken(
      env,
      { uid: UID, tokenHash, pkg: "com.gastos.ingresos" },
      NOW,
    );
    const status = await handleRequest(
      request("/v2/subscriptions/status", { token: legacy.token }),
      env,
      deps,
    );
    expect(status.status).toBe(200);

    const refresh = await handleRequest(
      request("/v2/subscriptions/status?refrescar=true", {
        token: legacy.token,
        headers: { "x-purchase-token": PURCHASE },
      }),
      env,
      deps,
    );
    // Un token legacy puede refrescar su estado: la ruta no emite tokens ni ocupa slot.
    expect(refresh.status).toBe(200);
  });

  it("rejects renewing a session without the device header", async () => {
    await subscribe();
    const cases: Array<Record<string, string>> = [{}, { "x-device-instance-id": "" }];
    for (const headers of cases) {
      const response = await handleRequest(
        request("/v2/subscriptions/session", {
          method: "POST",
          token: firebaseToken,
          headers,
        }),
        env,
        deps,
      );
      expect(response.status).toBe(400);
      expect(((await response.json()) as Record<string, unknown>).codigo).toBe("ENTRADA_INVALIDA");
    }
  });

  it("rejects verifying a subscription without the device header", async () => {
    mock.playSubscription = subscriptionPlay();
    const cases: Array<Record<string, string>> = [{}, { "x-device-instance-id": "" }];
    for (const headers of cases) {
      const response = await verify(
        {
          product_type: "subs",
          product_id: "finai_ai_150",
          purchase_token: PURCHASE,
        },
        headers,
      );
      expect(response.status).toBe(400);
      expect(((await response.json()) as Record<string, unknown>).codigo).toBe("ENTRADA_INVALIDA");
    }
  });

  it("rejects an inapp verification without the device header", async () => {
    mock.playProduct = productPurchase();
    const response = await handleRequest(
      request("/v2/subscriptions/verify", {
        method: "POST",
        token: firebaseToken,
        ...jsonBody({
          product_type: "inapp",
          product_id: "finai_premium",
          purchase_token: PURCHASE,
        }),
      }),
      env,
      deps,
    );
    expect(response.status).toBe(400);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe(
      "ENTRADA_INVALIDA",
    );
  });

  it("never issues a session without the device header", async () => {
    mock.playSubscription = subscriptionPlay();

    const verified = await handleRequest(
      request("/v2/subscriptions/verify", {
        method: "POST",
        token: firebaseToken,
        ...jsonBody({
          package_name: "com.gastos.ingresos",
          product_type: "subs",
          product_id: "finai_ai_150",
          base_plan_id: "mensual",
          purchase_token: PURCHASE,
        }),
      }),
      env,
      deps,
    );
    expect(verified.status).toBe(400);
    const verifiedBody = (await verified.json()) as Record<string, unknown>;
    expect(verifiedBody.codigo).toBe("ENTRADA_INVALIDA");
    expect(verifiedBody.session_token).toBeUndefined();

    const renewed = await handleRequest(
      request("/v2/subscriptions/session", {
        method: "POST",
        token: firebaseToken,
      }),
      env,
      deps,
    );
    expect(renewed.status).toBe(400);
    const renewedBody = (await renewed.json()) as Record<string, unknown>;
    expect(renewedBody.codigo).toBe("ENTRADA_INVALIDA");
    expect(renewedBody.session_token).toBeUndefined();

    // Ninguna de las dos peticiones crea entitlement ni ocupa slot.
    expect(db.docs.get(`entitlements/${await sha256Base64Url(PURCHASE)}`)).toBeUndefined();
  });

  it("returns DISPOSITIVO_NO_VINCULADO to an evicted device even without the header", async () => {
    mock.playSubscription = subscriptionPlay();
    const body = {
      product_type: "subs",
      product_id: "finai_ai_150",
      purchase_token: PURCHASE,
    };
    const first = await verify(body, { "x-device-instance-id": "device-0001" });
    expect(first.status).toBe(200);
    const evictedSession = String(
      ((await first.json()) as Record<string, unknown>).session_token,
    );
    for (const device of ["device-0002", "device-0003", "device-0004"]) {
      expect(
        (
          await verify(
            body,
            { "x-device-instance-id": device },
            device === "device-0004"
              ? "/v2/subscriptions/verify?recover=true"
              : "/v2/subscriptions/verify",
          )
        ).status,
      ).toBe(200);
    }

    // El expulsado que omite la cabecera no obtiene 400 genérico ni sesión: recibe el 403
    // propio para que la app ofrezca recuperar el slot.
    const status = await handleRequest(
      request("/v2/subscriptions/status", { token: evictedSession }),
      env,
      deps,
    );
    expect(status.status).toBe(403);
    expect(((await status.json()) as Record<string, unknown>).codigo).toBe(
      "DISPOSITIVO_NO_VINCULADO",
    );

    const chat = await handleRequest(
      request("/v2/ai/chat", {
        method: "POST",
        token: evictedSession,
        headers: {
          "x-idempotency-key": uuid(),
          "x-app-package": env.PLAY_PACKAGE_NAME,
        },
        ...jsonBody({
          modo: "chat",
          mensajes: [{ rol: "user", texto: "hola" }],
          pais_fiscal: "ES",
          moneda_defecto: "EUR",
        }),
      }),
      env,
      deps,
    );
    expect(chat.status).toBe(403);
    expect(((await chat.json()) as Record<string, unknown>).codigo).toBe(
      "DISPOSITIVO_NO_VINCULADO",
    );
  });

  it("touches the device slot on real use so the LRU does not evict an active phone", async () => {
    const hashes = {
      one: await sha256Hex("device-0001"),
      two: await sha256Hex("device-0002"),
      three: await sha256Hex("device-0003"),
    };
    mock.playSubscription = subscriptionPlay();
    const first = await verify(
      {
        product_type: "subs",
        product_id: "finai_ai_150",
        purchase_token: PURCHASE,
      },
      { "x-device-instance-id": "device-0001" },
    );
    const firstSession = String(
      ((await first.json()) as Record<string, unknown>).session_token,
    );
    for (const device of ["device-0002", "device-0003"]) {
      expect((await verify(
        {
          product_type: "subs",
          product_id: "finai_ai_150",
          purchase_token: PURCHASE,
        },
        { "x-device-instance-id": device },
      )).status).toBe(200);
    }

    const path = `entitlements/${await sha256Base64Url(PURCHASE)}`;
    const entitlement = db.docs.get(path)!;
    entitlement.dispositivos = [
      { id_hash: hashes.one, visto_en_ms: NOW - 2 * 60 * 60 * 1000 },
      { id_hash: hashes.two, visto_en_ms: NOW - 60 * 60 * 1000 },
      { id_hash: hashes.three, visto_en_ms: NOW - 30 * 60 * 1000 },
    ];

    const useDeps = makeDeps(env, db, mock, () => NOW + 10 * 60 * 1000);
    const used = await handleRequest(
      request("/v2/subscriptions/status", {
        token: firstSession,
        headers: { "x-device-instance-id": "device-0001" },
      }),
      env,
      useDeps,
    );
    expect(used.status).toBe(200);

    const joinDeps = makeDeps(env, db, mock, () => NOW + 20 * 60 * 1000);
    const fourth = await handleRequest(
      request("/v2/subscriptions/session?recover=true", {
        method: "POST",
        token: firebaseToken,
        headers: { "x-device-instance-id": "device-0004" },
      }),
      env,
      joinDeps,
    );
    expect(fourth.status).toBe(200);

    const devices = (db.docs.get(path)?.dispositivos as Array<{ id_hash: string }>).map(
      (item) => item.id_hash,
    );
    expect(devices).toContain(hashes.one);
    expect(devices).not.toContain(hashes.two);
    expect(devices).toContain(await sha256Hex("device-0004"));
  });

  it("rejects an invalid device header when renewing a session", async () => {
    await subscribe();
    const response = await handleRequest(
      request("/v2/subscriptions/session", {
        method: "POST",
        token: firebaseToken,
        headers: { "x-device-instance-id": "not a valid device id!" },
      }),
      env,
      deps,
    );
    expect(response.status).toBe(400);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe("ENTRADA_INVALIDA");
  });

  it("rejects a base plan outside mensual/anual", async () => {
    mock.playSubscription = subscriptionPlay({
      lineItems: [
        {
          productId: "finai_ai_150",
          expiryTime: PERIOD_END,
          offerDetails: { basePlanId: "semanal" },
        },
      ],
    });
    const response = await verify({
      product_type: "subs",
      product_id: "finai_ai_150",
      purchase_token: PURCHASE,
    });
    expect(response.status).toBe(400);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe("ENTRADA_INVALIDA");
  });

  it("enforces Play Integrity when enabled", async () => {
    env = { ...env, REQUIRE_PLAY_INTEGRITY: "true" };
    deps = makeDeps(env, db, mock);
    firebaseToken = await signFirebaseToken(env, keys, { uid: UID });
    mock.playSubscription = subscriptionPlay();

    const missing = await verify({
      product_type: "subs",
      product_id: "finai_ai_150",
      purchase_token: PURCHASE,
    });
    expect(missing.status).toBe(403);
    expect(((await missing.json()) as Record<string, unknown>).codigo).toBe("INTEGRIDAD_FALLIDA");

    mock.integrityPayload = {
      requestDetails: {
        requestPackageName: "com.gastos.ingresos",
        timestampMillis: String(NOW),
      },
      appIntegrity: { appRecognitionVerdict: "PLAY_RECOGNIZED" },
      deviceIntegrity: { deviceRecognitionVerdict: ["MEETS_DEVICE_INTEGRITY"] },
      accountDetails: { appLicensingVerdict: "UNLICENSED" },
    };
    const invalid = await verify({
      product_type: "subs",
      product_id: "finai_ai_150",
      purchase_token: PURCHASE,
      play_integrity_token: "integrity-token",
    });
    expect(invalid.status).toBe(403);

    mock.integrityPayload = {
      requestDetails: {
        requestPackageName: "com.gastos.ingresos",
        timestampMillis: String(NOW),
      },
      appIntegrity: { appRecognitionVerdict: "PLAY_RECOGNIZED" },
      deviceIntegrity: { deviceRecognitionVerdict: ["MEETS_DEVICE_INTEGRITY"] },
      accountDetails: { appLicensingVerdict: "LICENSED" },
    };
    const valid = await verify({
      product_type: "subs",
      product_id: "finai_ai_150",
      purchase_token: PURCHASE,
      play_integrity_token: "integrity-token",
    });
    expect(valid.status).toBe(200);
  });

  it("returns subscription status and quota headers for a valid session", async () => {
    const { session } = await subscribe();
    const response = await handleRequest(
      request("/v2/subscriptions/status", {
        token: session,
        headers: { "x-device-instance-id": "device-0001" },
      }),
      env,
      deps,
    );
    expect(response.status).toBe(200);
    expect(response.headers.get("x-finai-consultas-restantes")).toBe("150");
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.estado).toBe("ACTIVA");
    expect(body.suscripcion).toEqual({
      product_id: "finai_ai_150",
      base_plan_id: "mensual",
      estado: "ACTIVA",
      auto_renovacion: true,
      fin_periodo_play: PERIOD_END,
    });
    expect(body.fallback).toEqual({ modo_manual_disponible: true, byok_disponible: true });
  });

  it("renews a session with the account identity without the local purchase token", async () => {
    await subscribe();
    const response = await handleRequest(
      request("/v2/subscriptions/session", {
        method: "POST",
        token: firebaseToken,
        headers: {
          "X-App-Package": "com.gastos.ingresos",
          "x-device-instance-id": "device-0001",
        },
      }),
      env,
      deps,
    );
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.ok).toBe(true);
    expect(body.session_token).toBeTruthy();
    expect(body.session_token).not.toBe("");
    const subscription = body.suscripcion as Record<string, unknown>;
    expect(subscription.estado).toBe("ACTIVA");
    expect(subscription.fin_periodo_play).toBe(PERIOD_END);
    expect(body.cuota_restante).toBeTruthy();
  });

  it("refuses to renew a session when the account has no active subscription", async () => {
    const response = await handleRequest(
      request("/v2/subscriptions/session", {
        method: "POST",
        token: firebaseToken,
        headers: { "x-device-instance-id": "device-0001" },
      }),
      env,
      deps,
    );
    expect(response.status).toBe(403);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe("SIN_SUSCRIPCION");
  });

  it("rate limits subscription verification per account", async () => {
    env = { ...env, RATE_LIMIT_PER_MINUTE: "1" };
    deps = makeDeps(env, db, mock);
    firebaseToken = await signFirebaseToken(env, keys, { uid: UID });
    mock.playSubscription = subscriptionPlay();
    const body = {
      product_type: "subs",
      product_id: "finai_ai_150",
      purchase_token: PURCHASE,
    };
    expect((await verify(body)).status).toBe(200);
    const limited = await verify(body);
    expect(limited.status).toBe(429);
    expect(((await limited.json()) as Record<string, unknown>).codigo).toBe("RATE_LIMITED");
    expect(limited.headers.get("retry-after")).toBeTruthy();
  });

  it("refreshes status against Play only with the session purchase token", async () => {
    const { session } = await subscribe();
    const refreshed = await handleRequest(
      request("/v2/subscriptions/status?refrescar=true", {
        token: session,
        headers: {
          "x-purchase-token": PURCHASE,
          "x-device-instance-id": "device-0001",
        },
      }),
      env,
      deps,
    );
    expect(refreshed.status).toBe(200);

    const wrong = await handleRequest(
      request("/v2/subscriptions/status?refrescar=true", {
        token: session,
        headers: {
          "x-purchase-token": "purchase_token_other_abcdefghijklmnop",
          "x-device-instance-id": "device-0001",
        },
      }),
      env,
      deps,
    );
    expect(wrong.status).toBe(403);
  });

  it("rejects an invalid session token and an expired entitlement", async () => {
    const invalid = await handleRequest(
      request("/v2/subscriptions/status", { token: "not-a-token" }),
      env,
      deps,
    );
    expect(invalid.status).toBe(401);

    const malformedSignature = await handleRequest(
      request("/v2/subscriptions/status", { token: "eyJhbGciOiJIUzI1NiJ9.e30.%%%" }),
      env,
      deps,
    );
    expect(malformedSignature.status).toBe(401);
    expect(((await malformedSignature.json()) as Record<string, unknown>).codigo).toBe(
      "TOKEN_INVALIDO",
    );

    const { session } = await subscribe();
    const hash = await sha256Base64Url(PURCHASE);
    const ent = db.docs.get(`entitlements/${hash}`);
    db.docs.set(`entitlements/${hash}`, { ...ent, estado: "ACTIVA", fin_periodo_ms: NOW - 1000 });
    const expired = await handleRequest(
      request("/v2/subscriptions/status", {
        token: session,
        headers: { "x-device-instance-id": "device-0001" },
      }),
      env,
      deps,
    );
    expect(expired.status).toBe(403);
    expect(((await expired.json()) as Record<string, unknown>).codigo).toBe("SIN_SUSCRIPCION");
  });

  it("computes monthly quota windows for an annual base plan", async () => {
    const annualStart = "2026-12-08T12:00:00Z";
    const annualEnd = "2027-12-08T12:00:00Z";
    mock.playSubscription = {
      subscriptionState: "SUBSCRIPTION_STATE_ACTIVE",
      acknowledgementState: "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED",
      startTime: annualStart,
      lineItems: [
        {
          productId: "finai_ai_150",
          expiryTime: annualEnd,
          autoRenewingPlan: { autoRenewEnabled: true },
          offerDetails: { basePlanId: "anual" },
        },
      ],
    };
    const response = await verify({
      product_type: "subs",
      product_id: "finai_ai_150",
      purchase_token: PURCHASE,
    });
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.periodo).toBe("2026-12-08_2027-01-08");
    expect(body.fecha_reinicio).toBe(PERIOD_END);
    expect((body.cuota_restante as Record<string, number>).escaneos).toBe(150);
  });
});
