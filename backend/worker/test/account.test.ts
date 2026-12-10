import { beforeEach, beforeAll, describe, expect, it } from "vitest";
import { handleRequest } from "../src/index";
import { assertActiveUser, deletedAccountPath, ensureUserProfile } from "../src/account-state";
import { resetFirebaseCaches } from "../src/firebase";
import { resetGoogleCaches } from "../src/google";
import { resetSessionKeyCache } from "../src/session";
import { resetRateLimiter } from "../src/rate-limit";
import {
  jsonBody,
  makeDeps,
  makeEnv,
  makeKeys,
  MemoryFirestore,
  MockFetch,
  NOW,
  request,
  signFirebaseToken,
  type TestKeys,
} from "./helpers";
import type { Deps } from "../src/deps";
import type { Env } from "../src/env";

let keys: TestKeys;

beforeAll(async () => {
  keys = await makeKeys();
});

describe("health, account profile and account deletion", () => {
  let env: Env;
  let db: MemoryFirestore;
  let mock: MockFetch;
  let deps: Deps;

  beforeEach(() => {
    resetFirebaseCaches();
    resetGoogleCaches();
    resetSessionKeyCache();
    resetRateLimiter();
    env = makeEnv({ GOOGLE_SERVICE_ACCOUNT_JSON: keys.serviceAccountJson });
    db = new MemoryFirestore();
    mock = new MockFetch({ keys, env, now: () => NOW });
    deps = makeDeps(env, db, mock);
  });

  it("serves both health endpoints", async () => {
    for (const path of ["/", "/healthz"]) {
      const response = await handleRequest(request(path), env, deps);
      expect(response.status).toBe(200);
      expect(await response.json()).toEqual({ status: "ok" });
    }
  });

  it("adds CORS headers to health responses and preflight", async () => {
    const health = await handleRequest(
      request("/healthz", { headers: { Origin: "https://finai.leadpilot.es" } }),
      env,
      deps,
    );
    expect(health.status).toBe(200);
    expect(health.headers.get("access-control-allow-origin")).toBe("https://finai.leadpilot.es");
    expect(health.headers.get("cache-control")).toBe("no-store");
    expect(await health.json()).toEqual({ status: "ok" });

    const preflight = await handleRequest(
      request("/healthz", {
        method: "OPTIONS",
        headers: {
          Origin: "https://finai.leadpilot.es",
          "Access-Control-Request-Method": "GET",
        },
      }),
      env,
      deps,
    );
    expect(preflight.status).toBe(204);
    expect(preflight.headers.get("access-control-allow-origin")).toBe("https://finai.leadpilot.es");
    expect(preflight.headers.get("access-control-allow-methods")).toContain("GET");

    const denied = await handleRequest(
      request("/healthz", { headers: { Origin: "https://evil.example" } }),
      env,
      deps,
    );
    expect(denied.headers.get("access-control-allow-origin")).toBeNull();
  });

  it("creates the minimal profile on first access", async () => {
    const token = await signFirebaseToken(env, keys, { uid: "uid-profile", email: "user@example.com" });
    const response = await handleRequest(request("/v2/account/profile", { token }), env, deps);
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.ok).toBe(true);
    expect(body.uid).toBe("uid-profile");
    expect(body.email).toBe("user@example.com");
    expect(body.profile_type).toBeNull();
    expect(body.auth_providers).toContain("google.com");
    expect(db.docs.has("users/uid-profile")).toBe(true);
  });

  it("rejects a legacy deleted_at profile instead of returning it", async () => {
    db.docs.set("users/uid-legacy-profile", {
      uid: "uid-legacy-profile",
      email: "legacy@example.com",
      auth_providers: ["google.com"],
      profile_type: "particular",
      created_at: "2026-12-01T00:00:00Z",
      updated_at: "2026-12-01T00:00:00Z",
      deleted_at: "2026-12-08T10:00:00Z",
    });
    const token = await signFirebaseToken(env, keys, { uid: "uid-legacy-profile" });
    const response = await handleRequest(request("/v2/account/profile", { token }), env, deps);
    expect(response.status).toBe(410);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.codigo).toBe("CUENTA_ELIMINADA");
    expect(body.mensaje).toBe("Esta cuenta fue eliminada.");
  });

  it("does not resurrect a legacy deleted_at profile in ensureUserProfile", async () => {
    db.docs.set("users/uid-legacy-ensure", {
      uid: "uid-legacy-ensure",
      email: "legacy@example.com",
      auth_providers: ["google.com"],
      created_at: "2026-12-01T00:00:00Z",
      deleted_at: "2026-12-08T10:00:00Z",
    });
    await expect(
      ensureUserProfile(
        db,
        {
          uid: "uid-legacy-ensure",
          email: "legacy@example.com",
          providers: ["google.com"],
          authTime: null,
        },
        NOW,
      ),
    ).rejects.toMatchObject({
      status: 403,
      code: "SIN_SUSCRIPCION",
      message: "La cuenta está eliminada.",
    });
    expect(db.docs.get("users/uid-legacy-ensure")?.deleted_at).toBe("2026-12-08T10:00:00Z");
  });

  it("treats a legacy deleted_at profile as inactive in assertActiveUser", async () => {
    db.docs.set("users/uid-legacy-active", {
      uid: "uid-legacy-active",
      email: "legacy@example.com",
      deleted_at: "2026-12-08T10:00:00Z",
    });
    await expect(assertActiveUser(db, "uid-legacy-active")).rejects.toMatchObject({
      status: 403,
      code: "SIN_SUSCRIPCION",
      message: "La cuenta no está activa.",
    });
  });

  it("updates profile_type and preserves created_at", async () => {
    const token = await signFirebaseToken(env, keys, { uid: "uid-put" });
    const first = await handleRequest(
      request("/v2/account/profile", { method: "PUT", token, ...jsonBody({ profile_type: "particular" }) }),
      env,
      deps,
    );
    expect(first.status).toBe(200);
    const firstBody = (await first.json()) as Record<string, unknown>;
    const created = firstBody.created_at;

    const second = await handleRequest(
      request("/v2/account/profile", { method: "PUT", token, ...jsonBody({ profile_type: "autonomo" }) }),
      env,
      deps,
    );
    expect(second.status).toBe(200);
    const secondBody = (await second.json()) as Record<string, unknown>;
    expect(secondBody.profile_type).toBe("autonomo");
    expect(secondBody.created_at).toBe(created);
  });

  it("rejects an invalid profile_type", async () => {
    const token = await signFirebaseToken(env, keys, { uid: "uid-bad" });
    const response = await handleRequest(
      request("/v2/account/profile", { method: "PUT", token, ...jsonBody({ profile_type: "empresa" }) }),
      env,
      deps,
    );
    expect(response.status).toBe(400);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.codigo).toBe("ENTRADA_INVALIDA");
  });

  it("rejects missing or invalid Firebase tokens", async () => {
    const missing = await handleRequest(request("/v2/account/profile"), env, deps);
    expect(missing.status).toBe(401);
    expect(((await missing.json()) as Record<string, unknown>).codigo).toBe("TOKEN_INVALIDO");

    const expired = await signFirebaseToken(env, keys, { uid: "uid-exp", expiresInSec: -10 });
    const bad = await handleRequest(request("/v2/account/profile", { token: expired }), env, deps);
    expect(bad.status).toBe(401);

    const wrongAudience = await signFirebaseToken(env, keys, {
      uid: "uid-aud",
      audience: "another-project",
    });
    const aud = await handleRequest(request("/v2/account/profile", { token: wrongAudience }), env, deps);
    expect(aud.status).toBe(401);
  });

  it("summarises legacy Pro and active subscription in the profile", async () => {
    db.docs.set("entitlements/old-pro", {
      uid: "uid-summary",
      tipo: "one_time",
      estado: "ACTIVA",
      ai_incluida: false,
    });
    db.docs.set("entitlements/sub", {
      uid: "uid-summary",
      tipo: "subscription",
      estado: "ACTIVA",
      ai_incluida: true,
      fin_periodo_ms: NOW + 86_400_000,
    });
    const token = await signFirebaseToken(env, keys, { uid: "uid-summary" });
    const response = await handleRequest(request("/v2/account/profile", { token }), env, deps);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.has_pro_legacy).toBe(true);
    expect(body.subscription_status).toBe("ACTIVA");
  });

  it("recognises legacy camelCase Pro entitlements linked to a uid", async () => {
    db.docs.set("entitlements/legacy", {
      uid: "uid-legacy",
      tokenHash: "legacy",
      productId: "finai_premium",
      status: "active",
    });
    const token = await signFirebaseToken(env, keys, { uid: "uid-legacy" });
    const response = await handleRequest(request("/v2/account/profile", { token }), env, deps);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.has_pro_legacy).toBe(true);
    expect(body.subscription_status).toBeNull();
  });

  it("updates email and auth providers from the current Firebase token", async () => {
    db.docs.set("users/uid-refresh", {
      uid: "uid-refresh",
      email: "old@example.com",
      auth_providers: ["password"],
      profile_type: "particular",
      created_at: "2026-12-01T00:00:00Z",
      updated_at: "2026-12-01T00:00:00Z",
    });
    const token = await signFirebaseToken(env, keys, {
      uid: "uid-refresh",
      email: "new@example.com",
    });
    const response = await handleRequest(
      request("/v2/account/profile", {
        method: "PUT",
        token,
        ...jsonBody({ profile_type: "autonomo" }),
      }),
      env,
      deps,
    );
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.email).toBe("new@example.com");
    expect(body.auth_providers).toContain("google.com");
    expect(db.docs.get("users/uid-refresh")?.email).toBe("new@example.com");
  });

  it("refreshes JWKS when Firebase rotates a key with the same kid", async () => {
    const keyOne = await makeKeys();
    const keyTwo = await makeKeys();
    mock.jwksKeys = [keyOne.jwk];
    const tokenOne = await signFirebaseToken(env, keyOne, { uid: "uid-rotate" });
    expect((await handleRequest(request("/v2/account/profile", { token: tokenOne }), env, deps)).status).toBe(
      200,
    );

    mock.jwksKeys = [keyTwo.jwk];
    const tokenTwo = await signFirebaseToken(env, keyTwo, { uid: "uid-rotate" });
    const rotated = await handleRequest(
      request("/v2/account/profile", { token: tokenTwo }),
      env,
      deps,
    );
    expect(rotated.status).toBe(200);
  });

  it("requires a recent reauthentication to delete the account", async () => {
    const token = await signFirebaseToken(env, keys, {
      uid: "uid-reauth",
      authTime: NOW - 301_000,
    });
    const response = await handleRequest(
      request("/v2/account", { method: "DELETE", token }),
      env,
      deps,
    );
    expect(response.status).toBe(401);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.codigo).toBe("REAUTH_REQUIRED");
    expect(body.periodo).toBeNull();
  });

  it("deletes the profile into a tombstone, anonymises entitlements and cleans uid from quota/idempotency", async () => {
    db.docs.set("users/uid-del", {
      uid: "uid-del",
      email: "user@example.com",
      auth_providers: ["google.com"],
      created_at: "2026-12-01T00:00:00Z",
    });
    db.docs.set("entitlements/t1", {
      uid: "uid-del",
      vinculado_uid: "uid-del",
      token_hash: "t1",
      tipo: "subscription",
      product_id: "finai_ai_150",
      estado: "ACTIVA",
      orderId: "GPA.1",
      dispositivos: [{ id_hash: "device-1", visto_en_ms: NOW }],
    });
    db.docs.set("entitlements/t2", { uid: null, token_hash: "t2", tipo: "one_time" });
    db.docs.set("ai_quotas/q1", { uid: "uid-del", token_hash: "t1", escaneos_usados: 1 });
    db.docs.set("ai_idempotency/i1", { uid: "uid-del", token_hash: "t1", estado: "completado" });
    const token = await signFirebaseToken(env, keys, { uid: "uid-del", authTime: NOW });

    const response = await handleRequest(
      request("/v2/account", {
        method: "DELETE",
        token,
        headers: { Origin: "https://finai.leadpilot.es" },
      }),
      env,
      deps,
    );
    expect(response.status).toBe(200);
    expect(response.headers.get("access-control-allow-origin")).toBe("https://finai.leadpilot.es");
    expect(await response.json()).toEqual({ ok: true, status: "deleted" });

    const tombstonePath = await deletedAccountPath("uid-del");
    const tombstone = db.docs.get(tombstonePath);
    expect(tombstone?.deleted_at).toBeTruthy();
    expect(tombstone?.uid).toBeUndefined();
    expect(tombstone?.email).toBeUndefined();
    expect(tombstone?.auth_providers).toBeUndefined();
    expect(Number(tombstone?.tombstone_hasta_ms)).toBeLessThanOrEqual(NOW + 48 * 60 * 60 * 1000);
    expect(db.docs.has("users/uid-del")).toBe(false);

    const retained = db.docs.get("entitlements/t1");
    expect(retained?.token_hash).toBe("t1");
    expect(retained?.product_id).toBe("finai_ai_150");
    expect(retained?.tipo).toBe("subscription");
    expect(retained?.estado).toBe("ACTIVA");
    expect(retained?.retener_hasta_ms).toBeGreaterThan(NOW);
    for (const field of ["uid", "vinculado_uid", "orderId", "order_id", "dispositivos"]) {
      expect(retained?.[field]).toBeUndefined();
    }
    expect(db.docs.get("entitlements/t2")?.uid).toBeNull();
    expect(db.docs.get("ai_quotas/q1")?.uid).toBeUndefined();
    expect(db.docs.get("ai_idempotency/i1")?.uid).toBeUndefined();

    const deleteCall = mock.calls.find((call) => call.url.includes("/accounts:delete"));
    expect(deleteCall).toBeTruthy();
    expect(JSON.parse(String(deleteCall?.init?.body))).toEqual({ localId: "uid-del" });

    const profile = await handleRequest(
      request("/v2/account/profile", {
        token: await signFirebaseToken(env, keys, { uid: "uid-del" }),
      }),
      env,
      deps,
    );
    expect(profile.status).toBe(410);
    expect(((await profile.json()) as Record<string, unknown>).codigo).toBe("CUENTA_ELIMINADA");
    expect(db.docs.has("users/uid-del")).toBe(false);
    expect(db.docs.get(tombstonePath)?.deleted_at).toBeTruthy();
  });

  it("keeps a 30-day tombstone when Firebase Auth deletion fails, then shrinks it on retry", async () => {
    const token = await signFirebaseToken(env, keys, { uid: "uid-auth-fail", authTime: NOW });
    db.docs.set("users/uid-auth-fail", { uid: "uid-auth-fail", email: "fail@example.com" });
    mock.authDeleteStatus = 503;
    const failed = await handleRequest(
      request("/v2/account", { method: "DELETE", token }),
      env,
      deps,
    );
    expect(failed.status).toBe(502);
    const tombstonePath = await deletedAccountPath("uid-auth-fail");
    const pending = db.docs.get(tombstonePath);
    expect(Number(pending?.tombstone_hasta_ms) - NOW).toBeGreaterThan(29 * 24 * 60 * 60 * 1000);
    expect(db.docs.has("users/uid-auth-fail")).toBe(false);

    mock.authDeleteStatus = 200;
    const retried = await handleRequest(
      request("/v2/account", { method: "DELETE", token }),
      env,
      deps,
    );
    expect(retried.status).toBe(200);
    const confirmed = db.docs.get(tombstonePath);
    expect(Number(confirmed?.tombstone_hasta_ms) - NOW).toBeLessThanOrEqual(48 * 60 * 60 * 1000);
    expect(confirmed?.uid).toBeUndefined();
  });

  it("treats a 400 USER_NOT_FOUND from Firebase Auth as an idempotent deletion", async () => {
    const token = await signFirebaseToken(env, keys, { uid: "uid-auth-gone", authTime: NOW });
    mock.authDeleteStatus = 400;
    mock.authDeleteMessage = "USER_NOT_FOUND";
    const response = await handleRequest(
      request("/v2/account", { method: "DELETE", token }),
      env,
      deps,
    );
    expect(response.status).toBe(200);
    expect(await response.json()).toEqual({ ok: true, status: "deleted" });
  });

  it("rejects an oversized profile body before parsing it", async () => {
    const token = await signFirebaseToken(env, keys, { uid: "uid-big" });
    const payload = JSON.stringify({ profile_type: "particular", pad: "x".repeat(9 * 1024) });
    const response = await handleRequest(
      request("/v2/account/profile", {
        method: "PUT",
        token,
        headers: { "content-type": "application/json" },
        body: payload,
      }),
      env,
      deps,
    );
    expect(response.status).toBe(413);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe("ENTRADA_INVALIDA");
  });

  it("rejects a chunked profile body without Content-Length", async () => {
    const token = await signFirebaseToken(env, keys, { uid: "uid-chunked" });
    const payload = new TextEncoder().encode(
      JSON.stringify({ profile_type: "particular", pad: "x".repeat(9 * 1024) }),
    );
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(payload);
        controller.close();
      },
    });
    const chunked = new Request("https://worker.test/v2/account/profile", {
      method: "PUT",
      headers: {
        authorization: `Bearer ${token}`,
        "content-type": "application/json",
      },
      body: stream,
      duplex: "half",
    } as RequestInit & { duplex: "half" });
    const response = await handleRequest(chunked, env, deps);
    expect(response.status).toBe(413);
  });

  it("rate limits account endpoints per user", async () => {
    env = { ...env, RATE_LIMIT_PER_MINUTE: "1" };
    deps = makeDeps(env, db, mock);
    const token = await signFirebaseToken(env, keys, { uid: "uid-rate" });
    const first = await handleRequest(request("/v2/account/profile", { token }), env, deps);
    expect(first.status).toBe(200);
    const second = await handleRequest(request("/v2/account/profile", { token }), env, deps);
    expect(second.status).toBe(429);
    expect(((await second.json()) as Record<string, unknown>).codigo).toBe("RATE_LIMITED");
  });

  it("handles CORS preflight only for allowed origins", async () => {
    const allowed = await handleRequest(
      request("/v2/account", {
        method: "OPTIONS",
        headers: {
          Origin: "https://finai.leadpilot.es",
          "Access-Control-Request-Method": "DELETE",
        },
      }),
      env,
      deps,
    );
    expect(allowed.status).toBe(204);
    expect(allowed.headers.get("access-control-allow-origin")).toBe("https://finai.leadpilot.es");
    expect(allowed.headers.get("access-control-allow-methods")).toContain("DELETE");

    const denied = await handleRequest(
      request("/v2/account", {
        method: "OPTIONS",
        headers: { Origin: "https://evil.example", "Access-Control-Request-Method": "DELETE" },
      }),
      env,
      deps,
    );
    expect(denied.status).toBe(204);
    expect(denied.headers.get("access-control-allow-origin")).toBeNull();
  });
});
