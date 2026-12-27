import type { FirebaseUser } from "./env";
import { ApiError } from "./errors";
import type { Firestore } from "./firestore";
import { isoSeconds, sha256Base64Url } from "./util";

export function isDeletedProfile(doc: Record<string, unknown> | null): boolean {
  return Boolean(doc && typeof doc.deleted_at === "string" && doc.deleted_at.length > 0);
}

export async function deletedAccountPath(uid: string): Promise<string> {
  return `deleted_accounts/${await sha256Base64Url(uid)}`;
}

export async function ensureUserProfile(
  firestore: Firestore,
  user: FirebaseUser,
  nowMs: number,
): Promise<Record<string, unknown>> {
  const path = `users/${user.uid}`;
  const tombstonePath = await deletedAccountPath(user.uid);
  return firestore.runTransaction(async (tx) => {
    const tombstone = await tx.get(tombstonePath);
    if (isDeletedProfile(tombstone)) {
      throw new ApiError(403, "SIN_SUSCRIPCION", "La cuenta está eliminada.");
    }
    const existing = await tx.get(path);
    if (isDeletedProfile(existing)) {
      // Legacy tombstone (c478a45): the profile was deleted, do not resurrect it.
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

export async function assertActiveUser(firestore: Pick<Firestore, "get">, uid: string): Promise<void> {
  const [tombstone, user] = await Promise.all([
    firestore.get(await deletedAccountPath(uid)),
    firestore.get(`users/${uid}`),
  ]);
  if (isDeletedProfile(tombstone) || !user || isDeletedProfile(user)) {
    throw new ApiError(403, "SIN_SUSCRIPCION", "La cuenta no está activa.");
  }
}
