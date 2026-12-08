import type { FirebaseUser } from "./env";
import { ApiError } from "./errors";
import type { Firestore } from "./firestore";
import { isoSeconds } from "./util";

export function isDeletedProfile(doc: Record<string, unknown> | null): boolean {
  return Boolean(doc && typeof doc.deleted_at === "string" && doc.deleted_at.length > 0);
}

export async function ensureUserProfile(
  firestore: Firestore,
  user: FirebaseUser,
  nowMs: number,
): Promise<Record<string, unknown>> {
  const path = `users/${user.uid}`;
  return firestore.runTransaction(async (tx) => {
    const existing = await tx.get(path);
    if (isDeletedProfile(existing)) {
      throw new ApiError(403, "SIN_SUSCRIPCION", "La cuenta está eliminada.");
    }
    if (existing) return existing;
    const nowIso = isoSeconds(nowMs);
    const fresh = {
      uid: user.uid,
      email: user.email,
      auth_providers: user.providers,
      profile_type: null,
      created_at: nowIso,
      updated_at: nowIso,
    };
    tx.set(path, fresh);
    return fresh;
  });
}

export async function assertActiveUser(firestore: Firestore, uid: string): Promise<void> {
  const doc = await firestore.get(`users/${uid}`);
  if (!doc || isDeletedProfile(doc)) {
    throw new ApiError(403, "SIN_SUSCRIPCION", "La cuenta no está activa.");
  }
}
