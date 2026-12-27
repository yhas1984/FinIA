import type { Deps } from "./deps";
import type { Env, FirebaseUser } from "./env";
import {
  deletedAccountPath,
  isDeletedProfile,
} from "./account-state";
import { entitlementsForUid, normalizeEntitlement, summarizeEntitlements } from "./entitlements";
import { ApiError } from "./errors";
import { requireFirebaseUser } from "./auth";
import { deleteFirebaseAuthUser, GoogleApiError } from "./google";
import { checkRateLimit } from "./rate-limit";
import { isPlainObject, isoSeconds, jsonResponse, parseJsonBody, readLimitedText } from "./util";

const FIVE_YEARS_MS = 5 * 365 * 24 * 60 * 60 * 1000;
const PENDING_TOMBSTONE_MS = 30 * 24 * 60 * 60 * 1000;
const CONFIRMED_TOMBSTONE_MS = 48 * 60 * 60 * 1000;

interface ProfileDoc {
  uid: string;
  email: string | null;
  auth_providers: string[];
  profile_type: "particular" | "autonomo" | null;
  created_at: string;
  updated_at: string;
}

function profileFromDoc(doc: Record<string, unknown>, user: FirebaseUser): ProfileDoc {
  return {
    uid: typeof doc.uid === "string" ? doc.uid : user.uid,
    email: typeof doc.email === "string" ? doc.email : user.email,
    auth_providers: Array.isArray(doc.auth_providers)
      ? (doc.auth_providers.filter((item) => typeof item === "string") as string[])
      : user.providers,
    profile_type:
      doc.profile_type === "particular" || doc.profile_type === "autonomo" ? doc.profile_type : null,
    created_at: typeof doc.created_at === "string" ? doc.created_at : isoSeconds(Date.now()),
    updated_at: typeof doc.updated_at === "string" ? doc.updated_at : isoSeconds(Date.now()),
  };
}

async function profilePayload(deps: Deps, user: FirebaseUser, doc: ProfileDoc) {
  const entitlements = await entitlementsForUid(deps.firestore, user.uid);
  const summary = summarizeEntitlements(entitlements, deps.now());
  return {
    ok: true,
    uid: doc.uid,
    email: doc.email,
    auth_providers: doc.auth_providers,
    profile_type: doc.profile_type,
    has_pro_legacy: summary.hasProLegacy,
    subscription_status: summary.subscriptionStatus,
    created_at: doc.created_at,
    updated_at: doc.updated_at,
  };
}

export async function getProfile(request: Request, env: Env, deps: Deps): Promise<Response> {
  const user = await requireFirebaseUser(request, env, deps);
  checkRateLimit(user.uid, env, deps.now());
  const tombstonePath = await deletedAccountPath(user.uid);
  if (isDeletedProfile(await deps.firestore.get(tombstonePath))) {
    throw new ApiError(410, "CUENTA_ELIMINADA", "Esta cuenta fue eliminada.");
  }
  const path = `users/${user.uid}`;
  let current = await deps.firestore.get(path);
  if (isDeletedProfile(current)) {
    // Legacy tombstone written by c478a45 inside users/{uid}: never expose it as a profile.
    throw new ApiError(410, "CUENTA_ELIMINADA", "Esta cuenta fue eliminada.");
  }
  if (!current) {
    const nowIso = isoSeconds(deps.now());
    const fresh: ProfileDoc = {
      uid: user.uid,
      email: user.email,
      auth_providers: user.providers,
      profile_type: null,
      created_at: nowIso,
      updated_at: nowIso,
    };
    current = await deps.firestore.runTransaction(async (tx) => {
      if (isDeletedProfile(await tx.get(tombstonePath))) {
        throw new ApiError(410, "CUENTA_ELIMINADA", "Esta cuenta fue eliminada.");
      }
      const existing = await tx.get(path);
      if (isDeletedProfile(existing)) {
        throw new ApiError(410, "CUENTA_ELIMINADA", "Esta cuenta fue eliminada.");
      }
      if (existing) return existing;
      tx.set(path, fresh as unknown as Record<string, unknown>);
      return fresh as unknown as Record<string, unknown>;
    });
  }
  return jsonResponse(await profilePayload(deps, user, profileFromDoc(current, user)));
}

export async function putProfile(request: Request, env: Env, deps: Deps): Promise<Response> {
  const user = await requireFirebaseUser(request, env, deps);
  checkRateLimit(user.uid, env, deps.now());
  const raw = await readLimitedText(request, 8 * 1024);
  const body = parseJsonBody(raw);
  if (!isPlainObject(body)) {
    throw new ApiError(400, "ENTRADA_INVALIDA", "El cuerpo debe ser un objeto JSON.");
  }
  const profileType = body.profile_type;
  if (profileType !== "particular" && profileType !== "autonomo") {
    throw new ApiError(400, "ENTRADA_INVALIDA", "profile_type debe ser 'particular' o 'autonomo'.");
  }

  const path = `users/${user.uid}`;
  const tombstonePath = await deletedAccountPath(user.uid);
  if (isDeletedProfile(await deps.firestore.get(tombstonePath))) {
    throw new ApiError(410, "CUENTA_ELIMINADA", "Esta cuenta fue eliminada.");
  }
  const nowIso = isoSeconds(deps.now());
  const saved = await deps.firestore.runTransaction(async (tx) => {
    if (isDeletedProfile(await tx.get(tombstonePath))) {
      throw new ApiError(410, "CUENTA_ELIMINADA", "Esta cuenta fue eliminada.");
    }
    const existing = await tx.get(path);
    if (isDeletedProfile(existing)) {
      throw new ApiError(410, "CUENTA_ELIMINADA", "Esta cuenta fue eliminada.");
    }
    const next: ProfileDoc = existing
      ? {
          ...profileFromDoc(existing, user),
          email: user.email,
          auth_providers: user.providers,
          profile_type: profileType,
          updated_at: nowIso,
        }
      : {
          uid: user.uid,
          email: user.email,
          auth_providers: user.providers,
          profile_type: profileType,
          created_at: nowIso,
          updated_at: nowIso,
        };
    tx.set(path, next as unknown as Record<string, unknown>);
    return next;
  });
  return jsonResponse(await profilePayload(deps, user, saved));
}

export async function deleteAccount(request: Request, env: Env, deps: Deps): Promise<Response> {
  const user = await requireFirebaseUser(request, env, deps);
  checkRateLimit(user.uid, env, deps.now());
  const nowSec = Math.floor(deps.now() / 1000);
  if (user.authTime === null || nowSec - user.authTime > 300) {
    throw new ApiError(401, "REAUTH_REQUIRED", "Vuelve a iniciar sesión para confirmar el borrado.");
  }

  const nowMs = deps.now();
  const nowIso = isoSeconds(nowMs);
  const tombstonePath = await deletedAccountPath(user.uid);
  await deps.firestore.runTransaction(async (tx) => {
    // Hash-only tombstone: no uid/email/provider stays in clear after deletion.
    tx.set(tombstonePath, {
      deleted_at: nowIso,
      updated_at: nowIso,
      tombstone_hasta_ms: nowMs + PENDING_TOMBSTONE_MS,
    });
    tx.delete(`users/${user.uid}`);
  });

  // Block new links first. Every committed page drops its uid, so a retry
  // naturally resumes at the first remaining row, even after an interruption.
  const pageSize = 250;
  for (const collection of ["entitlements", "ai_quotas", "ai_idempotency"]) {
    let count: number;
    do {
      count = await deps.firestore.runTransaction(async (tx) => {
        const rows = await tx.query(collection, { field: "uid", op: "==", value: user.uid }, pageSize);
        for (const row of rows) {
          if (collection === "entitlements") {
            const ent = normalizeEntitlement(row.data);
            tx.set(row.path, {
              token_hash: ent?.token_hash || row.path.split("/").pop() || "",
              product_id: ent?.product_id ?? "",
              tipo: ent?.tipo ?? "one_time",
              estado: ent?.estado ?? "INACTIVA",
              created_at: ent?.created_at || nowIso,
              updated_at: nowIso,
              retener_hasta_ms: nowMs + FIVE_YEARS_MS,
            });
          } else {
            const rest = { ...row.data };
            delete rest.uid;
            tx.set(row.path, rest);
          }
        }
        return rows.length;
      });
    } while (count === pageSize);
  }

  try {
    await deleteFirebaseAuthUser(env, deps.fetch, user.uid);
  } catch (error) {
    if (error instanceof GoogleApiError) {
      throw new ApiError(
        502,
        "ERROR_INTERNO",
        "La cuenta quedó marcada para borrado, pero Firebase Auth no confirmó el borrado. Reintenta.",
      );
    }
    throw error;
  }

  // Auth is confirmed: shrink the revocation tombstone from the 30-day retry
  // window to 48 h. If this best-effort update fails, the longer window is safe.
  try {
    await deps.firestore.runTransaction(async (tx) => {
      const current = await tx.get(tombstonePath);
      if (current) {
        tx.set(tombstonePath, {
          ...current,
          updated_at: nowIso,
          tombstone_hasta_ms: nowMs + CONFIRMED_TOMBSTONE_MS,
        });
      }
    });
  } catch {
    // Keep the pending 30-day tombstone; the account is already deleted in Auth.
  }

  return jsonResponse({ ok: true, status: "deleted" });
}
