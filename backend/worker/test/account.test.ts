import { beforeEach, beforeAll, describe, expect, it } from "vitest";
import { handleRequest } from "../src/index";
import { resetFirebaseCaches } from "../src/firebase";
import { resetGoogleCaches } from "../src/google";
import { resetSessionKeyCache } from "../src/session";
import { resetRateLimiter } from "../src/ai";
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

  it("deletes the Firestore document, unlinks entitlements and deletes the Auth user", async () => {
    db.docs.set("users/uid-del", { uid: "uid-del", created_at: "2026-12-01T00:00:00Z" });
    db.docs.set("entitlements/t1", { uid: "uid-del", token_hash: "t1", tipo: "subscription" });
    db.docs.set("entitlements/t2", { uid: null, token_hash: "t2", tipo: "one_time" });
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
    expect(db.docs.has("users/uid-del")).toBe(false);
    expect(db.docs.get("entitlements/t1")?.uid).toBeNull();
    expect(db.docs.get("entitlements/t1")?.token_hash).toBe("t1");
    expect(db.docs.get("entitlements/t2")?.uid).toBeNull();

    const deleteCall = mock.calls.find((call) => call.url.includes("/accounts:delete"));
    expect(deleteCall).toBeTruthy();
    expect(JSON.parse(String(deleteCall?.init?.body))).toEqual({ localId: "uid-del" });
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
