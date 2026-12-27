import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { handleRequest } from "../src/index";
import { resetFirebaseCaches } from "../src/firebase";
import { resetGoogleCaches } from "../src/google";
import { resetSessionKeyCache } from "../src/session";
import { resetRateLimiter } from "../src/rate-limit";
import { sha256Base64Url, sha256Hex } from "../src/util";
import { ocrResponseSchema } from "../src/gemini-schema";
import type { Deps } from "../src/deps";
import type { Env } from "../src/env";
import {
  JPEG_BYTES,
  jsonBody,
  makeCompressedPdf,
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
const DEVICE = "device-ai-0001";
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
        headers: { "x-device-instance-id": DEVICE },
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
          "x-device-instance-id": DEVICE,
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
          "x-device-instance-id": DEVICE,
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
    expect(body.modelo_usado).toBe("gemini-helium");
    expect(body.uso_modelo_respaldo).toBe(false);
    expect(body.escalado_a_flash).toBe(false);
    expect(body.unidades_consumidas).toBe(1);
    expect(body.paginas_detectadas).toBe(1);
    expect((body.resultado_json as Record<string, unknown>).tipo_documento).toBe("ticket");
    // Los clientes vc47/vc48 leen `texto`; debe contener el documento, no el sobre.
    expect(typeof body.texto).toBe("string");
    expect((JSON.parse(body.texto as string) as Record<string, unknown>).tipo_documento).toBe("ticket");
    expect(mock.geminiCalls).toHaveLength(1);
    expect(db.docs.get(quotaPath())?.uid).toBeUndefined();
  });

  it("never stores uid in ai_quotas", async () => {
    expect((await ocr(uuid())).status).toBe(200);
    expect(db.docs.get(quotaPath())?.uid).toBeUndefined();
    expect(db.docs.get(quotaPath())?.token_hash).toBe(tokenHash);
    expect(db.docs.get(quotaPath())?.periodo).toBe(periodo);

    expect(
      (
        await chat(uuid(), {
          modo: "chat",
          mensajes: ["hola"],
        })
      ).status,
    ).toBe(200);
    const quota = db.docs.get(quotaPath());
    expect(quota?.uid).toBeUndefined();
    expect(quota?.token_hash).toBe(tokenHash);
  });

  it("sends the full Android OCR schema, including payroll, NIF and tax detail", async () => {
    const response = await ocr(uuid());
    expect(response.status).toBe(200);
    const schema = (mock.geminiCalls[0].body as {
      generationConfig: { responseSchema: Record<string, unknown> };
    }).generationConfig.responseSchema;
    const properties = schema.properties as Record<string, unknown>;
    for (const field of [
      "detalle_nomina",
      "nif_emisor",
      "nif_receptor",
      "tipo_iva",
      "devengado",
      "liquido",
      "base_cotizacion",
      "seguridad_social",
      "referencia_nomina",
      "identificador_trabajador",
      "periodo_liquidacion",
      "tipo_pago",
      "precios_impuestos",
      "impuestos_completos",
      "productos_completos",
      "impuestos",
    ]) {
      expect(properties[field]).toBeTruthy();
    }
    const product = (properties.productos as { items: { properties: Record<string, unknown> } }).items;
    expect(product.properties.impuestos).toBeTruthy();
    const tax = (properties.impuestos as { items: { properties: Record<string, unknown> } }).items;
    expect(tax.properties.tratamiento).toBeTruthy();
    expect(
      (ocrResponseSchema(false) as { properties: Record<string, unknown> }).properties.detalle_nomina,
    ).toBeTruthy();
  });

  it("returns payroll detail from a managed OCR response", async () => {
    const payroll = {
      tipo_documento: "nomina",
      pais: "ES",
      moneda: "EUR",
      fecha: "2026-11-30",
      empresa: "ACME SL",
      proveedor: "",
      categoria: "Ingresos",
      subcategoria: "Nómina",
      nif_emisor: "B12345678",
      nif_receptor: "12345678Z",
      total: 1500,
      devengado: 1800,
      liquido: 1500,
      base_cotizacion: 1700,
      seguridad_social: 120,
      referencia_nomina: "NOM-2026-11",
      identificador_trabajador: "TR-1",
      periodo_liquidacion: "2026-11-01..2026-11-30",
      tipo_pago: "ordinaria",
      detalle_nomina: {
        fecha_pago: "2026-11-30",
        conceptos_completos: true,
        conceptos: [
          {
            descripcion: "Salario base",
            tipo: "EARNING",
            tipo_deduccion: "UNKNOWN",
            importe: 1800,
            unidades: null,
            valor_base: null,
          },
        ],
      },
    };
    mock.geminiHandler = () => ({ text: JSON.stringify(payroll) });
    const response = await ocr(uuid());
    expect(response.status).toBe(200);
    const result = ((await response.json()) as Record<string, unknown>).resultado_json as Record<
      string,
      unknown
    >;
    expect(result.detalle_nomina).toBeTruthy();
    expect(result.devengado).toBe(1800);
    expect(result.liquido).toBe(1500);
    expect(result.seguridad_social).toBe(120);
    expect(result.referencia_nomina).toBe("NOM-2026-11");
    expect(result.identificador_trabajador).toBe("TR-1");
    expect(result.periodo_liquidacion).toBe("2026-11-01..2026-11-30");
    expect(result.tipo_pago).toBe("ordinaria");
  });

  it("returns NIF and tax detail from a managed invoice response", async () => {
    const invoice = {
      tipo_documento: "factura_recibida",
      pais: "ES",
      moneda: "EUR",
      fecha: "2026-12-01",
      numero_factura: "F-2026-1",
      empresa: "Proveedor SL",
      proveedor: "Proveedor SL",
      categoria: "Suministros",
      subcategoria: "Material",
      nif_emisor: "B12345678",
      nif_receptor: "12345678Z",
      base_imponible: 100,
      tipo_iva: 21,
      cuota_iva: 21,
      total: 121,
      precios_impuestos: "tax_included",
      impuestos_completos: true,
      productos_completos: true,
      impuestos: [
        {
          nombre: "IVA",
          porcentaje: 21,
          base: 100,
          importe: 21,
          tratamiento: "TAXABLE",
          efecto: "CHARGE",
        },
      ],
      productos: [
        {
          descripcion: "Material",
          cantidad: 1,
          precio_unitario: 100,
          subtotal: 100,
          iva_percent: 21,
          impuestos: [
            {
              nombre: "IVA",
              porcentaje: 21,
              base: 100,
              importe: 21,
              tratamiento: "TAXABLE",
              efecto: "CHARGE",
            },
          ],
        },
      ],
    };
    mock.geminiHandler = () => ({ text: JSON.stringify(invoice) });
    const response = await ocr(uuid());
    expect(response.status).toBe(200);
    const result = ((await response.json()) as Record<string, unknown>).resultado_json as Record<
      string,
      unknown
    >;
    expect(result.nif_emisor).toBe("B12345678");
    expect(result.nif_receptor).toBe("12345678Z");
    expect(result.tipo_iva).toBe(21);
    expect(result.cuota_iva).toBe(21);
    expect((result.impuestos as Array<Record<string, unknown>>)[0].tratamiento).toBe("TAXABLE");
    expect(
      (result.productos as Array<Record<string, unknown>>)[0].impuestos,
    ).toBeTruthy();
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

  it("accepts a valid PDF whose page objects are compressed", async () => {
    const response = await ocr(uuid(), await makeCompressedPdf(2), "application/pdf");
    expect(response.status).toBe(200);
    expect(((await response.json()) as Record<string, unknown>).paginas_detectadas).toBe(2);
  });

  it("rejects a compressed PDF with more than twenty pages instead of assuming one", async () => {
    const response = await ocr(uuid(), await makeCompressedPdf(21), "application/pdf");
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
        headers: {
          "x-app-package": env.PLAY_PACKAGE_NAME,
          "x-device-instance-id": DEVICE,
        },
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

  it("rejects an OCR body over 12 MiB before parsing the multipart", async () => {
    const oversized = new Uint8Array(12 * 1024 * 1024 + 1);
    const response = await handleRequest(
      request("/v2/ai/ocr", {
        method: "POST",
        token: session,
        headers: {
          "x-idempotency-key": uuid(),
          "x-app-package": env.PLAY_PACKAGE_NAME,
          "x-device-instance-id": DEVICE,
          "content-type": "multipart/form-data; boundary=----finai",
          "content-length": String(oversized.length),
        },
        body: oversized,
      }),
      env,
      deps,
    );
    expect(response.status).toBe(413);
    expect(mock.geminiCalls).toHaveLength(0);
  });

  it("rejects a chunked OCR body without Content-Length", async () => {
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(new Uint8Array(12 * 1024 * 1024 + 1));
        controller.close();
      },
    });
    const chunked = new Request("https://worker.test/v2/ai/ocr", {
      method: "POST",
      headers: {
        authorization: `Bearer ${session}`,
        "x-idempotency-key": uuid(),
        "x-app-package": env.PLAY_PACKAGE_NAME,
        "x-device-instance-id": DEVICE,
        "content-type": "multipart/form-data; boundary=----finai",
      },
      body: stream,
      duplex: "half",
    } as RequestInit & { duplex: "half" });
    const response = await handleRequest(chunked, env, deps);
    expect(response.status).toBe(413);
    expect(mock.geminiCalls).toHaveLength(0);
  });

  it("rejects a completed idempotent request without charging twice", async () => {
    const key = uuid();
    const first = await ocr(key);
    expect(first.status).toBe(200);
    const second = await ocr(key);
    expect(second.status).toBe(409);
    expect(((await second.json()) as Record<string, unknown>).codigo).toBe("CONFLICTO_IDEMPOTENCIA");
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

  it("falls back to 3.8 Flash when Helium returns invalid JSON", async () => {
    mock.geminiHandler = ({ index }) =>
      index === 0
        ? { text: "esto no es json" }
        : { text: '{"tipo_documento":"ticket","total":9.99}' };
    const response = await ocr(uuid());
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.modelo_usado).toBe("gemini-3.8-flash");
    expect(body.uso_modelo_respaldo).toBe(true);
    expect(body.escalado_a_flash).toBe(true);
    expect(mock.geminiCalls.map((call) => call.model)).toEqual([
      "gemini-helium",
      "gemini-3.8-flash",
    ]);
  });

  it("refunds the scan after two provider failures", async () => {
    mock.geminiHandler = () => ({ status: 500 });
    const response = await ocr(uuid());
    expect(response.status).toBe(502);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe("ERROR_PROVEEDOR_IA");
    expect(response.headers.get("x-finai-escaneos-restantes")).toBe("150");
    expect(db.docs.get(quotaPath())?.escaneos_usados).toBe(0);
    expect(mock.geminiCalls.map((call) => call.model)).toEqual([
      "gemini-helium",
      "gemini-3.8-flash",
    ]);
  });

  it("refunds the scan after a provider timeout", async () => {
    mock.geminiHandler = () => ({ throwAbort: true });
    const response = await ocr(uuid());
    expect(response.status).toBe(504);
    expect(db.docs.get(quotaPath())?.escaneos_usados).toBe(0);
    expect(mock.geminiCalls.map((call) => call.model)).toEqual([
      "gemini-helium",
      "gemini-3.8-flash",
    ]);
  });

  it("does not refund an unreadable document", async () => {
    mock.geminiHandler = () => ({ text: "no-json" });
    const response = await ocr(uuid());
    expect(response.status).toBe(422);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe("DOCUMENTO_ILEGIBLE");
    expect(db.docs.get(quotaPath())?.escaneos_usados).toBe(1);
    expect(mock.geminiCalls).toHaveLength(2);
  });

  it("honors a custom configured GEMINI_OCR_MODEL", async () => {
    env = { ...env, GEMINI_OCR_MODEL: "gemini-custom-ocr-primary" };
    deps = makeDeps(env, db, mock);
    const response = await ocr(uuid());
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.modelo_usado).toBe("gemini-custom-ocr-primary");
    expect(body.uso_modelo_respaldo).toBe(false);
    expect(mock.geminiCalls[0].model).toBe("gemini-custom-ocr-primary");
  });

  it("uses gemini-helium configured for OCR and calls Gemini with it", async () => {
    env = {
      ...env,
      GEMINI_OCR_MODEL: "gemini-helium",
      GEMINI_OCR_FALLBACK_MODEL: "gemini-3.8-flash",
    };
    deps = makeDeps(env, db, mock);
    const response = await ocr(uuid());
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.modelo_usado).toBe("gemini-helium");
    expect(body.uso_modelo_respaldo).toBe(false);
    expect(mock.geminiCalls).toHaveLength(1);
    expect(mock.geminiCalls[0].model).toBe("gemini-helium");
  });

  it("falls back to 3.8 Flash when Helium returns 429 rate limit", async () => {
    mock.geminiHandler = ({ index }) =>
      index === 0
        ? {
            status: 429,
            body: {
              error: {
                message: "Quota exceeded for model",
                details: [
                  {
                    violations: [
                      {
                        quotaMetric: "generativelanguage.googleapis.com/generate_content_free_tier_requests",
                        quotaId: "GenerateRequestsPerMinutePerProjectPerModel-FreeTier",
                        quotaDimensions: { model: "gemini-helium" },
                      },
                    ],
                  },
                ],
              },
            },
          }
        : { text: '{"tipo_documento":"ticket","total":15.4,"moneda":"EUR"}' };
    const response = await ocr(uuid());
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.modelo_usado).toBe("gemini-3.8-flash");
    expect(body.uso_modelo_respaldo).toBe(true);
    expect(body.escalado_a_flash).toBe(true);
    expect(mock.geminiCalls.map((call) => call.model)).toEqual([
      "gemini-helium",
      "gemini-3.8-flash",
    ]);
    expect(db.docs.get(quotaPath())?.escaneos_usados).toBe(1);
  });

  it("falls back to 3.8 Flash on the real 429 daily per-model Gemini payload containing billing text", async () => {
    mock.geminiHandler = ({ index }) =>
      index === 0
        ? {
            status: 429,
            body: {
              error: {
                code: 429,
                message:
                  "You exceeded your current quota, please check your plan and billing details. For more information on this error, head to: https://ai.google.dev/gemini-api/docs/rate-limits.",
                status: "RESOURCE_EXHAUSTED",
                details: [
                  {
                    "@type": "type.googleapis.com/google.rpc.QuotaFailure",
                    violations: [
                      {
                        quotaMetric:
                          "generativelanguage.googleapis.com/generate_content_free_tier_requests",
                        quotaId: "GenerateRequestsPerDayPerProjectPerModel-FreeTier",
                        quotaDimensions: {
                          location: "global",
                          model: "gemini-helium",
                        },
                      },
                    ],
                  },
                ],
              },
            },
          }
        : { text: '{"tipo_documento":"ticket","total":14.2,"moneda":"EUR"}' };
    const response = await ocr(uuid());
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.modelo_usado).toBe("gemini-3.8-flash");
    expect(body.uso_modelo_respaldo).toBe(true);
    expect(body.escalado_a_flash).toBe(true);
    expect(mock.geminiCalls.map((call) => call.model)).toEqual([
      "gemini-helium",
      "gemini-3.8-flash",
    ]);
    expect(db.docs.get(quotaPath())?.escaneos_usados).toBe(1);
  });

  it("falls back on generic 429 billing-details text without details, but stops on spending cap", async () => {
    mock.geminiHandler = ({ index }) =>
      index === 0
        ? {
            status: 429,
            body: {
              error: {
                message:
                  "You exceeded your current quota, please check your plan and billing details.",
              },
            },
          }
        : { text: '{"tipo_documento":"ticket","total":5.5,"moneda":"EUR"}' };
    const recovered = await ocr(uuid());
    expect(recovered.status).toBe(200);
    expect(((await recovered.json()) as Record<string, unknown>).modelo_usado).toBe(
      "gemini-3.8-flash",
    );

    mock.geminiCalls.length = 0;
    mock.geminiHandler = () => ({
      status: 429,
      body: { error: { message: "Spending cap exceeded for this project" } },
    });
    const capped = await ocr(uuid());
    expect(capped.status).toBe(502);
    expect(mock.geminiCalls).toHaveLength(1);
    expect(db.docs.get(quotaPath())?.escaneos_usados).toBe(1);
  });

  it("bounds total OCR time across upload and fallback and runs cleanup in waitUntil", async () => {
    let clockMs = NOW;
    const background: Array<Promise<unknown>> = [];
    env = { ...env, GEMINI_UPLOAD_THRESHOLD_BYTES: "1" };
    deps = makeDeps(env, db, mock, () => clockMs, (promise) => {
      background.push(promise);
    });
    mock.uploadStart = () => {
      clockMs += 8_000;
      return new Response(JSON.stringify({ file: { name: "files/uploaded-1" } }), {
        status: 200,
        headers: {
          "content-type": "application/json",
          "x-goog-upload-url": "https://mock.test/gemini-upload/session/1",
        },
      });
    };
    mock.geminiHandler = ({ index }) => {
      if (index === 0) {
        clockMs += 25_000;
        return { throwAbort: true };
      }
      return {
        text: '{"tipo_documento":"factura_recibida","total":42.0,"document_count":1,"moneda":"EUR"}',
      };
    };

    const response = await ocr(uuid(), makePdf(1), "application/pdf");
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.modelo_usado).toBe("gemini-3.8-flash");
    expect(body.uso_modelo_respaldo).toBe(true);
    expect(mock.geminiCalls.map((call) => call.model)).toEqual([
      "gemini-helium",
      "gemini-3.8-flash",
    ]);
    expect(background).toHaveLength(1);
    await Promise.all(background);
    const uploadCall = mock.calls.find((call) => call.url.endsWith("/files"));
    const deleteCall = mock.calls.find((call) => call.url.includes("/gemini/v1beta/files/"));
    expect(uploadCall?.init?.signal).toBeInstanceOf(AbortSignal);
    expect(deleteCall?.init?.signal).toBeInstanceOf(AbortSignal);
  });

  it("aborts before fallback with 504 and refunds quota when the 50s total budget is exhausted", async () => {
    let clockMs = NOW;
    env = { ...env, GEMINI_UPLOAD_THRESHOLD_BYTES: "1" };
    deps = makeDeps(env, db, mock, () => clockMs);
    mock.uploadStart = () => {
      clockMs += 10_000;
      return new Response(JSON.stringify({ file: { name: "files/uploaded-1" } }), {
        status: 200,
        headers: {
          "content-type": "application/json",
          "x-goog-upload-url": "https://mock.test/gemini-upload/session/1",
        },
      });
    };
    mock.geminiHandler = () => {
      clockMs += 40_000;
      return { throwAbort: true };
    };

    const response = await ocr(uuid(), makePdf(1), "application/pdf");
    expect(response.status).toBe(504);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe("ERROR_PROVEEDOR_IA");
    expect(mock.geminiCalls.map((call) => call.model)).toEqual(["gemini-helium"]);
    expect(db.docs.get(quotaPath())?.escaneos_usados).toBe(0);
  });

  it("keeps escalado_a_flash false even if fallback is configured to 3.6 Flash", async () => {
    env = { ...env, GEMINI_OCR_FALLBACK_MODEL: "gemini-3.6-flash" };
    deps = makeDeps(env, db, mock);
    mock.geminiHandler = ({ index }) =>
      index === 0
        ? { status: 503 }
        : { text: '{"tipo_documento":"ticket","total":11.0,"moneda":"EUR"}' };
    const response = await ocr(uuid());
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.modelo_usado).toBe("gemini-3.6-flash");
    expect(body.uso_modelo_respaldo).toBe(true);
    expect(body.escalado_a_flash).toBe(false);
    expect(mock.geminiCalls.map((call) => call.model)).toEqual([
      "gemini-helium",
      "gemini-3.6-flash",
    ]);
  });

  it("does not fall back and refunds when Gemini returns a global quota 429", async () => {
    mock.geminiHandler = () => ({
      status: 429,
      body: {
        error: {
          message: "Project spend limit reached",
          details: [
            {
              violations: [
                {
                  quotaMetric: "generativelanguage.googleapis.com/generate_requests_per_day",
                  quotaId: "GenerateRequestsPerDayPerProject",
                },
              ],
            },
          ],
        },
      },
    });
    const response = await ocr(uuid());
    expect(response.status).toBe(502);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe("ERROR_PROVEEDOR_IA");
    expect(mock.geminiCalls).toHaveLength(1);
    expect(db.docs.get(quotaPath())?.escaneos_usados).toBe(0);
  });

  it("does not fall back and refunds on 403 or API_KEY_INVALID errors", async () => {
    mock.geminiHandler = () => ({
      status: 403,
      body: {
        error: {
          message: "API key expired",
          details: [{ reason: "API_KEY_EXPIRED" }],
        },
      },
    });
    const forbidden = await ocr(uuid());
    expect(forbidden.status).toBe(502);
    expect(mock.geminiCalls).toHaveLength(1);
    expect(db.docs.get(quotaPath())?.escaneos_usados).toBe(0);

    mock.geminiCalls.length = 0;
    mock.geminiHandler = () => ({
      status: 400,
      body: {
        error: {
          message: "API key not valid",
          details: [{ reason: "API_KEY_INVALID" }],
        },
      },
    });
    const badKey = await ocr(uuid());
    expect(badKey.status).toBe(502);
    expect(mock.geminiCalls).toHaveLength(1);
    expect(db.docs.get(quotaPath())?.escaneos_usados).toBe(0);
  });

  it("falls back to 3.8 Flash when Helium returns 404", async () => {
    mock.geminiHandler = ({ index }) =>
      index === 0
        ? { status: 404 }
        : { text: '{"tipo_documento":"ticket","total":8.5,"moneda":"EUR"}' };
    const response = await ocr(uuid());
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.modelo_usado).toBe("gemini-3.8-flash");
    expect(body.uso_modelo_respaldo).toBe(true);
    expect(mock.geminiCalls.map((call) => call.model)).toEqual([
      "gemini-helium",
      "gemini-3.8-flash",
    ]);
  });

  it("falls back to 3.8 Flash when Helium times out", async () => {
    mock.geminiHandler = ({ index }) =>
      index === 0
        ? { throwAbort: true }
        : { text: '{"tipo_documento":"ticket","total":19.0,"moneda":"EUR"}' };
    const response = await ocr(uuid());
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.modelo_usado).toBe("gemini-3.8-flash");
    expect(body.uso_modelo_respaldo).toBe(true);
    expect(mock.geminiCalls.map((call) => call.model)).toEqual([
      "gemini-helium",
      "gemini-3.8-flash",
    ]);
  });

  it("falls back to 3.8 Flash when Helium returns 503", async () => {
    mock.geminiHandler = ({ index }) =>
      index === 0
        ? { status: 503 }
        : { text: '{"tipo_documento":"ticket","total":21.25,"moneda":"EUR"}' };
    const response = await ocr(uuid());
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.modelo_usado).toBe("gemini-3.8-flash");
    expect(body.uso_modelo_respaldo).toBe(true);
    expect(mock.geminiCalls.map((call) => call.model)).toEqual([
      "gemini-helium",
      "gemini-3.8-flash",
    ]);
  });

  it("sends thinkingConfig and high mediaResolution in OCR generationConfig", async () => {
    const fast = await ocr(uuid(), JPEG_BYTES, "image/jpeg", { pais_fiscal: "ES" });
    expect(fast.status).toBe(200);
    const fastConfig = (
      mock.geminiCalls[0].body as {
        generationConfig: {
          thinkingConfig?: { thinkingLevel?: string };
          mediaResolution?: string;
        };
      }
    ).generationConfig;
    expect(fastConfig.thinkingConfig).toEqual({ thinkingLevel: "low" });
    expect(fastConfig.mediaResolution).toBe("MEDIA_RESOLUTION_HIGH");

    mock.geminiCalls.length = 0;
    const thorough = await ocr(uuid(), JPEG_BYTES, "image/jpeg", {
      pais_fiscal: "ES",
      perfil_ocr: "thorough",
    });
    expect(thorough.status).toBe(200);
    const thoroughConfig = (
      mock.geminiCalls[0].body as {
        generationConfig: {
          thinkingConfig?: { thinkingLevel?: string };
          mediaResolution?: string;
        };
      }
    ).generationConfig;
    expect(thoroughConfig.thinkingConfig).toEqual({ thinkingLevel: "medium" });
    expect(thoroughConfig.mediaResolution).toBe("MEDIA_RESOLUTION_HIGH");
  });

  it("uses gemini-helium configured for chat and calls Gemini with it", async () => {
    env = {
      ...env,
      GEMINI_CHAT_MODEL: "gemini-helium",
      GEMINI_CHAT_FALLBACK_MODEL: "gemini-3.8-flash",
    };
    deps = makeDeps(env, db, mock);
    const response = await chat(uuid(), {
      modo: "chat",
      mensajes: [{ rol: "user", texto: "hola" }],
    });
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.modelo_usado).toBe("gemini-helium");
    expect(mock.geminiCalls[0].model).toBe("gemini-helium");
  });

  it("keeps gemini-4-hydrogen accepted for chat rollback", async () => {
    env = { ...env, GEMINI_CHAT_MODEL: "gemini-4-hydrogen" };
    deps = makeDeps(env, db, mock);
    const response = await chat(uuid(), {
      modo: "chat",
      mensajes: [{ rol: "user", texto: "hola" }],
    });
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.modelo_usado).toBe("gemini-4-hydrogen");
    expect(mock.geminiCalls[0].model).toBe("gemini-4-hydrogen");
  });

  it("keeps chat on Helium if GEMINI_CHAT_MODEL is unknown", async () => {
    env = { ...env, GEMINI_CHAT_MODEL: "gemini-9-unknown" };
    deps = makeDeps(env, db, mock);
    const response = await chat(uuid(), {
      modo: "chat",
      mensajes: [{ rol: "user", texto: "hola" }],
    });
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.modelo_usado).toBe("gemini-helium");
    expect(mock.geminiCalls[0].model).toBe("gemini-helium");
  });

  it("falls back to gemini-3.8-flash if gemini-helium chat fails", async () => {
    env = {
      ...env,
      GEMINI_CHAT_MODEL: "gemini-helium",
      GEMINI_CHAT_FALLBACK_MODEL: "gemini-3.8-flash",
    };
    deps = makeDeps(env, db, mock);
    mock.geminiHandler = ({ index }) => (index === 0 ? { status: 503 } : { text: "Respuesta de respaldo" });
    const response = await chat(uuid(), {
      modo: "chat",
      mensajes: [{ rol: "user", texto: "hola" }],
    });
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.modelo_usado).toBe("gemini-3.8-flash");
    expect(body.respuesta_texto).toBe("Respuesta de respaldo");
    expect(mock.geminiCalls.map((call) => call.model)).toEqual([
      "gemini-helium",
      "gemini-3.8-flash",
    ]);
  });

  it.each([
    { status: 403, message: "Invalid credential" },
    { status: 400, message: "Invalid request" },
    { status: 429, message: "Project spend limit reached" },
  ])("returns chat quota without sending a second request after $status", async ({ status, message }) => {
    mock.geminiHandler = () => ({ status, body: { error: { message } } });
    const response = await chat(uuid(), {
      modo: "chat",
      mensajes: [{ rol: "user", texto: "hola" }],
    });
    expect(response.status).toBe(502);
    expect(mock.geminiCalls).toHaveLength(1);
    expect(db.docs.get(quotaPath())?.consultas_usadas).toBe(0);
  });

  it("does not chain a second chat attempt after a timeout and refunds quota", async () => {
    env = { ...env, GEMINI_CHAT_MODEL: "gemini-helium" };
    deps = makeDeps(env, db, mock);
    mock.geminiHandler = () => ({ throwAbort: true });
    const response = await chat(uuid(), {
      modo: "chat",
      mensajes: [{ rol: "user", texto: "hola" }],
    });
    expect(response.status).toBe(504);
    expect(mock.geminiCalls.map((call) => call.model)).toEqual(["gemini-helium"]);
    expect(db.docs.get(quotaPath())?.consultas_usadas).toBe(0);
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

  it("sends the full query rules with today's date when modo is query", async () => {
    const response = await chat(uuid(), {
      modo: "query",
      mensajes: [{ rol: "user", texto: "¿Cuánto gasté en noviembre?" }],
    });
    expect(response.status).toBe(200);
    const body = mock.geminiCalls[0].body as {
      systemInstruction?: { parts?: Array<{ text?: string }> };
      generationConfig?: { responseMimeType?: string };
    };
    const system = body.systemInstruction?.parts?.[0]?.text ?? "";
    expect(system).toContain("Hoy es ");
    expect(system).toContain("NUNCA devuelvas el nombre del mes");
    expect(system).toContain("subcategoria");
    expect(body.generationConfig?.responseMimeType).toBe("application/json");
  });

  it.each(["cuanto he gastado este mes?", "mi gasto de este mes", "¿Cuánto gasté este mes?",
    "Dime el total de mis gastos del mes actual", "show me my spending this month"])(
    "returns an Android ledger query without a model call for %s", async (text) => {
      const key = uuid();
      const requestBody = { modo: "chat", mensajes: [
        { rol: "user", texto: "gasto ficticio 900 EUR" },
        { rol: "model", texto: "¿Ese importe es por unidad?" },
        { rol: "user", texto: text },
      ] };
      setUsed(3, 150);
      const response = await chat(key, requestBody);
      expect(response.status).toBe(200);
      const body = await response.json() as { respuesta_texto: string, unidades_consumidas: number };
      expect(JSON.parse(body.respuesta_texto)).toEqual({
        action: "query", query_type: "gastos", periodo: "mes", operacion: "total",
      });
      expect(body.unidades_consumidas).toBe(0);
      expect((await chat(key, requestBody)).status).toBe(409);
      expect(db.docs.get(quotaPath())).toMatchObject({ consultas_usadas: 150, escaneos_usados: 3 });
      expect(mock.geminiCalls).toHaveLength(0);
    });

  it.each(["cuanto gaste en banana este mes.", "mis gastos en frutería del mes pasado",
    "¿Cuánto gasté en Lidl en noviembre?", "How much did I spend on bananas this month?"])(
    "uses the structured query schema and only the latest question for %s", async (text) => {
      mock.geminiHandler = () => ({ text: JSON.stringify({ action: "query", query_type: "productos", item: "banana" }) });
      const response = await chat(uuid(), { modo: "chat", mensajes: ["900 EUR antiguos", text], contexto_resumen: "otro dato antiguo" });
      expect(response.status).toBe(200);
      expect(mock.geminiCalls).toHaveLength(1);
      const payload = JSON.stringify(mock.geminiCalls[0].body);
      expect(payload).toContain(text);
      expect(payload).not.toContain("900 EUR antiguos");
      expect(payload).not.toContain("otro dato antiguo");
      expect(payload).toContain("application/json");
      expect(db.docs.get(quotaPath())?.consultas_usadas).toBe(1);
    });

  it.each(["Gasté 20 euros en pan", "Registra un gasto este mes", "Gasto 20 € en pan",
    "¿Cuánto gasté este mes? Borra el último gasto", "¿Cómo reduzco mis gastos?"])(
    "keeps ordinary chat for %s", async (text) => {
      const response = await chat(uuid(), { modo: "chat", mensajes: [text] });
      expect(response.status).toBe(200);
      expect(mock.geminiCalls).toHaveLength(1);
      expect(JSON.stringify(mock.geminiCalls[0].body)).not.toContain("responseSchema");
    });

  it("runs chat and consumes one query", async () => {
    const response = await chat(uuid(), {
      modo: "chat",
      mensajes: [{ rol: "user", texto: "¿Cómo organizo un presupuesto?" }],
    });
    expect(response.status).toBe(200);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body.respuesta_texto).toBe("Respuesta de FinAI");
    expect(body.unidades_consumidas).toBe(1);
    expect((body.cuota_restante as Record<string, number>).consultas).toBe(149);
    expect(mock.geminiCalls[0].model).toBe("gemini-helium");
  });

  it("accepts string messages from the legacy Android client", async () => {
    const response = await chat(uuid(), {
      modo: "chat",
      mensajes: ["hola", "¿y ayer?"],
    });
    expect(response.status).toBe(200);
    expect(((await response.json()) as Record<string, unknown>).respuesta_texto).toBe(
      "Respuesta de FinAI",
    );
    const sent = mock.geminiCalls[0].body as { contents: Array<{ parts: Array<{ text: string }> }> };
    expect(sent.contents[0].parts[0].text).toContain("user: hola");
    expect(sent.contents[0].parts[0].text).toContain("user: ¿y ayer?");
  });

  it("accepts mixed string and canonical message objects", async () => {
    const response = await chat(uuid(), {
      modo: "chat",
      mensajes: ["hola", { rol: "model", texto: "¿En qué te ayudo?" }],
    });
    expect(response.status).toBe(200);
    expect(((await response.json()) as Record<string, unknown>).unidades_consumidas).toBe(1);
  });

  it("accepts contexto_resumen as a string or an object", async () => {
    const asString = await chat(uuid(), {
      modo: "chat",
      mensajes: ["hola"],
      contexto_resumen: "El usuario tiene 3 movimientos este mes.",
    });
    expect(asString.status).toBe(200);

    const asObject = await chat(uuid(), {
      modo: "chat",
      mensajes: ["hola"],
      contexto_resumen: { hoy: "2026-12-08", perfil: "autonomo" },
    });
    expect(asObject.status).toBe(200);

    const tooLong = await chat(uuid(), {
      modo: "chat",
      mensajes: ["hola"],
      contexto_resumen: "x".repeat(4001),
    });
    expect(tooLong.status).toBe(400);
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

  it("rejects a session whose entitlement was unlinked", async () => {
    const ent = db.docs.get(`entitlements/${tokenHash}`);
    db.docs.set(`entitlements/${tokenHash}`, { ...ent, uid: null });
    const response = await ocr(uuid());
    expect(response.status).toBe(403);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe("SIN_SUSCRIPCION");
    expect(mock.geminiCalls).toHaveLength(0);
  });

  it("rejects a session after the account was deleted", async () => {
    const firebaseToken = await signFirebaseToken(env, keys, { uid: UID, authTime: NOW });
    const deleted = await handleRequest(
      request("/v2/account", { method: "DELETE", token: firebaseToken }),
      env,
      deps,
    );
    expect(deleted.status).toBe(200);
    const response = await ocr(uuid());
    expect(response.status).toBe(403);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe("SIN_SUSCRIPCION");
  });

  it("rejects an idempotency key owned by another account", async () => {
    const key = uuid();
    expect((await ocr(key)).status).toBe(200);

    const otherUid = "uid-other-ai";
    const otherToken = "purchase_token_other_ai_abcdefghijklmnop";
    const otherFirebase = await signFirebaseToken(env, keys, { uid: otherUid });
    mock.playSubscription = subscriptionPlay();
    const verified = await handleRequest(
      request("/v2/subscriptions/verify", {
        method: "POST",
        token: otherFirebase,
        headers: { "x-device-instance-id": DEVICE },
        ...jsonBody({
          package_name: "com.gastos.ingresos",
          product_type: "subs",
          product_id: "finai_ai_150",
          purchase_token: otherToken,
        }),
      }),
      env,
      deps,
    );
    expect(verified.status).toBe(200);
    const otherSession = String(((await verified.json()) as Record<string, unknown>).session_token);

    const form = new FormData();
    form.append("archivo", new File([JPEG_BYTES.buffer as ArrayBuffer], "documento", { type: "image/jpeg" }));
    form.append("metadata", JSON.stringify({ pais_fiscal: "ES" }));
    const conflict = await handleRequest(
      request("/v2/ai/ocr", {
        method: "POST",
        token: otherSession,
        headers: {
          "x-idempotency-key": key,
          "x-app-package": env.PLAY_PACKAGE_NAME,
          "x-device-instance-id": DEVICE,
        },
        body: form,
      }),
      env,
      deps,
    );
    expect(conflict.status).toBe(409);
    expect(((await conflict.json()) as Record<string, unknown>).codigo).toBe("CONFLICTO_IDEMPOTENCIA");
  });

  it("recovers an orphaned in-flight lease without double charging", async () => {
    const key = uuid();
    setUsed(1);
    const fileHash = await sha256Hex(JPEG_BYTES);
    const requestHash = await sha256Hex(
      `ocr:${fileHash}:${JSON.stringify({ pais_fiscal: "ES" })}`,
    );
    db.docs.set(`ai_idempotency/${key}`, {
      idempotency_key: key,
      uid: UID,
      token_hash: tokenHash,
      recurso: "ocr",
      unidades: 1,
      estado: "en_vuelo",
      request_hash: requestHash,
      expira_en_ms: Date.now() + 86_400_000,
      creado_en_ms: Date.now() - 3 * 60 * 1000,
      quota_path: quotaPath(),
      periodo,
      kind: "escaneos",
    });
    const response = await ocr(key);
    expect(response.status).toBe(200);
    expect(db.docs.get(quotaPath())?.escaneos_usados).toBe(1);
    expect(mock.geminiCalls).toHaveLength(1);
  });

  it("returns the Gemini response even if marking idempotency completion fails", async () => {
    const original = db.runTransaction.bind(db);
    let calls = 0;
    db.runTransaction = async (fn) => {
      calls++;
      if (calls === 2) throw new Error("completion store unavailable");
      return original(fn);
    };
    const response = await ocr(uuid());
    expect(response.status).toBe(200);
    expect(((await response.json()) as Record<string, unknown>).ok).toBe(true);
    db.runTransaction = original;
  });

  it("rejects an upload URL pointing outside Gemini before sending the API key", async () => {
    env = { ...env, GEMINI_UPLOAD_THRESHOLD_BYTES: "1" };
    deps = makeDeps(env, db, mock);
    mock.uploadStart = () =>
      new Response(JSON.stringify({ file: { name: "files/x" } }), {
        status: 200,
        headers: { "x-goog-upload-url": "https://evil.example/upload" },
      });
    const response = await ocr(uuid(), makePdf(2), "application/pdf");
    expect(response.status).toBe(502);
    expect(mock.calls.some((call) => call.url.startsWith("https://evil.example"))).toBe(false);
    expect(db.docs.get(quotaPath())?.escaneos_usados).toBe(0);
  });

  it("rejects a session if the account profile was removed", async () => {
    db.docs.delete(`users/${UID}`);
    const response = await ocr(uuid());
    expect(response.status).toBe(403);
    expect(((await response.json()) as Record<string, unknown>).codigo).toBe("SIN_SUSCRIPCION");
  });

  it("rejects a package mismatch", async () => {
    const response = await handleRequest(
      request("/v2/ai/chat", {
        method: "POST",
        token: session,
        headers: {
          "x-idempotency-key": uuid(),
          "x-app-package": "com.other.app",
          "x-device-instance-id": DEVICE,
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
