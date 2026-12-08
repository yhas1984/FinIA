import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { handleRequest } from "../src/index";
import { resetFirebaseCaches } from "../src/firebase";
import { resetGoogleCaches } from "../src/google";
import { resetSessionKeyCache } from "../src/session";
import { resetRateLimiter } from "../src/ai";
import { sha256Base64Url } from "../src/util";
import type { Deps } from "../src/deps";
import type { Env } from "../src/env";
import {
  JPEG_BYTES,
  jsonBody,
  makeDeps,
  makeEnv,
  makeKeys,
  makePdf,
  MemoryFirestore,
  MockFetch,
  NOW,
  request,
  signFirebaseToken,
  subscriptionPlay,
  uuid,
  type TestKeys,
} from "./helpers";

let keys: TestKeys;
const PURCHASE = "purchase_token_ai_abcdefghijklmnop";
const UID = "uid-ai";

beforeAll(async () => {
  keys = await makeKeys();
});

describe("managed AI proxy", () => {
  let env: Env;
  let db: MemoryFirestore;
  let mock: MockFetch;
  let deps: Deps;
  let session: string;
  let periodo: string;
  let tokenHash: string;

  beforeEach(async () => {
    resetFirebaseCaches();
    resetGoogleCaches();
    resetSessionKeyCache();
    resetRateLimiter();
    env = makeEnv({ GOOGLE_SERVICE_ACCOUNT_JSON: keys.serviceAccountJson });
    db = new MemoryFirestore();
    mock = new MockFetch({ keys, env, now: () => NOW });
    deps = makeDeps(env, db, mock);
    mock.playSubscription = subscriptionPlay();
    const firebaseToken = await signFirebaseToken(env, keys, { uid: UID });
    const response = await handleRequest(
      request("/v2/subscriptions/verify", {
        method: "POST",
        token: firebaseToken,
        ...jsonBody({
          package_name: "com.gastos.ingresos",
          product_type: "subs",
          product_id: "finai_ai_150",
          purchase_token: PURCHASE,
        }),
      }),
      env,
      deps,
    );
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    session = String(body.session_token);
    periodo = String(body.periodo);
    tokenHash = await sha256Base64Url(PURCHASE);
  });

  function quotaPath(): string {
    return `ai_quotas/${tokenHash}_${periodo}`;
  }

  function setUsed(escaneos: number, consultas = 0): void {
    const existing = db.docs.get(quotaPath());
    db.docs.set(quotaPath(), {
      ...(existing ?? {}),
      token_hash: tokenHash,
      uid: UID,
      periodo,
      inicio_ms: NOW,
      reinicia_en_ms: Date.parse("2027-01-08T12:00:00Z"),
      escaneos_usados: escaneos,
      escaneos_limite: 150,
      consultas_usadas: consultas,
      consultas_limite: 150,
      actualizado_en_ms: NOW,
    });
  }

  function ocr(
    key: string,
    bytes: Uint8Array = JPEG_BYTES,
    mime = "image/jpeg",
    metadata: Record<string, string> = { pais_fiscal: "ES" },
  ): Promise<Response> {
    const form = new FormData();
    form.append("archivo", new File([bytes.buffer as ArrayBuffer], "documento", { type: mime }));
    form.append("metadata", JSON.stringify(metadata));
    return handleRequest(
      request("/v2/ai/ocr", {
        method: "POST",
        token: session,
        headers: {
          "x-idempotency-key": key,
          "x-app-package": env.PLAY_PACKAGE_NAME,
        },
        body: form,
      }),
      env,
      deps,
    );
  }

  function chat(key: string, body: Record<string, unknown>): Promise<Response> {
    return handleRequest(
      request("/v2/ai/chat", {
        method: "POST",
        token: session,
        headers: {
          "x-idempotency-key": key,
          "x-app-package": env.PLAY_PACKAGE_NAME,
        },
        ...jsonBody(body),
      }),
      env,
      deps,
    );
  }

  it("runs OCR on an image and consumes one scan", async () => {
    const response = await ocr(uuid());
    expect(response.status).toBe(200);
    expect(response.headers.get("x-finai-escaneos-restantes")).toBe("149");
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.ok).toBe(true);
    expect(body.modelo_usado).toBe("gemini-3.5-flash-lite");
    expect(body.escalado_a_flash).toBe(false);
    expect(body.unidades_consumidas).toBe(1);
    expect(body.paginas_detectadas).toBe(1);
    expect((body.resultado_json as Record<string, unknown>).tipo_documento).toBe("ticket");
    expect(mock.geminiCalls).toHaveLength(1);
  });

  it("charges one scan per five PDF pages", async () => {
    const response = await ocr(uuid(), makePdf(6), "application/pdf");
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.paginas_detectadas).toBe(6);
    expect(body.unidades_consumidas).toBe(2);
    expect((body.cuota_restante as Record<string, number>).escaneos).toBe(148);
  });

  it("rejects a PDF over twenty pages without calling Gemini or consuming quota", async () => {
    const response = await ocr(uuid(), makePdf(21), "application/pdf");
    expect(response.status).toBe(422);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe("ENTRADA_INVALIDA");
    expect(mock.geminiCalls).toHaveLength(0);
    expect(db.docs.get(quotaPath())?.escaneos_usados).toBe(0);
  });

  it("rejects encrypted PDFs", async () => {
    const response = await ocr(uuid(), makePdf(2, { encrypted: true }), "application/pdf");
    expect(response.status).toBe(422);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe("ENTRADA_INVALIDA");
    expect(mock.geminiCalls).toHaveLength(0);
  });

  it("rejects forged magic bytes and missing idempotency keys", async () => {
    const forged = await ocr(uuid(), new Uint8Array([1, 2, 3, 4, 5]), "image/jpeg");
    expect(forged.status).toBe(400);

    const noKey = await handleRequest(
      request("/v2/ai/ocr", {
        method: "POST",
        token: session,
        headers: { "x-app-package": env.PLAY_PACKAGE_NAME },
        body: (() => {
          const form = new FormData();
          form.append("archivo", new File([JPEG_BYTES.buffer as ArrayBuffer], "x", { type: "image/jpeg" }));
          return form;
        })(),
      }),
      env,
      deps,
    );
    expect(noKey.status).toBe(400);
  });

  it("returns structured CUOTA_AGOTADA with quota headers", async () => {
    setUsed(150);
    const response = await ocr(uuid());
    expect(response.status).toBe(429);
    expect(response.headers.get("x-finai-escaneos-restantes")).toBe("0");
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.codigo).toBe("CUOTA_AGOTADA");
    expect(body.fecha_reinicio).toBe("2027-01-08T12:00:00Z");
    expect(body.fallback).toEqual({ modo_manual_disponible: true, byok_disponible: true });
    expect(mock.geminiCalls).toHaveLength(0);
  });

  it("marks the 80% warning header", async () => {
    setUsed(120);
    const response = await ocr(uuid());
    expect(response.status).toBe(200);
    expect(response.headers.get("x-finai-aviso-80")).toBe("true");
    expect(((await response.json()) as Record<string, unknown>).aviso_80_por_ciento).toBe(true);
  });

  it("rejects an image over 6 MiB", async () => {
    const oversized = new Uint8Array(6 * 1024 * 1024 + 1);
    oversized.set(JPEG_BYTES);
    const response = await ocr(uuid(), oversized, "image/jpeg");
    expect(response.status).toBe(413);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe("ENTRADA_INVALIDA");
    expect(mock.geminiCalls).toHaveLength(0);
  });

  it("replays a completed idempotent request without charging twice", async () => {
    const key = uuid();
    const first = await ocr(key);
    expect(first.status).toBe(200);
    const second = await ocr(key);
    expect(second.status).toBe(200);
    expect(await second.json()).toEqual(await first.json());
    expect(mock.geminiCalls).toHaveLength(1);
    expect(db.docs.get(quotaPath())?.escaneos_usados).toBe(1);
    expect(db.docs.get(`ai_idempotency/${key}`)?.respuesta_body).toBeUndefined();
  });

  it("rejects the same idempotency key with a different payload", async () => {
    const key = uuid();
    expect((await ocr(key)).status).toBe(200);
    const conflict = await ocr(key, makePdf(2), "application/pdf");
    expect(conflict.status).toBe(409);
    expect(((await conflict.json()) as Record<string, unknown>).codigo).toBe(
      "CONFLICTO_IDEMPOTENCIA",
    );
  });

  it("keeps quota atomic under concurrent requests", async () => {
    setUsed(149);
    const [first, second] = await Promise.all([ocr(uuid()), ocr(uuid())]);
    const statuses = [first.status, second.status].sort();
    expect(statuses).toEqual([200, 429]);
    expect(db.docs.get(quotaPath())?.escaneos_usados).toBe(150);
    expect(mock.geminiCalls).toHaveLength(1);
  });

  it("escalates to 3.6 Flash when the lite model returns invalid JSON", async () => {
    mock.geminiHandler = ({ index }) =>
      index === 0
        ? { text: "esto no es json" }
        : { text: '{"tipo_documento":"ticket","total":9.99}' };
    const response = await ocr(uuid());
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.modelo_usado).toBe("gemini-3.6-flash");
    expect(body.escalado_a_flash).toBe(true);
    expect(mock.geminiCalls.map((call) => call.model)).toEqual([
      "gemini-3.5-flash-lite",
      "gemini-3.6-flash",
    ]);
  });

  it("refunds the scan after two provider failures", async () => {
    mock.geminiHandler = () => ({ status: 500 });
    const response = await ocr(uuid());
    expect(response.status).toBe(502);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe("ERROR_PROVEEDOR_IA");
    expect(response.headers.get("x-finai-escaneos-restantes")).toBe("150");
    expect(db.docs.get(quotaPath())?.escaneos_usados).toBe(0);
    expect(mock.geminiCalls).toHaveLength(2);
  });

  it("refunds the scan after a provider timeout", async () => {
    mock.geminiHandler = () => ({ throwAbort: true });
    const response = await ocr(uuid());
    expect(response.status).toBe(504);
    expect(db.docs.get(quotaPath())?.escaneos_usados).toBe(0);
  });

  it("does not refund an unreadable document", async () => {
    mock.geminiHandler = () => ({ text: "no-json" });
    const response = await ocr(uuid());
    expect(response.status).toBe(422);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe("DOCUMENTO_ILEGIBLE");
    expect(db.docs.get(quotaPath())?.escaneos_usados).toBe(1);
    expect(mock.geminiCalls).toHaveLength(2);
  });

  it("never routes to the forbidden 3.8 Flash model, even if configured", async () => {
    env = { ...env, GEMINI_OCR_MODEL: "gemini-3.8-flash" };
    deps = makeDeps(env, db, mock);
    const response = await ocr(uuid());
    expect(response.status).toBe(200);
    expect(mock.geminiCalls.some((call) => call.model.includes("3.8"))).toBe(false);
    expect(mock.geminiCalls[0].model).toBe("gemini-3.5-flash-lite");
  });

  it("uploads large documents to the Gemini Files API", async () => {
    env = { ...env, GEMINI_UPLOAD_THRESHOLD_BYTES: "1" };
    deps = makeDeps(env, db, mock);
    const response = await ocr(uuid(), makePdf(2), "application/pdf");
    expect(response.status).toBe(200);
    const body = (mock.geminiCalls[0].body as {
      contents: Array<{ parts: Array<Record<string, unknown>> }>;
    }).contents[0];
    expect(body.parts.some((part) => "fileData" in part)).toBe(true);
    expect(mock.calls.some((call) => call.url.includes("/gemini-upload/session/1"))).toBe(true);
  });

  it("runs chat and consumes one query", async () => {
    const response = await chat(uuid(), {
      modo: "chat",
      mensajes: [{ rol: "user", texto: "¿Cuánto gasté este mes?" }],
    });
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.respuesta_texto).toBe("Respuesta de FinAI");
    expect(body.unidades_consumidas).toBe(1);
    expect((body.cuota_restante as Record<string, number>).consultas).toBe(149);
    expect(mock.geminiCalls[0].model).toBe("gemini-3.5-flash-lite");
  });

  it("enforces chat message and size limits", async () => {
    const tooMany = await chat(uuid(), {
      modo: "chat",
      mensajes: Array.from({ length: 13 }, () => ({ rol: "user", texto: "hola" })),
    });
    expect(tooMany.status).toBe(422);

    const tooLong = await chat(uuid(), {
      modo: "chat",
      mensajes: [{ rol: "user", texto: "x".repeat(2001) }],
    });
    expect(tooLong.status).toBe(422);

    const tooLarge = await chat(uuid(), {
      modo: "chat",
      mensajes: Array.from({ length: 9 }, () => ({ rol: "user", texto: "y".repeat(1900) })),
    });
    expect(tooLarge.status).toBe(422);
    expect(mock.geminiCalls).toHaveLength(0);
  });

  it("refunds a query when Gemini fails", async () => {
    mock.geminiHandler = () => ({ status: 503 });
    const response = await chat(uuid(), {
      modo: "chat",
      mensajes: [{ rol: "user", texto: "hola" }],
    });
    expect(response.status).toBe(502);
    expect(db.docs.get(quotaPath())?.consultas_usadas).toBe(0);
  });

  it("rejects a package mismatch", async () => {
    const response = await handleRequest(
      request("/v2/ai/chat", {
        method: "POST",
        token: session,
        headers: {
          "x-idempotency-key": uuid(),
          "x-app-package": "com.other.app",
        },
        ...jsonBody({ modo: "chat", mensajes: [{ rol: "user", texto: "hola" }] }),
      }),
      env,
      deps,
    );
    expect(response.status).toBe(400);
  });

  it("never logs purchase tokens, session tokens, API keys or emails", async () => {
    const spy = vi.spyOn(console, "log").mockImplementation(() => undefined);
    await ocr(uuid());
    const output = spy.mock.calls.map((args) => args.join(" ")).join("\n");
    spy.mockRestore();
    expect(output).not.toContain(PURCHASE);
    expect(output).not.toContain(session);
    expect(output).not.toContain(env.GEMINI_API_KEY);
    expect(output).not.toContain(`${UID}@example.com`);
  });
});
