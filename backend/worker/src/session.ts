import type { Env, SessionPayload } from "./env";
import { ApiError } from "./errors";
import { base64UrlDecodeJson, base64UrlEncodeJson, base64UrlToBytes } from "./util";

const keyCache = new Map<string, CryptoKey>();
const DEFAULT_TTL_SEC = 24 * 60 * 60;
const ISSUER = "finai-worker";

export function resetSessionKeyCache(): void {
  keyCache.clear();
}

async function getHmacKey(secret: string): Promise<CryptoKey> {
  if (!secret || secret.length < 32) {
    throw new Error("SESSION_TOKEN_SECRET must be at least 32 characters");
  }
  const cached = keyCache.get(secret);
  if (cached) return cached;
  const key = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(secret) as BufferSource,
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign", "verify"],
  );
  keyCache.set(secret, key);
  return key;
}

export async function createSessionToken(
  env: Env,
  input: { uid: string; tokenHash: string; pkg: string; dev?: string },
  nowMs = Date.now(),
): Promise<{ token: string; expMs: number }> {
  const ttlSec = Number(env.SESSION_TOKEN_TTL_SEC ?? DEFAULT_TTL_SEC) || DEFAULT_TTL_SEC;
  const iat = Math.floor(nowMs / 1000);
  const exp = iat + ttlSec;
  const header = base64UrlEncodeJson({ alg: "HS256", typ: "JWT" });
  const payload: SessionPayload = {
    sub: input.uid,
    th: input.tokenHash,
    pkg: input.pkg,
    ai: true,
    ...(input.dev ? { dev: input.dev } : {}),
    iat,
    exp,
    iss: ISSUER,
  };
  const unsigned = `${header}.${base64UrlEncodeJson(payload)}`;
  const signature = await crypto.subtle.sign(
    "HMAC",
    await getHmacKey(env.SESSION_TOKEN_SECRET),
    new TextEncoder().encode(unsigned) as BufferSource,
  );
  return {
    token: `${unsigned}.${base64UrlEncode(signature)}`,
    expMs: exp * 1000,
  };
}

function base64UrlEncode(bytes: ArrayBuffer): string {
  const view = new Uint8Array(bytes);
  let binary = "";
  for (const byte of view) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}

export async function verifySessionToken(
  token: string,
  env: Env,
  nowMs = Date.now(),
): Promise<SessionPayload> {
  const parts = token.split(".");
  if (parts.length !== 3) throw new ApiError(401, "TOKEN_INVALIDO", "Sesión malformada.");
  let header: { alg?: string };
  let payload: SessionPayload;
  try {
    header = base64UrlDecodeJson(parts[0]);
    payload = base64UrlDecodeJson(parts[1]);
  } catch {
    throw new ApiError(401, "TOKEN_INVALIDO", "Sesión malformada.");
  }
  if (header.alg !== "HS256") {
    throw new ApiError(401, "TOKEN_INVALIDO", "Algoritmo de sesión no admitido.");
  }
  let signature: Uint8Array;
  try {
    signature = base64UrlToBytes(parts[2]);
  } catch {
    throw new ApiError(401, "TOKEN_INVALIDO", "Sesión malformada.");
  }
  const valid = await crypto.subtle.verify(
    "HMAC",
    await getHmacKey(env.SESSION_TOKEN_SECRET),
    signature as BufferSource,
    new TextEncoder().encode(`${parts[0]}.${parts[1]}`) as BufferSource,
  );
  if (!valid) throw new ApiError(401, "TOKEN_INVALIDO", "Firma de sesión inválida.");
  const nowSec = Math.floor(nowMs / 1000);
  if (payload.iss !== ISSUER || typeof payload.exp !== "number" || payload.exp <= nowSec) {
    throw new ApiError(401, "TOKEN_INVALIDO", "Sesión expirada.");
  }
  if (!payload.sub || !payload.th || !payload.pkg) {
    throw new ApiError(401, "TOKEN_INVALIDO", "Sesión incompleta.");
  }
  return payload;
}
