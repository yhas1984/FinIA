import type { Env, FirebaseUser } from "./env";
import { ApiError } from "./errors";
import { base64UrlDecodeJson, base64UrlToBytes } from "./util";

interface Jwk extends JsonWebKey {
  kid?: string;
}

interface JwkCache {
  url: string;
  keys: Map<string, Jwk>;
  expiresAt: number;
}

interface KeyCacheEntry {
  key: CryptoKey;
  expiresAt: number;
}

let jwksCache: JwkCache | null = null;
const keyCache = new Map<string, KeyCacheEntry>();
const missingKidCache = new Map<string, number>();
const JWKS_TTL_MS = 60 * 60 * 1000;
const MISSING_KID_TTL_MS = 30 * 1000;

export function resetFirebaseCaches(): void {
  jwksCache = null;
  keyCache.clear();
  missingKidCache.clear();
}

async function loadJwks(
  env: Env,
  fetchImpl: typeof fetch,
  force = false,
): Promise<Map<string, Jwk>> {
  const url =
    env.FIREBASE_JWKS_URL ||
    "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com";
  const now = Date.now();
  if (!force && jwksCache && jwksCache.url === url && jwksCache.expiresAt > now) {
    return jwksCache.keys;
  }
  if (force) {
    jwksCache = null;
    keyCache.clear();
  }

  const response = await fetchImpl(url);
  if (!response.ok) throw new ApiError(401, "TOKEN_INVALIDO", "No se pudo validar el token de Firebase.");
  const body = (await response.json()) as { keys?: Jwk[] };
  const keys = new Map<string, Jwk>();
  for (const jwk of body.keys ?? []) {
    if (jwk.kid) keys.set(jwk.kid, jwk);
  }
  jwksCache = { url, keys, expiresAt: now + JWKS_TTL_MS };
  keyCache.clear();
  return keys;
}

async function getVerificationKey(
  env: Env,
  fetchImpl: typeof fetch,
  kid: string,
  forceRefresh: boolean,
): Promise<CryptoKey> {
  const now = Date.now();
  const cachedKey = keyCache.get(kid);
  if (!forceRefresh && cachedKey && cachedKey.expiresAt > now) return cachedKey.key;
  const missingUntil = missingKidCache.get(kid) ?? 0;
  if (!forceRefresh && missingUntil > now) {
    throw new ApiError(401, "TOKEN_INVALIDO", "Token de Firebase con clave desconocida.");
  }

  let keys = await loadJwks(env, fetchImpl, forceRefresh);
  let jwk = keys.get(kid);
  if (!jwk && !forceRefresh) {
    keys = await loadJwks(env, fetchImpl, true);
    jwk = keys.get(kid);
  }
  if (!jwk) {
    missingKidCache.set(kid, now + MISSING_KID_TTL_MS);
    throw new ApiError(401, "TOKEN_INVALIDO", "Token de Firebase con clave desconocida.");
  }
  missingKidCache.delete(kid);

  const key = await crypto.subtle.importKey(
    "jwk",
    jwk,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["verify"],
  );
  keyCache.set(kid, { key, expiresAt: now + JWKS_TTL_MS });
  return key;
}

export async function verifyFirebaseIdToken(
  token: string,
  env: Env,
  fetchImpl: typeof fetch,
  nowMs = Date.now(),
): Promise<FirebaseUser> {
  const parts = token.split(".");
  if (parts.length !== 3) throw new ApiError(401, "TOKEN_INVALIDO", "Token de Firebase malformado.");

  let header: { alg?: string; kid?: string };
  let payload: {
    iss?: string;
    aud?: string;
    sub?: string;
    exp?: number;
    iat?: number;
    auth_time?: number;
    email?: string;
    firebase?: { sign_in_provider?: string; identities?: Record<string, unknown> };
  };
  try {
    header = base64UrlDecodeJson(parts[0]);
    payload = base64UrlDecodeJson(parts[1]);
  } catch {
    throw new ApiError(401, "TOKEN_INVALIDO", "Token de Firebase malformado.");
  }

  if (header.alg !== "RS256" || !header.kid) {
    throw new ApiError(401, "TOKEN_INVALIDO", "Algoritmo o clave de Firebase no admitidos.");
  }

  const key = await getVerificationKey(env, fetchImpl, header.kid, false);
  const signed = new TextEncoder().encode(`${parts[0]}.${parts[1]}`);
  let signature: Uint8Array;
  try {
    signature = base64UrlToBytes(parts[2]);
  } catch {
    throw new ApiError(401, "TOKEN_INVALIDO", "Firma del token de Firebase malformada.");
  }
  let valid = await crypto.subtle.verify(
    "RSASSA-PKCS1-v1_5",
    key,
    signature as BufferSource,
    signed as BufferSource,
  );
  if (!valid) {
    // Firebase rotates its JWKS occasionally; refresh once before rejecting.
    const refreshed = await getVerificationKey(env, fetchImpl, header.kid, true);
    valid = await crypto.subtle.verify(
      "RSASSA-PKCS1-v1_5",
      refreshed,
      signature as BufferSource,
      signed as BufferSource,
    );
  }
  if (!valid) throw new ApiError(401, "TOKEN_INVALIDO", "Firma del token de Firebase inválida.");

  const expectedIssuer = `https://securetoken.google.com/${env.GCP_PROJECT_ID}`;
  if (payload.iss !== expectedIssuer || payload.aud !== env.GCP_PROJECT_ID) {
    throw new ApiError(401, "TOKEN_INVALIDO", "Emisor o audiencia del token no válidos.");
  }
  if (!payload.sub) throw new ApiError(401, "TOKEN_INVALIDO", "Token sin identificador de usuario.");
  const nowSec = Math.floor(nowMs / 1000);
  if (typeof payload.exp !== "number" || payload.exp <= nowSec) {
    throw new ApiError(401, "TOKEN_INVALIDO", "Token de Firebase expirado.");
  }
  if (typeof payload.iat === "number" && payload.iat > nowSec + 120) {
    throw new ApiError(401, "TOKEN_INVALIDO", "Token de Firebase emitido en el futuro.");
  }

  const providers = new Set<string>();
  if (payload.firebase?.sign_in_provider) providers.add(payload.firebase.sign_in_provider);
  for (const provider of Object.keys(payload.firebase?.identities ?? {})) providers.add(provider);

  return {
    uid: payload.sub,
    email: typeof payload.email === "string" ? payload.email : null,
    providers: [...providers],
    authTime: typeof payload.auth_time === "number" ? payload.auth_time : null,
  };
}
