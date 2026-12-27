import type { Deps } from "./deps";
import type { Env } from "./env";
import { normalizeEntitlement } from "./entitlements";
import {
  GoogleApiError,
  playGetSubscription,
  playListVoidedPurchases,
  type VoidedPurchase,
} from "./google";
import type { QueryFilter, QueryResult } from "./firestore";
import { isoSeconds, sha256Base64Url } from "./util";

const PAGE_SIZE = 500;
const MAX_PAGES = 20;

export interface ScheduledResult {
  idempotencyDeleted: number;
  entitlementsExpired: number;
  voidedRevoked: number;
  quotasPurged: number;
  entitlementsPurged: number;
  deletedAccountsPurged: number;
}

async function deleteAll(
  deps: Deps,
  collection: string,
  filter: QueryFilter,
): Promise<number> {
  let total = 0;
  for (let page = 0; page < MAX_PAGES; page++) {
    const rows = await deps.firestore.query(collection, filter, PAGE_SIZE);
    if (rows.length === 0) break;
    await deps.firestore.batchDelete(rows.map((row) => row.path));
    total += rows.length;
    if (rows.length < PAGE_SIZE) break;
  }
  return total;
}

async function collectAll(
  deps: Deps,
  collection: string,
  filter: QueryFilter,
): Promise<QueryResult[]> {
  const rows: QueryResult[] = [];
  let offset = 0;
  for (let page = 0; page < MAX_PAGES; page++) {
    const batch = await deps.firestore.query(collection, filter, PAGE_SIZE, offset);
    rows.push(...batch);
    if (batch.length < PAGE_SIZE) break;
    offset += PAGE_SIZE;
  }
  return rows;
}

// Read again under a transaction. The original scan may predate a deletion,
// renewal or change of ownership. Never write the scanned document back.
async function updatePurchases(
  deps: Deps,
  rows: QueryResult[],
  patch: (row: QueryResult, current: QueryResult["data"]) => Record<string, unknown> | null,
): Promise<number> {
  let total = 0;
  for (let offset = 0; offset < rows.length; offset += PAGE_SIZE) {
    const chunk = rows.slice(offset, offset + PAGE_SIZE);
    total += await deps.firestore.runTransaction(async tx => {
      const documents = await tx.getMany(chunk.map(row => row.path));
      let changed = 0;
      chunk.forEach((row, i) => {
        const current = documents[i];
        if (!current || current.uid !== row.data.uid || current.vinculado_uid !== row.data.vinculado_uid) return;
        if (current.retener_hasta_ms != null && !current.uid && !current.vinculado_uid) return;
        const changes = patch(row, current);
        if (!changes) return;
        const updated = { ...current, ...changes };
        delete updated.retener_hasta_ms;
        tx.set(row.path, updated);
        changed++;
      });
      return changed;
    });
  }
  return total;
}

async function purgeRetained(deps: Deps, nowMs: number): Promise<number> {
  let total = 0;
  for (let page = 0; page < MAX_PAGES; page++) {
    const result = await deps.firestore.runTransaction(async tx => {
      const rows = await tx.query("entitlements", {
        field: "retener_hasta_ms", op: "<", value: nowMs,
      }, PAGE_SIZE);
      let deleted = 0;
      for (const { path, data } of rows) {
        if (data.uid || data.vinculado_uid) {
          // Repair old purchases restored before the retention flag was cleared.
          delete data.retener_hasta_ms;
          tx.set(path, data);
        } else {
          tx.delete(path);
          deleted++;
        }
      }
      return { size: rows.length, deleted };
    });
    total += result.deleted;
    if (result.size < PAGE_SIZE) break;
  }
  return total;
}

async function reconcileVoidedPurchases(env: Env, deps: Deps, nowMs: number): Promise<number> {
  if (!env.PLAY_PACKAGE_NAME) return 0;
  const startMs = nowMs - 30 * 24 * 60 * 60 * 1000;
  const voided: VoidedPurchase[] = [];
  for (const type of [0, 1] as const) {
    try {
      const rows = await playListVoidedPurchases(
        env,
        deps.fetch,
        env.PLAY_PACKAGE_NAME,
        startMs,
        nowMs,
        type,
      );
      voided.push(...rows);
    } catch (error) {
      // A Play outage must not abort the quota/idempotency cleanup.
      if (!(error instanceof GoogleApiError)) throw error;
    }
  }

  const byHash = new Map<string, VoidedPurchase>();
  for (const purchase of voided) {
    if (!purchase.purchaseToken) continue;
    const hash = await sha256Base64Url(purchase.purchaseToken);
    if (!byHash.has(hash)) byHash.set(hash, purchase);
  }

  const updates: QueryResult[] = [];
  const decisions = new Map<string, { estado: string; status: string }>();
  const hashes = [...byHash.keys()];
  for (let offset = 0; offset < hashes.length; offset += PAGE_SIZE) {
    const chunk = hashes.slice(offset, offset + PAGE_SIZE);
    const documents = await deps.firestore.getMany(
      chunk.map((hash) => `entitlements/${hash}`),
    );
    for (let index = 0; index < chunk.length; index++) {
      const hash = chunk[index];
      const raw = documents[index];
      const ent = normalizeEntitlement(raw);
      if (!raw || !ent) continue;
      if (ent.estado === "REVOCADA" || raw.status === "revoked") continue;
      const purchase = byHash.get(hash) as VoidedPurchase;
      if (!purchase.purchaseToken) continue;

      let estado = "REVOCADA";
      let status = "revoked";
      if (ent.tipo === "subscription") {
        // A refund of one renewal does not cancel an active subscription: check
        // Play before revoking, and never revoke on a transient API failure.
        try {
          const play = await playGetSubscription(
            env,
            deps.fetch,
            env.PLAY_PACKAGE_NAME,
            purchase.purchaseToken,
          );
          const expiryMs = Date.parse(play.lineItems?.[0]?.expiryTime ?? "");
          const state = play.subscriptionState;
          if (
            state === "SUBSCRIPTION_STATE_ACTIVE" ||
            state === "SUBSCRIPTION_STATE_IN_GRACE_PERIOD"
          ) {
            continue;
          }
          if (
            state === "SUBSCRIPTION_STATE_CANCELED" &&
            Number.isFinite(expiryMs) &&
            expiryMs > nowMs
          ) {
            estado = "CANCELADA_CON_ACCESO";
            status = "active";
          } else if (
            state === "SUBSCRIPTION_STATE_CANCELED" ||
            state === "SUBSCRIPTION_STATE_EXPIRED"
          ) {
            estado = "EXPIRADA";
            status = "expired";
          }
        } catch (error) {
          if (!(error instanceof GoogleApiError)) throw error;
          if (error.status !== 400 && error.status !== 404) continue;
          // Play no longer knows the purchase: revoke instead of retrying forever.
        }
      }

      const path = `entitlements/${hash}`;
      updates.push({ path, data: raw });
      decisions.set(path, { estado, status });
    }
  }
  return updatePurchases(deps, updates, (row, current) => {
    if (current.updated_at !== row.data.updated_at || current.updatedAt !== row.data.updatedAt ||
        current.estado !== row.data.estado || current.status !== row.data.status ||
        current.fin_periodo_ms !== row.data.fin_periodo_ms) return null;
    return { ...decisions.get(row.path), updated_at: isoSeconds(nowMs), updatedAt: nowMs };
  });
}

export async function runScheduled(env: Env, deps: Deps): Promise<ScheduledResult> {
  const nowMs = deps.now();
  const idempotencyDeleted = await deleteAll(deps, "ai_idempotency", {
    field: "expira_en_ms",
    op: "<",
    value: nowMs,
  });

  const subscriptions = await collectAll(deps, "entitlements", {
    field: "tipo",
    op: "==",
    value: "subscription",
  });
  const expired = (data: QueryResult["data"]) =>
    ["ACTIVA", "EN_GRACIA", "CANCELADA_CON_ACCESO"].includes(String(data.estado)) &&
    data.tipo === "subscription" && Number(data.fin_periodo_ms) > 0 && Number(data.fin_periodo_ms) < nowMs;
  const entitlementsExpired = await updatePurchases(
    deps, subscriptions.filter(row => expired(row.data)),
    (_, current) => expired(current) ? { estado: "EXPIRADA", updated_at: isoSeconds(nowMs) } : null,
  );

  const voidedRevoked = await reconcileVoidedPurchases(env, deps, nowMs);

  const quotasPurged = await deleteAll(deps, "ai_quotas", {
    field: "reinicia_en_ms",
    op: "<",
    value: nowMs - 60 * 24 * 60 * 60 * 1000,
  });
  const entitlementsPurged = await purgeRetained(deps, nowMs);
  const deletedAccountsPurged = await deleteAll(deps, "deleted_accounts", {
    field: "tombstone_hasta_ms",
    op: "<",
    value: nowMs,
  });

  return {
    idempotencyDeleted,
    entitlementsExpired,
    voidedRevoked,
    quotasPurged,
    entitlementsPurged,
    deletedAccountsPurged,
  };
}
