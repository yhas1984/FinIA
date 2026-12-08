import { beforeAll, beforeEach, describe, expect, it } from "vitest";
import { runScheduled } from "../src/cron";
import type { Deps } from "../src/deps";
import type { Env } from "../src/env";
import { sha256Base64Url } from "../src/util";
import { makeDeps, makeEnv, makeKeys, MemoryFirestore, MockFetch, NOW, type TestKeys } from "./helpers";

let keys: TestKeys;

beforeAll(async () => {
  keys = await makeKeys();
});

describe("daily cron", () => {
  let env: Env;
  let db: MemoryFirestore;
  let mock: MockFetch;
  let deps: Deps;

  beforeEach(() => {
    env = makeEnv({ GOOGLE_SERVICE_ACCOUNT_JSON: keys.serviceAccountJson });
    db = new MemoryFirestore();
    mock = new MockFetch({ keys, env, now: () => NOW });
    deps = makeDeps(env, db, mock);
  });

  it("deletes expired idempotency records and expires ended subscriptions", async () => {
    db.docs.set("ai_idempotency/old", { expira_en_ms: NOW - 1 });
    db.docs.set("ai_idempotency/fresh", { expira_en_ms: NOW + 60_000 });
    db.docs.set("entitlements/expired", {
      tipo: "subscription",
      estado: "ACTIVA",
      fin_periodo_ms: NOW - 1,
    });
    db.docs.set("entitlements/grace-ended", {
      tipo: "subscription",
      estado: "EN_GRACIA",
      fin_periodo_ms: NOW - 5000,
    });
    db.docs.set("entitlements/active", {
      tipo: "subscription",
      estado: "ACTIVA",
      fin_periodo_ms: NOW + 86_400_000,
    });
    db.docs.set("entitlements/one-time", {
      tipo: "one_time",
      estado: "ACTIVA",
      fin_periodo_ms: 0,
    });

    const result = await runScheduled(env, deps);
    expect(result).toEqual({
      idempotencyDeleted: 1,
      entitlementsExpired: 2,
      voidedRevoked: 0,
      quotasPurged: 0,
      entitlementsPurged: 0,
      deletedAccountsPurged: 0,
    });
    expect(db.docs.has("ai_idempotency/old")).toBe(false);
    expect(db.docs.has("ai_idempotency/fresh")).toBe(true);
    expect(db.docs.get("entitlements/expired")?.estado).toBe("EXPIRADA");
    expect(db.docs.get("entitlements/grace-ended")?.estado).toBe("EXPIRADA");
    expect(db.docs.get("entitlements/active")?.estado).toBe("ACTIVA");
    expect(db.docs.get("entitlements/one-time")?.estado).toBe("ACTIVA");
  });

  it("revokes entitlements reported by Play voided purchases", async () => {
    const token = "purchase_token_voided_abcdefghijklmnop";
    const hash = await sha256Base64Url(token);
    db.docs.set(`entitlements/${hash}`, {
      token_hash: hash,
      tokenHash: hash,
      tipo: "one_time",
      producto: "finai_premium",
      productId: "finai_premium",
      estado: "ACTIVA",
      status: "active",
    });
    mock.voidedPurchases = [{ purchaseToken: token, orderId: "GPA.VOIDED" }];

    const result = await runScheduled(env, deps);
    expect(result.voidedRevoked).toBe(1);
    const ent = db.docs.get(`entitlements/${hash}`);
    expect(ent?.estado).toBe("REVOCADA");
    expect(ent?.status).toBe("revoked");
  });

  it("does not revoke an active subscription when a renewal is voided", async () => {
    const token = "purchase_token_sub_voided_abcdefghijklmnop";
    const hash = await sha256Base64Url(token);
    db.docs.set(`entitlements/${hash}`, {
      token_hash: hash,
      tipo: "subscription",
      estado: "ACTIVA",
      ai_incluida: true,
      fin_periodo_ms: NOW + 86_400_000,
    });
    mock.voidedPurchases = [{ purchaseToken: token }];
    mock.playSubscription = {
      subscriptionState: "SUBSCRIPTION_STATE_ACTIVE",
      startTime: "2026-12-08T12:00:00Z",
      lineItems: [{ productId: "finai_ai_150", expiryTime: "2027-01-08T12:00:00Z" }],
    };

    const result = await runScheduled(env, deps);
    expect(result.voidedRevoked).toBe(0);
    expect(db.docs.get(`entitlements/${hash}`)?.estado).toBe("ACTIVA");
  });

  it("revokes a subscription when Play no longer recognises it", async () => {
    const token = "purchase_token_sub_404_abcdefghijklmnop";
    const hash = await sha256Base64Url(token);
    db.docs.set(`entitlements/${hash}`, {
      token_hash: hash,
      tipo: "subscription",
      estado: "ACTIVA",
      ai_incluida: true,
      fin_periodo_ms: NOW + 86_400_000,
    });
    mock.voidedPurchases = [{ purchaseToken: token }];
    mock.playSubscription = null;
    const result = await runScheduled(env, deps);
    expect(result.voidedRevoked).toBe(1);
    expect(db.docs.get(`entitlements/${hash}`)?.estado).toBe("REVOCADA");
  });

  it("paginates voidedpurchases.list and revokes purchases from both pages", async () => {
    const tokenOne = "purchase_token_voided_page1_abcdefghijklmnop";
    const tokenTwo = "purchase_token_voided_page2_abcdefghijklmnop";
    for (const token of [tokenOne, tokenTwo]) {
      const hash = await sha256Base64Url(token);
      db.docs.set(`entitlements/${hash}`, {
        token_hash: hash,
        tipo: "one_time",
        estado: "ACTIVA",
        status: "active",
      });
    }
    mock.voidedResponses = new Map([
      [
        "0:",
        {
          voidedPurchases: [{ purchaseToken: tokenOne }],
          tokenPagination: { nextPageToken: "page-2" },
        },
      ],
      ["0:page-2", { voidedPurchases: [{ purchaseToken: tokenTwo }] }],
      ["1:", { voidedPurchases: [] }],
    ]);
    const result = await runScheduled(env, deps);
    expect(result.voidedRevoked).toBe(2);
    for (const token of [tokenOne, tokenTwo]) {
      const hash = await sha256Base64Url(token);
      expect(db.docs.get(`entitlements/${hash}`)?.estado).toBe("REVOCADA");
    }
  });

  it("paginates idempotency cleanup and purges old quotas and retained entitlements", async () => {
    for (let index = 0; index < 501; index++) {
      db.docs.set(`ai_idempotency/old-${index}`, { expira_en_ms: NOW - 1 });
    }
    db.docs.set("ai_quotas/old", { reinicia_en_ms: NOW - 61 * 86_400_000 });
    db.docs.set("ai_quotas/keep", { reinicia_en_ms: NOW - 10 * 86_400_000 });
    db.docs.set("entitlements/retained-old", { retener_hasta_ms: NOW - 1 });
    db.docs.set("entitlements/retained-keep", { retener_hasta_ms: NOW + 86_400_000 });
    db.docs.set("users/old-tombstone", { tombstone_hasta_ms: NOW - 1 });
    db.docs.set("users/fresh-tombstone", { tombstone_hasta_ms: NOW + 86_400_000 });
    db.docs.set("deleted_accounts/old", { tombstone_hasta_ms: NOW - 1 });
    db.docs.set("deleted_accounts/fresh", { tombstone_hasta_ms: NOW + 86_400_000 });

    const result = await runScheduled(env, deps);
    expect(result.idempotencyDeleted).toBe(501);
    expect(result.quotasPurged).toBe(1);
    expect(result.entitlementsPurged).toBe(1);
    expect(result.deletedAccountsPurged).toBe(1);
    expect(db.docs.has("ai_idempotency/old-500")).toBe(false);
    expect(db.docs.has("ai_quotas/old")).toBe(false);
    expect(db.docs.has("ai_quotas/keep")).toBe(true);
    expect(db.docs.has("entitlements/retained-old")).toBe(false);
    expect(db.docs.has("entitlements/retained-keep")).toBe(true);
    expect(db.docs.has("deleted_accounts/old")).toBe(false);
    expect(db.docs.has("deleted_accounts/fresh")).toBe(true);
    expect(db.docs.has("users/old-tombstone")).toBe(true);
  });
});
