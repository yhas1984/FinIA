import type { EntitlementDoc } from "./env";
import type { Firestore, QueryResult } from "./firestore";

function mapLegacyStatus(value: unknown): string {
  if (typeof value !== "string") return "INACTIVA";
  const normalized = value.trim().toLowerCase();
  if (normalized === "active" || normalized === "activa") return "ACTIVA";
  if (normalized === "revoked" || normalized === "revocada") return "REVOCADA";
  if (normalized === "expired" || normalized === "expirada") return "EXPIRADA";
  if (normalized === "replaced" || normalized === "reemplazada") return "REEMPLAZADA";
  return value;
}

/**
 * Reads both the new snake_case entitlement schema and the legacy camelCase
 * documents written by backend/billing (Cloud Run), so previous finai_premium
 * buyers keep their Pro access when they link the purchase to an account.
 */
export function normalizeEntitlement(data: Record<string, unknown> | null): EntitlementDoc | null {
  if (!data) return null;
  const raw = data;
  const tipo =
    raw.tipo === "subscription" || raw.tipo === "one_time"
      ? raw.tipo
      : raw.subscription_state_play !== undefined ||
          Number(raw.fin_periodo_ms) > 0 ||
          raw.base_plan_id !== undefined ||
          raw.ai_incluida === true
        ? "subscription"
        : "one_time";
  const updatedAt = raw.updated_at;
  const legacyUpdatedAt = raw.updatedAt;
  const updatedAtIso =
    typeof updatedAt === "string"
      ? updatedAt
      : typeof legacyUpdatedAt === "number"
        ? new Date(legacyUpdatedAt).toISOString().replace(/\.\d{3}Z$/, "Z")
        : "";
  return {
    ...(raw as unknown as EntitlementDoc),
    token_hash:
      typeof raw.token_hash === "string"
        ? raw.token_hash
        : typeof raw.tokenHash === "string"
          ? raw.tokenHash
          : "",
    uid: typeof raw.uid === "string" ? raw.uid : null,
    tipo,
    product_id:
      typeof raw.product_id === "string"
        ? raw.product_id
        : typeof raw.productId === "string"
          ? raw.productId
          : "",
    base_plan_id:
      typeof raw.base_plan_id === "string"
        ? raw.base_plan_id
        : typeof raw.basePlanId === "string"
          ? raw.basePlanId
          : null,
    estado:
      typeof raw.estado === "string" ? mapLegacyStatus(raw.estado) : mapLegacyStatus(raw.status),
    subscription_state_play:
      typeof raw.subscription_state_play === "string" ? raw.subscription_state_play : null,
    auto_renovacion: raw.auto_renovacion === true,
    inicio_ciclo_ms: Number(raw.inicio_ciclo_ms ?? 0),
    fin_periodo_ms: Number(raw.fin_periodo_ms ?? 0),
    periodo: typeof raw.periodo === "string" ? raw.periodo : null,
    fecha_reinicio_ms:
      typeof raw.fecha_reinicio_ms === "number" ? raw.fecha_reinicio_ms : null,
    ai_incluida: raw.ai_incluida === true,
    dispositivos: Array.isArray(raw.dispositivos)
      ? (raw.dispositivos as Array<{ id_hash: string; visto_en_ms: number }>)
      : [],
    created_at: typeof raw.created_at === "string" ? raw.created_at : "",
    updated_at: updatedAtIso,
  };
}

export function asEntitlement(data: Record<string, unknown> | null): EntitlementDoc | null {
  return normalizeEntitlement(data);
}

export function hasManagedAiAccess(ent: EntitlementDoc | null, nowMs: number): boolean {
  if (!ent || ent.tipo !== "subscription" || !ent.ai_incluida) return false;
  if (ent.estado === "ACTIVA" || ent.estado === "EN_GRACIA") {
    return Number(ent.fin_periodo_ms) > nowMs;
  }
  if (ent.estado === "CANCELADA_CON_ACCESO") return nowMs < ent.fin_periodo_ms;
  return false;
}

export function hasLegacyPro(ent: EntitlementDoc | null): boolean {
  return Boolean(ent && ent.tipo === "one_time" && ent.estado === "ACTIVA" && ent.ai_incluida === false);
}

export async function readEntitlement(
  firestore: Firestore,
  tokenHash: string,
): Promise<EntitlementDoc | null> {
  return normalizeEntitlement(await firestore.get(`entitlements/${tokenHash}`));
}

export async function entitlementsForUid(firestore: Firestore, uid: string): Promise<QueryResult[]> {
  return firestore.query("entitlements", { field: "uid", op: "==", value: uid }, 50);
}

export interface EntitlementSummary {
  hasProLegacy: boolean;
  subscriptionStatus: string | null;
}

export function summarizeEntitlements(results: QueryResult[], nowMs: number): EntitlementSummary {
  let hasProLegacy = false;
  let subscriptionStatus: string | null = null;
  for (const row of results) {
    const ent = normalizeEntitlement(row.data);
    if (!ent) continue;
    if (hasLegacyPro(ent)) hasProLegacy = true;
    if (ent.tipo === "subscription" && hasManagedAiAccess(ent, nowMs)) {
      subscriptionStatus = ent.estado;
    }
  }
  return { hasProLegacy, subscriptionStatus };
}
