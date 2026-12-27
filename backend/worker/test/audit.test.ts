import { it, expect, beforeAll } from "vitest";
import { runScheduled } from "../src/cron";
import { handleRequest } from "../src/index";
import { deletedAccountPath } from "../src/account-state";
import { sha256Base64Url } from "../src/util";
import { computePeriod } from "../src/quota";
import {
  makeKeys, makeEnv, makeDeps, MemoryFirestore, MockFetch, NOW, request, signFirebaseToken,
  productPurchase, subscriptionPlay, jsonBody, type TestKeys,
} from "./helpers";

let keys: TestKeys;
beforeAll(async () => { keys = await makeKeys(); });
async function fixture() {
  const env = makeEnv({ GOOGLE_SERVICE_ACCOUNT_JSON: keys.serviceAccountJson });
  const db = new MemoryFirestore();
  const mock = new MockFetch({ keys, env, now: () => NOW });
  const deps = makeDeps(env, db, mock);
  const remove = async (expected = 200) => {
    const token = await signFirebaseToken(env, keys, { uid: "old" });
    const result = await handleRequest(request("/v2/account", { method: "DELETE", token }), env, deps);
    expect(result.status).toBe(expected);
  };
  return { env, db, mock, deps, remove };
}

it("does not restore the personal fields of an erased account during expiry", async () => {
  const { env, db, deps, remove } = await fixture();
  const path = "entitlements/test";
  db.docs.set(path, {
    tipo: "subscription", uid: "old", estado: "ACTIVA", fin_periodo_ms: NOW - 1,
    dispositivos: [{ id_hash: "a", visto_en_ms: NOW }],
  });
  const query = db.query.bind(db);
  let interrupted = false;
  db.query = async (collection, filter, limit, offset) => {
    const snapshot = await query(collection, filter, limit, offset);
    if (!interrupted && collection === "entitlements" && filter.field === "tipo") {
      interrupted = true;
      await remove();
      expect(db.docs.get(path)?.uid).toBeUndefined();
    }
    return snapshot;
  };
  await runScheduled(env, deps);
  expect(interrupted).toBe(true);
  expect(db.docs.get(path)?.uid).toBeUndefined();
});

it.each(["subs", "inapp"])("keeps restored %s purchases after the old retention deadline", async kind => {
  const { env, db, deps, mock, remove } = await fixture();
  mock.playProduct = productPurchase();
  mock.playSubscription = subscriptionPlay();
  const purchase = {
    package_name: "com.gastos.ingresos",
    product_type: kind,
    product_id: kind === "subs" ? "finai_ai_150" : "finai_premium",
    base_plan_id: kind === "subs" ? "mensual" : undefined,
    purchase_token: "purchase_token_local_fixture_0001",
  };
  for (const uid of ["old", "new"]) {
    const token = await signFirebaseToken(env, keys, { uid });
    const result = await handleRequest(request("/v2/subscriptions/verify", {
      method: "POST", token, headers: { "x-device-instance-id": "device-0001" },
      ...jsonBody(purchase),
    }), env, deps);
    expect(result.status).toBe(200);
    if (uid === "old") await remove();
  }
  const path = [...db.docs.keys()].find(p => p.startsWith("entitlements/"))!;
  expect(db.docs.get(path)?.uid).toBe("new");
  expect(db.docs.get(path)?.retener_hasta_ms).toBeUndefined();
  await runScheduled(env, { ...deps, now: () => NOW + 5 * 365 * 86400000 + 1 });
  expect(db.docs.get(path)?.uid).toBe("new");
});

it("keeps the active monthly quota in the third subscription year", () => {
  const period = computePeriod(Date.UTC(2024, 0, 8), Date.UTC(2027, 0, 8), Date.UTC(2026, 1, 9), true);
  expect(period.periodo).toBe("2026-02-08_2026-03-08");
});

it.each([499, 500, 501])("removes links from %i recent AI operations", async count => {
  const { db, remove } = await fixture();
  for (let i = 0; i < count; i++) db.docs.set("ai_idempotency/" + i, { uid: "old", expira_en_ms: NOW + 1000 });
  db.docs.set("ai_idempotency/other", { uid: "unrelated" });
  await remove();
  expect([...db.docs.values()].filter(x => x.uid === "old")).toHaveLength(0);
  expect(db.docs.get("ai_idempotency/other")?.uid).toBe("unrelated");
});

it("does not reattach the uid if deletion finishes while Play is verifying a purchase", async () => {
  const { env, db, deps, mock, remove } = await fixture();
  mock.playProduct = productPurchase();
  const token = await signFirebaseToken(env, keys, { uid: "old" });
  const originalFetch = deps.fetch;
  let erased = false;
  deps.fetch = async (input, init) => {
    if (String(input).includes("/purchases/products/")) {
      await remove();
      erased = true;
    }
    return originalFetch(input, init);
  };
  const response = await handleRequest(request("/v2/subscriptions/verify", {
    method: "POST", token, headers: { "x-device-instance-id": "device-0001" },
    ...jsonBody({ product_type: "inapp", product_id: "finai_premium", purchase_token: "purchase_token_local_fixture_0002" }),
  }), env, deps);
  expect(erased).toBe(true);
  expect(response.status).toBe(403);
  expect(db.docs.has("users/old")).toBe(false);
  expect([...db.docs.values()].some(d => d.uid === "old")).toBe(false);
});

it("resumes a deletion interrupted after the first page", async () => {
  const { db, remove } = await fixture();
  for (let i = 0; i < 501; i++) db.docs.set("ai_idempotency/" + i, { uid: "old" });
  const query = db.query.bind(db);
  let page = 0;
  db.query = async (collection, filter, limit, offset) => {
    if (collection === "ai_idempotency" && ++page === 2) throw new Error("interrupted");
    return query(collection, filter, limit, offset);
  };
  await remove(500);
  expect([...db.docs.values()].filter(x => x.uid === "old")).toHaveLength(251);
  expect(db.docs.has(await deletedAccountPath("old"))).toBe(true);
  await remove();
  expect([...db.docs.values()].filter(x => x.uid === "old")).toHaveLength(0);
});

it("does not expire a subscription renewed after the scan", async () => {
  const { env, db, deps } = await fixture();
  const path = "entitlements/renewed";
  const expired = { tipo: "subscription", estado: "ACTIVA", uid: "old", fin_periodo_ms: NOW - 1 };
  const renewed = { ...expired, fin_periodo_ms: NOW + 1000 };
  db.docs.set(path, expired);
  const query = db.query.bind(db);
  db.query = async (collection, filter, limit, offset) => {
    const result = await query(collection, filter, limit, offset);
    if (collection === "entitlements" && filter.field === "tipo") db.docs.set(path, renewed);
    return result;
  };
  expect((await runScheduled(env, deps)).entitlementsExpired).toBe(0);
  expect(db.docs.get(path)).toEqual(renewed);
});

it("does not restore a deleted owner during reconciliation of voided purchases", async () => {
  const { env, db, deps, mock, remove } = await fixture();
  const purchaseToken = "purchase_token_voided_local_fixture";
  const hash = await sha256Base64Url(purchaseToken);
  const path = "entitlements/" + hash;
  db.docs.set(path, { uid: "old", token_hash: hash, tipo: "one_time", estado: "ACTIVA" });
  mock.voidedPurchases = [{ purchaseToken }];
  const read = db.getMany.bind(db);
  let interrupted = false;
  db.getMany = async paths => {
    const rows = await read(paths);
    if (!interrupted && paths.includes(path)) {
      interrupted = true;
      await remove();
    }
    return rows;
  };
  await runScheduled(env, deps);
  expect(interrupted).toBe(true);
  expect(db.docs.get(path)?.uid).toBeUndefined();
  expect(db.docs.get(path)?.retener_hasta_ms).toBeGreaterThan(NOW);
});

it("repairs a legacy linked purchase when its old retention deadline passes", async () => {
  const { env, db, deps } = await fixture();
  const path = "entitlements/restored";
  db.docs.set(path, { uid: "new", tipo: "one_time", estado: "ACTIVA", retener_hasta_ms: NOW - 1 });
  expect((await runScheduled(env, deps)).entitlementsPurged).toBe(0);
  expect(db.docs.get(path)).toEqual({ uid: "new", tipo: "one_time", estado: "ACTIVA" });
});

it.each([
  [Date.UTC(2024, 1, 29), "2024-02-29_2024-03-31"],
  [Date.UTC(2025, 1, 28), "2025-02-28_2025-03-31"],
  [Date.UTC(2026, 0, 31) - 1, "2025-12-31_2026-01-31"],
  [Date.UTC(2026, 0, 31), "2026-01-31_2026-02-28"],
  [Date.UTC(2027, 0, 31), "2027-01-31_2027-02-12"],
] as const)("preserves the billing day and expiry at %i", (now, period) => {
  const result = computePeriod(Date.UTC(2024, 0, 31), Date.UTC(2027, 1, 12), now, true);
  expect(result.periodo).toBe(period);
  expect(result.inicioMs).toBeLessThanOrEqual(now);
  expect(result.reiniciaMs).toBeGreaterThan(now);
});
