import { assertActiveUser } from "./account-state";
import type { EntitlementDoc, IdempotencyDoc, QuotaDoc } from "./env";
import { ApiError } from "./errors";
import type { Firestore } from "./firestore";
import { LIMITS, quotaContext, quotaView, type PeriodInfo } from "./quota";
import { isoSeconds } from "./util";

export const IDEMPOTENCY_TTL_MS = 24 * 60 * 60 * 1000;
export const IDEMPOTENCY_LEASE_MS = 2 * 60 * 1000;

export function quotaPath(tokenHash: string, periodo: string): string {
  return `ai_quotas/${tokenHash}_${periodo}`;
}

export function idempotencyPath(key: string): string {
  return `ai_idempotency/${key}`;
}

export function buildQuotaDoc(
  ent: EntitlementDoc,
  tokenHash: string,
  period: PeriodInfo,
  used: { escaneos: number; consultas: number } = { escaneos: 0, consultas: 0 },
): QuotaDoc {
  return {
    token_hash: tokenHash,
    periodo: period.periodo,
    inicio_ms: period.inicioMs,
    reinicia_en_ms: period.reiniciaMs,
    escaneos_usados: Math.max(0, used.escaneos),
    escaneos_limite: LIMITS.escaneosMes,
    consultas_usadas: Math.max(0, used.consultas),
    consultas_limite: LIMITS.consultasMes,
    actualizado_en_ms: ent.updated_at ? Date.parse(ent.updated_at) || Date.now() : Date.now(),
  };
}

export async function readQuota(
  firestore: Firestore,
  tokenHash: string,
  periodo: string,
): Promise<QuotaDoc | null> {
  const data = await firestore.get(quotaPath(tokenHash, periodo));
  return data ? (data as unknown as QuotaDoc) : null;
}

export async function ensureQuota(
  firestore: Firestore,
  ent: EntitlementDoc,
  tokenHash: string,
  period: PeriodInfo,
): Promise<QuotaDoc> {
  const path = quotaPath(tokenHash, period.periodo);
  return firestore.runTransaction(async (tx) => {
    const existing = await tx.get(path);
    if (existing) return existing as unknown as QuotaDoc;
    const fresh = buildQuotaDoc(ent, tokenHash, period);
    tx.set(path, fresh as unknown as Record<string, unknown>);
    return fresh;
  });
}

export interface ReservationInput {
  key: string;
  uid: string;
  tokenHash: string;
  operation: "ocr" | "chat";
  requestHash: string;
  unidades: number;
  kind: "escaneos" | "consultas";
  period: PeriodInfo;
  ent: EntitlementDoc;
}

export type ReservationResult =
  | { kind: "reserved"; quota: QuotaDoc }
  | { kind: "replay"; status: number; headers: Record<string, string> };

function readUsed(quota: Record<string, unknown> | null, field: "escaneos_usados" | "consultas_usadas"): number {
  const value = Number(quota?.[field] ?? 0);
  return Number.isFinite(value) ? Math.max(0, value) : 0;
}

export async function reserveUnits(
  firestore: Firestore,
  input: ReservationInput,
): Promise<ReservationResult> {
  const quotaKey = quotaPath(input.tokenHash, input.period.periodo);
  const idemKey = idempotencyPath(input.key);

  return firestore.runTransaction(async (tx) => {
    await assertActiveUser(tx, input.uid);
    const idem = await tx.get(idemKey);
    let orphanLease = false;
    if (idem) {
      const doc = idem as unknown as IdempotencyDoc;
      if (doc.uid !== input.uid || doc.token_hash !== input.tokenHash) {
        throw new ApiError(409, "CONFLICTO_IDEMPOTENCIA", "La clave de idempotencia pertenece a otra cuenta.");
      }
      if (doc.recurso !== input.operation || doc.request_hash !== input.requestHash) {
        throw new ApiError(409, "CONFLICTO_IDEMPOTENCIA", "La clave de idempotencia ya se usó con otra petición.");
      }
      if (doc.estado === "en_vuelo") {
        const age = Date.now() - Number(doc.creado_en_ms ?? 0);
        if (age < IDEMPOTENCY_LEASE_MS) {
          throw new ApiError(409, "CONFLICTO_IDEMPOTENCIA", "Hay una petición simultánea en curso con esta clave.");
        }
        orphanLease = true;
      } else {
        const headers = doc.respuesta_headers ? (JSON.parse(doc.respuesta_headers) as Record<string, string>) : {};
        return {
          kind: "replay" as const,
          status: Number(doc.respuesta_status ?? 502),
          headers,
        };
      }
    }

    const existing = await tx.get(quotaKey);
    let escaneosUsados = readUsed(existing, "escaneos_usados");
    let consultasUsadas = readUsed(existing, "consultas_usadas");
    if (orphanLease && idem) {
      const orphan = idem as unknown as IdempotencyDoc;
      if (orphan.quota_path === quotaKey) {
        const units = Math.max(0, Number(orphan.unidades ?? 0));
        if (orphan.kind === "consultas" || input.kind === "consultas") {
          consultasUsadas = Math.max(0, consultasUsadas - units);
        } else {
          escaneosUsados = Math.max(0, escaneosUsados - units);
        }
      }
    }
    const used = input.kind === "escaneos" ? escaneosUsados : consultasUsadas;
    const limit = input.kind === "escaneos" ? LIMITS.escaneosMes : LIMITS.consultasMes;

    if (used + input.unidades > limit) {
      throw new ApiError(429, "CUOTA_AGOTADA", "Has agotado la cuota de IA de este periodo.", {
        context: quotaContext(input.period, escaneosUsados, consultasUsadas),
      });
    }

    const next: QuotaDoc = {
      token_hash: input.tokenHash,
      periodo: input.period.periodo,
      inicio_ms: input.period.inicioMs,
      reinicia_en_ms: input.period.reiniciaMs,
      escaneos_usados: escaneosUsados + (input.kind === "escaneos" ? input.unidades : 0),
      escaneos_limite: LIMITS.escaneosMes,
      consultas_usadas: consultasUsadas + (input.kind === "consultas" ? input.unidades : 0),
      consultas_limite: LIMITS.consultasMes,
      actualizado_en_ms: Date.now(),
    };
    const idemDoc: IdempotencyDoc = {
      idempotency_key: input.key,
      uid: input.uid,
      token_hash: input.tokenHash,
      recurso: input.operation,
      unidades: input.unidades,
      estado: "en_vuelo",
      request_hash: input.requestHash,
      expira_en_ms: Date.now() + IDEMPOTENCY_TTL_MS,
      creado_en_ms: Date.now(),
      quota_path: quotaKey,
      periodo: input.period.periodo,
      kind: input.kind,
    };

    tx.set(quotaKey, next as unknown as Record<string, unknown>);
    tx.set(idemKey, idemDoc as unknown as Record<string, unknown>, { createOnly: !idem });
    return { kind: "reserved" as const, quota: next };
  });
}

export async function completeReservation(
  firestore: Firestore,
  key: string,
  status: number,
  headers: Record<string, string>,
): Promise<void> {
  const path = idempotencyPath(key);
  await firestore.runTransaction(async (tx) => {
    const idem = await tx.get(path);
    if (!idem) return;
    tx.set(path, {
      ...idem,
      estado: "completado",
      respuesta_status: status,
      respuesta_headers: JSON.stringify(headers),
      completado_en_ms: Date.now(),
    });
  });
}

export async function refundReservation(
  firestore: Firestore,
  input: { key: string; tokenHash: string; period: PeriodInfo; kind: "escaneos" | "consultas"; unidades: number; status: number; headers: Record<string, string> },
): Promise<void> {
  const quotaKey = quotaPath(input.tokenHash, input.period.periodo);
  const idemKey = idempotencyPath(input.key);
  await firestore.runTransaction(async (tx) => {
    const quota = await tx.get(quotaKey);
    if (quota) {
      const used = readUsed(quota, input.kind === "escaneos" ? "escaneos_usados" : "consultas_usadas");
      const field = input.kind === "escaneos" ? "escaneos_usados" : "consultas_usadas";
      tx.set(quotaKey, {
        ...quota,
        [field]: Math.max(0, used - input.unidades),
        actualizado_en_ms: Date.now(),
      });
    }
    const idem = await tx.get(idemKey);
    if (idem) {
      tx.set(idemKey, {
        ...idem,
        estado: "completado",
        respuesta_status: input.status,
        respuesta_headers: JSON.stringify(input.headers),
        completado_en_ms: Date.now(),
      });
    }
  });
}

export function quotaPayload(quota: QuotaDoc) {
  const view = quotaView(quota.escaneos_usados, quota.consultas_usadas);
  return {
    cuota_restante: { escaneos: view.escaneosRestantes, consultas: view.consultasRestantes },
    cuota_usada: { escaneos: quota.escaneos_usados, consultas: quota.consultas_usadas },
    aviso_80_por_ciento: view.aviso80,
    fecha_reinicio: isoSeconds(quota.reinicia_en_ms),
  };
}
