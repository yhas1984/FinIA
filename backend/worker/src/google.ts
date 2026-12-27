import type { Env } from "./env";

const SCOPES = [
  "https://www.googleapis.com/auth/androidpublisher",
  "https://www.googleapis.com/auth/datastore",
  "https://www.googleapis.com/auth/identitytoolkit",
  "https://www.googleapis.com/auth/playintegrity",
].join(" ");

interface ServiceAccount {
  client_email: string;
  private_key: string;
}

interface CachedToken {
  token: string;
  expiresAt: number;
}

const serviceAccountCache = new Map<string, ServiceAccount>();
const privateKeyCache = new Map<string, CryptoKey>();
const accessTokenCache = new Map<string, CachedToken>();

export class GoogleApiError extends Error {
  constructor(
    readonly status: number,
    message: string,
  ) {
    super(message);
    this.name = "GoogleApiError";
  }
}

export function resetGoogleCaches(): void {
  serviceAccountCache.clear();
  privateKeyCache.clear();
  accessTokenCache.clear();
}

function parseServiceAccount(env: Env): ServiceAccount {
  const cached = serviceAccountCache.get(env.GOOGLE_SERVICE_ACCOUNT_JSON);
  if (cached) return cached;
  let parsed: unknown;
  try {
    parsed = JSON.parse(env.GOOGLE_SERVICE_ACCOUNT_JSON);
  } catch {
    throw new Error("GOOGLE_SERVICE_ACCOUNT_JSON is not valid JSON");
  }
  const value = parsed as Partial<ServiceAccount>;
  if (!value.client_email || !value.private_key) {
    throw new Error("GOOGLE_SERVICE_ACCOUNT_JSON must include client_email and private_key");
  }
  const account: ServiceAccount = {
    client_email: value.client_email,
    private_key: value.private_key,
  };
  serviceAccountCache.set(env.GOOGLE_SERVICE_ACCOUNT_JSON, account);
  return account;
}

function pemToDer(pem: string): Uint8Array {
  const body = pem
    .replace(/-----BEGIN PRIVATE KEY-----/g, "")
    .replace(/-----END PRIVATE KEY-----/g, "")
    .replace(/\\n/g, "")
    .replace(/\s+/g, "");
  const binary = atob(body);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}

async function importPrivateKey(account: ServiceAccount): Promise<CryptoKey> {
  const cached = privateKeyCache.get(account.client_email);
  if (cached) return cached;
  const key = await crypto.subtle.importKey(
    "pkcs8",
    pemToDer(account.private_key) as BufferSource,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  privateKeyCache.set(account.client_email, key);
  return key;
}

function base64Url(input: string | Uint8Array): string {
  const bytes = typeof input === "string" ? new TextEncoder().encode(input) : input;
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}

export async function getAccessToken(env: Env, fetchImpl: typeof fetch): Promise<string> {
  const account = parseServiceAccount(env);
  const cached = accessTokenCache.get(account.client_email);
  const nowMs = Date.now();
  if (cached && cached.expiresAt > nowMs + 60_000) return cached.token;

  const tokenUrl = env.OAUTH_TOKEN_URL || "https://oauth2.googleapis.com/token";
  const iat = Math.floor(nowMs / 1000);
  const header = base64Url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claims = base64Url(
    JSON.stringify({
      iss: account.client_email,
      scope: SCOPES,
      aud: tokenUrl,
      iat,
      exp: iat + 3600,
    }),
  );
  const unsigned = `${header}.${claims}`;
  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    await importPrivateKey(account),
    new TextEncoder().encode(unsigned) as BufferSource,
  );
  const assertion = `${unsigned}.${base64Url(new Uint8Array(signature))}`;

  const response = await fetchImpl(tokenUrl, {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }).toString(),
  });
  if (!response.ok) throw new GoogleApiError(response.status, "Google OAuth token exchange failed");
  const body = (await response.json()) as { access_token?: string; expires_in?: number };
  if (!body.access_token) throw new GoogleApiError(502, "Google OAuth response without access_token");
  const ttlMs = Math.max(60, (body.expires_in ?? 3600) - 300) * 1000;
  accessTokenCache.set(account.client_email, {
    token: body.access_token,
    expiresAt: nowMs + ttlMs,
  });
  return body.access_token;
}

async function googleFetch(
  env: Env,
  fetchImpl: typeof fetch,
  url: string,
  init: RequestInit = {},
): Promise<Response> {
  const token = await getAccessToken(env, fetchImpl);
  const headers = new Headers(init.headers);
  headers.set("authorization", `Bearer ${token}`);
  if (init.body && !headers.has("content-type")) headers.set("content-type", "application/json");
  return fetchImpl(url, { ...init, headers });
}

function playBase(env: Env): string {
  return env.PLAY_API_BASE || "https://androidpublisher.googleapis.com/androidpublisher/v3";
}

function encoded(value: string): string {
  return encodeURIComponent(value);
}

export interface PlaySubscriptionV2 {
  testPurchase?: Record<string, never>;
  subscriptionState?: string;
  acknowledgementState?: string;
  linkedPurchaseToken?: string;
  startTime?: string;
  latestOrderId?: string;
  lineItems?: Array<{
    productId?: string;
    expiryTime?: string;
    autoRenewingPlan?: { autoRenewEnabled?: boolean };
    offerDetails?: { basePlanId?: string };
  }>;
}

export async function playGetSubscription(
  env: Env,
  fetchImpl: typeof fetch,
  packageName: string,
  purchaseToken: string,
): Promise<PlaySubscriptionV2> {
  const url = `${playBase(env)}/applications/${encoded(packageName)}/purchases/subscriptionsv2/tokens/${encoded(
    purchaseToken,
  )}`;
  const response = await googleFetch(env, fetchImpl, url);
  if (!response.ok) throw new GoogleApiError(response.status, "Play subscriptionsv2 lookup failed");
  return (await response.json()) as PlaySubscriptionV2;
}

export async function playAcknowledgeSubscription(
  env: Env,
  fetchImpl: typeof fetch,
  packageName: string,
  subscriptionId: string,
  purchaseToken: string,
): Promise<void> {
  const url = `${playBase(env)}/applications/${encoded(packageName)}/purchases/subscriptions/${encoded(
    subscriptionId,
  )}/tokens/${encoded(purchaseToken)}:acknowledge`;
  const response = await googleFetch(env, fetchImpl, url, { method: "POST" });
  if (!response.ok) throw new GoogleApiError(response.status, "Play subscription acknowledge failed");
}

export interface PlayProductPurchase {
  purchaseState?: number;
  acknowledgementState?: number;
  consumptionState?: number;
  orderId?: string;
  purchaseTimeMillis?: string;
  purchaseType?: number;
}

export interface VoidedPurchase {
  purchaseToken?: string;
  orderId?: string;
  voidedTimeMillis?: string;
  voidedSource?: number;
  voidedReason?: number;
}

export async function playListVoidedPurchases(
  env: Env,
  fetchImpl: typeof fetch,
  packageName: string,
  startMs: number,
  endMs: number,
  type: 0 | 1,
): Promise<VoidedPurchase[]> {
  const items: VoidedPurchase[] = [];
  let pageToken: string | null = null;
  for (let page = 0; page < 20; page++) {
    const query =
      `?startTime=${Math.floor(startMs)}&endTime=${Math.floor(endMs)}` +
      `&type=${type}&maxResults=1000` +
      (pageToken ? `&token=${encodeURIComponent(pageToken)}` : "");
    const response = await googleFetch(
      env,
      fetchImpl,
      `${playBase(env)}/applications/${encoded(packageName)}/purchases/voidedpurchases${query}`,
    );
    if (!response.ok) throw new GoogleApiError(response.status, "Play voided purchases lookup failed");
    const body = (await response.json()) as {
      voidedPurchases?: VoidedPurchase[];
      tokenPagination?: { nextPageToken?: string | null };
      nextPageToken?: string | null;
    };
    items.push(...(body.voidedPurchases ?? []));
    pageToken = body.tokenPagination?.nextPageToken ?? body.nextPageToken ?? null;
    if (!pageToken) break;
  }
  return items;
}

export async function playGetProduct(
  env: Env,
  fetchImpl: typeof fetch,
  packageName: string,
  productId: string,
  purchaseToken: string,
): Promise<PlayProductPurchase> {
  const url = `${playBase(env)}/applications/${encoded(packageName)}/purchases/products/${encoded(
    productId,
  )}/tokens/${encoded(purchaseToken)}`;
  const response = await googleFetch(env, fetchImpl, url);
  if (!response.ok) throw new GoogleApiError(response.status, "Play product lookup failed");
  return (await response.json()) as PlayProductPurchase;
}

export async function playAcknowledgeProduct(
  env: Env,
  fetchImpl: typeof fetch,
  packageName: string,
  productId: string,
  purchaseToken: string,
): Promise<void> {
  const url = `${playBase(env)}/applications/${encoded(packageName)}/purchases/products/${encoded(
    productId,
  )}/tokens/${encoded(purchaseToken)}:acknowledge`;
  const response = await googleFetch(env, fetchImpl, url, { method: "POST" });
  if (!response.ok) throw new GoogleApiError(response.status, "Play product acknowledge failed");
}

export interface PlayIntegrityPayload {
  requestDetails?: {
    requestPackageName?: string;
    timestampMillis?: string;
    nonce?: string;
  };
  appIntegrity?: { appRecognitionVerdict?: string };
  deviceIntegrity?: { deviceRecognitionVerdict?: string[] };
  accountDetails?: { appLicensingVerdict?: string };
}

export async function decodePlayIntegrity(
  env: Env,
  fetchImpl: typeof fetch,
  packageName: string,
  integrityToken: string,
): Promise<PlayIntegrityPayload> {
  const base = env.PLAY_INTEGRITY_BASE || "https://playintegrity.googleapis.com/v1";
  const response = await googleFetch(env, fetchImpl, `${base}/${encoded(packageName)}:decodeIntegrityToken`, {
    method: "POST",
    body: JSON.stringify({ integrity_token: integrityToken }),
  });
  if (!response.ok) throw new GoogleApiError(response.status, "Play Integrity decode failed");
  const body = (await response.json()) as { tokenPayloadExternal?: PlayIntegrityPayload };
  return body.tokenPayloadExternal ?? {};
}

export async function deleteFirebaseAuthUser(
  env: Env,
  fetchImpl: typeof fetch,
  uid: string,
): Promise<void> {
  const base = env.IDENTITY_TOOLKIT_BASE || "https://identitytoolkit.googleapis.com/v1";
  const response = await googleFetch(
    env,
    fetchImpl,
    `${base}/projects/${encoded(env.GCP_PROJECT_ID)}/accounts:delete`,
    {
      method: "POST",
      body: JSON.stringify({ localId: uid }),
    },
  );
  if (response.ok || response.status === 404) return;
  const raw = await response.text();
  if (response.status === 400 && /USER_NOT_FOUND|EMAIL_NOT_FOUND/.test(raw)) return;
  throw new GoogleApiError(response.status, "Firebase Auth accounts:delete failed");
}
