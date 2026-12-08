import type { Deps } from "./deps";
import type { Env, FirebaseUser } from "./env";
import { entitlementsForUid, summarizeEntitlements } from "./entitlements";
import { ApiError } from "./errors";
import { requireFirebaseUser } from "./auth";
import { deleteFirebaseAuthUser, GoogleApiError } from "./google";
import { isPlainObject, isoSeconds, jsonResponse, parseJsonBody } from "./util";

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
  const path = `users/${user.uid}`;
  let current = await deps.firestore.get(path);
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
      const existing = await tx.get(path);
      if (existing) return existing;
      tx.set(path, fresh as unknown as Record<string, unknown>);
      return fresh as unknown as Record<string, unknown>;
    });
  }
  return jsonResponse(await profilePayload(deps, user, profileFromDoc(current, user)));
}

export async function putProfile(request: Request, env: Env, deps: Deps): Promise<Response> {
  const user = await requireFirebaseUser(request, env, deps);
  const raw = await request.text();
  const body = parseJsonBody(raw);
  if (!isPlainObject(body)) {
    throw new ApiError(400, "ENTRADA_INVALIDA", "El cuerpo debe ser un objeto JSON.");
  }
  const profileType = body.profile_type;
  if (profileType !== "particular" && profileType !== "autonomo") {
    throw new ApiError(400, "ENTRADA_INVALIDA", "profile_type debe ser 'particular' o 'autonomo'.");
  }

  const path = `users/${user.uid}`;
  const nowIso = isoSeconds(deps.now());
  const saved = await deps.firestore.runTransaction(async (tx) => {
    const existing = await tx.get(path);
    const next: ProfileDoc = existing
      ? {
          ...profileFromDoc(existing, user),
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
  const nowSec = Math.floor(deps.now() / 1000);
  if (user.authTime === null || nowSec - user.authTime > 300) {
    throw new ApiError(401, "REAUTH_REQUIRED", "Vuelve a iniciar sesión para confirmar el borrado.");
  }

  const nowIso = isoSeconds(deps.now());
  await deps.firestore.runTransaction(async (tx) => {
    const linked = await tx.query("entitlements", { field: "uid", op: "==", value: user.uid }, 500);
    for (const row of linked) {
      tx.set(row.path, { ...row.data, uid: null, updated_at: nowIso });
    }
    tx.delete(`users/${user.uid}`);
  });

  try {
    await deleteFirebaseAuthUser(env, deps.fetch, user.uid);
  } catch (error) {
    if (error instanceof GoogleApiError) {
      throw new ApiError(
        502,
        "ERROR_INTERNO",
        "Los datos de la cuenta se borraron, pero Firebase Auth no confirmó el borrado. Reintenta.",
      );
    }
    throw error;
  }

  return jsonResponse({ ok: true, status: "deleted" });
}
