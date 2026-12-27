import type { Deps } from "../src/deps";
import type { Env } from "../src/env";
import type { DocData, Firestore, QueryFilter, QueryResult, Transaction } from "../src/firestore";

export const NOW = Date.parse("2026-12-08T12:00:00Z");
export const PERIOD_START = "2026-12-08T12:00:00Z";
export const PERIOD_END = "2027-01-08T12:00:00Z";

export interface TestKeys {
  privateKey: CryptoKey;
  jwk: JsonWebKey;
  kid: string;
  serviceAccountJson: string;
}

function wrapBase64(value: string): string {
  return value.match(/.{1,64}/g)?.join("\n") ?? value;
}

export async function makeKeys(): Promise<TestKeys> {
  const pair = await crypto.subtle.generateKey(
    {
      name: "RSASSA-PKCS1-v1_5",
      modulusLength: 2048,
      publicExponent: new Uint8Array([1, 0, 1]),
      hash: "SHA-256",
    },
    true,
    ["sign", "verify"],
  );
  const exported = (await crypto.subtle.exportKey("jwk", pair.publicKey)) as JsonWebKey;
  const kid = "test-kid";
  const jwk = { ...exported, kid, alg: "RS256", use: "sig" } as unknown as JsonWebKey;
  const pkcs8 = new Uint8Array(await crypto.subtle.exportKey("pkcs8", pair.privateKey));
  let binary = "";
  for (const byte of pkcs8) binary += String.fromCharCode(byte);
  const pem = `-----BEGIN PRIVATE KEY-----\n${wrapBase64(btoa(binary))}\n-----END PRIVATE KEY-----\n`;
  return {
    privateKey: pair.privateKey,
    jwk,
    kid,
    serviceAccountJson: JSON.stringify({
      client_email: "finai-worker@test.iam.gserviceaccount.com",
      private_key: pem,
    }),
  };
}

export function makeEnv(overrides: Partial<Env> = {}): Env {
  return {
    GCP_PROJECT_ID: "finai-501616",
    FIRESTORE_DATABASE_ID: "finai",
    PLAY_PACKAGE_NAME: "com.gastos.ingresos",
    PLAY_SUBSCRIPTION_IDS: "finai_ai_150",
    PLAY_LEGACY_INAPP_ID: "finai_premium",
    PLAY_BASE_PLAN_IDS: "mensual,anual",
    REQUIRE_PLAY_INTEGRITY: "false",
    ALLOWED_CORS_ORIGINS: "https://finai.finkit.eu",
    GEMINI_API_KEY: "test-gemini-key",
    GOOGLE_SERVICE_ACCOUNT_JSON: "",
    SESSION_TOKEN_SECRET: "test-session-secret-please-change",
    FIREBASE_JWKS_URL: "https://mock.test/jwks",
    OAUTH_TOKEN_URL: "https://mock.test/oauth",
    PLAY_API_BASE: "https://mock.test/play/v3",
    PLAY_INTEGRITY_BASE: "https://mock.test/integrity/v1",
    IDENTITY_TOOLKIT_BASE: "https://mock.test/identity/v1",
    GEMINI_API_BASE: "https://mock.test/gemini/v1beta",
    GEMINI_UPLOAD_BASE: "https://mock.test/gemini-upload/v1beta",
    ...overrides,
  };
}

function clone<T>(value: T): T {
  if (value === null || value === undefined) return value;
  return structuredClone(value);
}

function matches(data: DocData, filter: QueryFilter): boolean {
  if (filter.op === "==") return data[filter.field] === filter.value;
  const left = Number(data[filter.field]);
  const right = Number(filter.value);
  return Number.isFinite(left) && Number.isFinite(right) && left < right;
}

class MemoryTransaction implements Transaction {
  private readonly writes: Array<{
    kind: "set" | "delete";
    path: string;
    data?: DocData;
    createOnly?: boolean;
  }> = [];

  constructor(private readonly db: MemoryFirestore) {}

  getMany(paths: string[]) {
    return this.db.getMany(paths);
  }

  async get(path: string): Promise<DocData | null> {
    return clone(this.db.docs.get(path) ?? null);
  }

  set(path: string, data: DocData, options: { createOnly?: boolean } = {}): void {
    this.writes.push({ kind: "set", path, data: clone(data), createOnly: options.createOnly });
  }

  delete(path: string): void {
    this.writes.push({ kind: "delete", path });
  }

  async query(collection: string, filter: QueryFilter, limit = 100): Promise<QueryResult[]> {
    return this.db.query(collection, filter, limit);
  }
  commit(): void {
    for (const write of this.writes) {
      if (write.kind === "delete") {
        this.db.docs.delete(write.path);
        continue;
      }
      if (write.createOnly && this.db.docs.has(write.path)) {
        throw new Error("createOnly conflict");
      }
      this.db.docs.set(write.path, clone(write.data ?? {}));
    }
  }
}

export class MemoryFirestore implements Firestore {
  readonly docs = new Map<string, DocData>();
  private lock: Promise<void> = Promise.resolve();

  constructor(seed: Record<string, DocData> = {}) {
    for (const [path, data] of Object.entries(seed)) this.docs.set(path, clone(data));
  }

  async get(path: string): Promise<DocData | null> {
    return clone(this.docs.get(path) ?? null);
  }

  async getMany(paths: string[]): Promise<Array<DocData | null>> {
    return paths.map((path) => clone(this.docs.get(path) ?? null));
  }

  async query(
    collection: string,
    filter: QueryFilter,
    limit = 100,
    offset = 0,
  ): Promise<QueryResult[]> {
    const rows: QueryResult[] = [];
    let skipped = 0;
    for (const [path, data] of this.docs) {
      if (!path.startsWith(`${collection}/`)) continue;
      if (!matches(data, filter)) continue;
      if (skipped < offset) {
        skipped++;
        continue;
      }
      rows.push({ path, data: clone(data) });
      if (rows.length >= limit) break;
    }
    return rows;
  }

  async runTransaction<T>(fn: (tx: Transaction) => Promise<T>): Promise<T> {
    const previous = this.lock;
    let release: () => void = () => undefined;
    this.lock = new Promise<void>((resolve) => {
      release = resolve;
    });
    await previous;
    const tx = new MemoryTransaction(this);
    try {
      const result = await fn(tx);
      tx.commit();
      return result;
    } finally {
      release();
    }
  }

  async batchDelete(paths: string[]): Promise<void> {
    for (const path of paths) this.docs.delete(path);
  }

  async batchSet(items: Array<{ path: string; data: DocData }>): Promise<void> {
    for (const item of items) this.docs.set(item.path, clone(item.data));
  }
}

export interface GeminiCall {
  model: string;
  body: Record<string, unknown>;
}

export interface MockOptions {
  keys: TestKeys;
  env: Env;
  now: () => number;
}

export class MockFetch {
  calls: Array<{ url: string; init?: RequestInit }> = [];
  geminiCalls: GeminiCall[] = [];
  playSubscription: Record<string, unknown> | null = null;
  playProduct: Record<string, unknown> | null = null;
  integrityPayload: Record<string, unknown> | null = null;
  authDeleteStatus = 200;
  authDeleteMessage = "failed";
  voidedPurchases: Array<Record<string, unknown>> = [];
  voidedResponses: Map<string, Record<string, unknown>> | null = null;
  jwksKeys: JsonWebKey[] | null = null;
  geminiHandler:
    | ((input: { model: string; body: Record<string, unknown>; index: number }) => {
        status?: number;
        body?: Record<string, unknown>;
        text?: string;
        throwAbort?: boolean;
        throwNetwork?: boolean;
      })
    | null = null;
  uploadStart: (() => Response) | null = null;

  constructor(private readonly options: MockOptions) {}

  private json(body: unknown, status = 200, headers: Record<string, string> = {}): Response {
    return new Response(JSON.stringify(body), {
      status,
      headers: { "content-type": "application/json", ...headers },
    });
  }

  private geminiText(text: string): Response {
    return this.json({
      candidates: [{ content: { parts: [{ text }] }, finishReason: "STOP" }],
    });
  }

  async fetch(input: RequestInfo | URL, init?: RequestInit): Promise<Response> {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    this.calls.push({ url, init });
    const { env, keys } = this.options;

    if (url === env.FIREBASE_JWKS_URL) {
      return this.json({ keys: this.jwksKeys ?? [keys.jwk] });
    }
    if (url === env.OAUTH_TOKEN_URL) {
      return this.json({ access_token: "test-access-token", expires_in: 3600 });
    }
    if (url.includes("/purchases/subscriptionsv2/tokens/")) {
      if (!this.playSubscription) return this.json({ error: { message: "not found" } }, 404);
      return this.json(this.playSubscription);
    }
    if (url.includes(":acknowledge")) {
      return this.json({});
    }
    if (url.includes("/purchases/voidedpurchases")) {
      const parsed = new URL(url);
      const type = parsed.searchParams.get("type") ?? "";
      const token = parsed.searchParams.get("token") ?? "";
      const key = `${type}:${token}`;
      if (this.voidedResponses?.has(key)) {
        return this.json(this.voidedResponses.get(key) as Record<string, unknown>);
      }
      return this.json({ voidedPurchases: this.voidedPurchases });
    }
    if (url.includes("/purchases/products/")) {
      if (!this.playProduct) return this.json({ error: { message: "not found" } }, 404);
      return this.json(this.playProduct);
    }
    if (url.includes(":decodeIntegrityToken")) {
      if (!this.integrityPayload) return this.json({ tokenPayloadExternal: {} });
      return this.json({ tokenPayloadExternal: this.integrityPayload });
    }
    if (url.includes("/accounts:delete")) {
      if (this.authDeleteStatus >= 400) {
        return this.json({ error: { message: this.authDeleteMessage } }, this.authDeleteStatus);
      }
      return this.json({ kind: "identitytoolkit#DeleteAccountResponse" });
    }
    if (url === `${env.GEMINI_UPLOAD_BASE}/files`) {
      if (this.uploadStart) return this.uploadStart();
      return this.json(
        { file: { name: "files/uploaded-1" } },
        200,
        { "x-goog-upload-url": "https://mock.test/gemini-upload/session/1" },
      );
    }
    if (url === "https://mock.test/gemini-upload/session/1") {
      return this.json({
        file: {
          name: "files/uploaded-1",
          uri: "https://mock.test/gemini/files/uploaded-1",
          mimeType: "application/pdf",
        },
      });
    }
    if (url.includes("/gemini/v1beta/files/")) return new Response("", { status: 200 });

    const modelMatch = /\/models\/([^/:]+):generateContent/.exec(url);
    if (modelMatch) {
      const model = decodeURIComponent(modelMatch[1]);
      let body: Record<string, unknown> = {};
      try {
        body = JSON.parse(String(init?.body ?? "{}")) as Record<string, unknown>;
      } catch {
        body = {};
      }
      const index = this.geminiCalls.length;
      this.geminiCalls.push({ model, body });
      const custom = this.geminiHandler?.({ model, body, index });
      if (custom?.throwAbort) throw new DOMException("aborted", "AbortError");
      if (custom?.throwNetwork) throw new TypeError("network down");
      if (custom?.status && custom.status >= 400) {
        return this.json(custom.body ?? { error: { message: "provider failure" } }, custom.status);
      }
      if (custom?.text !== undefined) return this.geminiText(custom.text);
      const system = JSON.stringify(body.systemInstruction ?? "");
      if (system.includes("Extract the document")) {
        return this.geminiText(
          '{"tipo_documento":"ticket","total":12.5,"document_count":1,"moneda":"EUR"}',
        );
      }
      return this.geminiText("Respuesta de FinAI");
    }

    throw new Error(`Unexpected fetch: ${url}`);
  }
}

export function makeDeps(
  _env: Env,
  db: MemoryFirestore,
  mock: MockFetch,
  now: () => number = () => NOW,
  waitUntil?: (promise: Promise<unknown>) => void,
): Deps {
  return {
    fetch: mock.fetch.bind(mock),
    now,
    firestore: db,
    ...(waitUntil ? { waitUntil } : {}),
  };
}

export async function signFirebaseToken(
  env: Env,
  keys: TestKeys,
  input: {
    uid: string;
    email?: string;
    authTime?: number;
    now?: number;
    expiresInSec?: number;
    audience?: string;
    issuer?: string;
  },
): Promise<string> {
  const nowMs = input.now ?? NOW;
  const nowSec = Math.floor(nowMs / 1000);
  const header = { alg: "RS256", kid: keys.kid, typ: "JWT" };
  const payload = {
    iss: input.issuer ?? `https://securetoken.google.com/${env.GCP_PROJECT_ID}`,
    aud: input.audience ?? env.GCP_PROJECT_ID,
    sub: input.uid,
    user_id: input.uid,
    email: input.email ?? `${input.uid}@example.com`,
    email_verified: true,
    auth_time: Math.floor((input.authTime ?? nowMs) / 1000),
    iat: nowSec,
    exp: nowSec + (input.expiresInSec ?? 3600),
    firebase: {
      sign_in_provider: "google.com",
      identities: { "google.com": [input.uid] },
    },
  };
  const encode = (value: unknown) => {
    const bytes = new TextEncoder().encode(JSON.stringify(value));
    let binary = "";
    for (const byte of bytes) binary += String.fromCharCode(byte);
    return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
  };
  const unsigned = `${encode(header)}.${encode(payload)}`;
  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    keys.privateKey,
    new TextEncoder().encode(unsigned),
  );
  let binary = "";
  for (const byte of new Uint8Array(signature)) binary += String.fromCharCode(byte);
  const signed = btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
  return `${unsigned}.${signed}`;
}

export function request(
  path: string,
  options: {
    method?: string;
    token?: string;
    headers?: Record<string, string>;
    body?: BodyInit | null;
  } = {},
): Request {
  const headers = new Headers(options.headers);
  if (options.token) headers.set("authorization", `Bearer ${options.token}`);
  if (typeof options.body === "string" && !headers.has("content-type")) {
    headers.set("content-type", "application/json");
  }
  return new Request(`https://worker.test${path}`, {
    method: options.method ?? "GET",
    headers,
    body: options.body,
  });
}

export function jsonBody(value: unknown): { body: string } {
  return { body: JSON.stringify(value) };
}

export function subscriptionPlay(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    subscriptionState: "SUBSCRIPTION_STATE_ACTIVE",
    acknowledgementState: "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED",
    startTime: PERIOD_START,
    latestOrderId: "GPA.0000-0000-0000-00000",
    lineItems: [
      {
        productId: "finai_ai_150",
        expiryTime: PERIOD_END,
        autoRenewingPlan: { autoRenewEnabled: true },
        offerDetails: { basePlanId: "mensual" },
      },
    ],
    ...overrides,
  };
}

export function productPurchase(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    purchaseState: 0,
    acknowledgementState: 1,
    consumptionState: 0,
    orderId: "GPA.1111-1111-1111-11111",
    purchaseTimeMillis: String(NOW),
    ...overrides,
  };
}

export function makePdf(pages: number, options: { encrypted?: boolean } = {}): Uint8Array {
  const objects = Array.from(
    { length: pages },
    (_, index) => `${index + 3} 0 obj\n<< /Type /Page /Parent 2 0 R >>\nendobj\n`,
  ).join("");
  const trailer = options.encrypted ? "trailer\n<< /Encrypt 99 0 R >>\n" : "";
  return new TextEncoder().encode(
    `%PDF-1.4\n1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n` +
      `2 0 obj\n<< /Type /Pages /Count ${pages} /Kids [] >>\nendobj\n` +
      `${objects}${trailer}%%EOF`,
  );
}

export async function makeCompressedPdf(pages: number): Promise<Uint8Array> {
  const content = Array.from(
    { length: pages },
    (_, index) => `${index + 3} 0 obj\n<< /Type /Page /Parent 2 0 R >>\nendobj\n`,
  ).join("");
  const compressed = new Uint8Array(
    await new Response(
      new Blob([content]).stream().pipeThrough(new CompressionStream("deflate")),
    ).arrayBuffer(),
  );
  const header = new TextEncoder().encode(
    `%PDF-1.7\n1 0 obj\n<< /Type /ObjStm /N ${pages} /First 0 /Filter /FlateDecode /Length ${compressed.length} >>\nstream\n`,
  );
  const footer = new TextEncoder().encode("\nendstream\nendobj\n%%EOF");
  const output = new Uint8Array(header.length + compressed.length + footer.length);
  output.set(header, 0);
  output.set(compressed, header.length);
  output.set(footer, header.length + compressed.length);
  return output;
}

export const JPEG_BYTES = new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 0x00, 0x10, 0x4a, 0x46, 0x49, 0x46, 0x00]);

export function uuid(): string {
  return crypto.randomUUID();
}
