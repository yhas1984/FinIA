import type { Deps } from "./deps";
import type { Env } from "./env";
import { normalizeEntitlement } from "./entitlements";
import {
  GoogleApiError,
  playGetSubscription,
  playListVoidedPurchases,
  type VoidedPurchase,
} from "./google";
import { isoSeconds, sha256Base64Url } from "./util";

export interface ScheduledResult {
  idempotencyDeleted: number;
  entitlementsExpired: number;
  voidedRevoked: number;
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

  const updates: Array<{ path: string; data: Record<string, unknown> }> = [];
  const seen = new Set<string>();
  for (const purchase of voided) {
    if (!purchase.purchaseToken) continue;
    if (seen.size >= 20) break;
    const hash = await sha256Base64Url(purchase.purchaseToken);
    if (seen.has(hash)) continue;
    seen.add(hash);
    const raw = await deps.firestore.get(`entitlements/${hash}`);
    const ent = normalizeEntitlement(raw);
    if (!raw || !ent) continue;
    if (ent.estado === "REVOCADA" || raw.status === "revoked") continue;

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
        if (error instanceof GoogleApiError) continue;
        throw error;
      }
    }

    updates.push({
      path: `entitlements/${hash}`,
      data: {
        ...raw,
        estado,
        // Legacy field for backend/billing reconciliation.
        status,
        updated_at: isoSeconds(nowMs),
        updatedAt: nowMs,
      },
    });
  }
  await deps.firestore.batchSet(updates);
  return updates.length;
}

export async function runScheduled(env: Env, deps: Deps): Promise<ScheduledResult> {
  const nowMs = deps.now();
  const stale = await deps.firestore.query(
    "ai_idempotency",
    { field: "expira_en_ms", op: "<", value: nowMs },
    500,
  );
  await deps.firestore.batchDelete(stale.map((row) => row.path));

  const subscriptions = await deps.firestore.query(
    "entitlements",
    { field: "tipo", op: "==", value: "subscription" },
    200,
  );
  const toExpire = subscriptions.filter((row) => {
    const estado = row.data.estado;
    const fin = Number(row.data.fin_periodo_ms ?? 0);
    const activeLike =
      estado === "ACTIVA" || estado === "EN_GRACIA" || estado === "CANCELADA_CON_ACCESO";
    return activeLike && fin > 0 && fin < nowMs;
  });
  await deps.firestore.batchSet(
    toExpire.map((row) => ({
      path: row.path,
      data: {
        ...row.data,
        estado: "EXPIRADA",
        updated_at: isoSeconds(nowMs),
      },
    })),
  );

  const voidedRevoked = await reconcileVoidedPurchases(env, deps, nowMs);

  return {
    idempotencyDeleted: stale.length,
    entitlementsExpired: toExpire.length,
    voidedRevoked,
  };
}
