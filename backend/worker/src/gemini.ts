import type { Deps } from "./deps";
import type { Env } from "./env";

export interface GeminiPart {
  text?: string;
  inlineData?: { mimeType: string; data: string };
  fileData?: { mimeType: string; fileUri: string };
}

export type GeminiErrorCategory =
  | "auth"
  | "bad_request"
  | "model_unavailable"
  | "global_quota"
  | "rate_limit"
  | "server";

export type GeminiResult =
  | { ok: true; text: string }
  | {
      ok: false;
      kind: "provider" | "invalid" | "timeout";
      status: number;
      category?: GeminiErrorCategory;
    };

export interface GeminiFile {
  name: string;
  uri: string;
  mimeType: string;
}

const DEFAULT_TIMEOUT_MS = 25_000;
const DEFAULT_UPLOAD_TIMEOUT_MS = 10_000;
const DEFAULT_DELETE_TIMEOUT_MS = 5_000;
const DEFAULT_CHAT_MODEL = "gemini-helium";
const ALLOWED_CHAT_MODELS = new Set([
  "gemini-helium",
  // Se conservan para permitir rollback por variable de entorno sin desplegar código.
  "gemini-4-hydrogen",
  "gemini-3.8-flash",
  "gemini-3.5-flash-lite",
]);

export function resolveModel(configured: string | undefined, fallback: string): string {
  return configured?.trim() || fallback;
}

export function resolveChatModel(
  configured: string | undefined,
  fallback = DEFAULT_CHAT_MODEL,
): string {
  const candidate = configured?.trim();
  if (!candidate || !ALLOWED_CHAT_MODELS.has(candidate)) return fallback;
  return candidate;
}

interface GeminiErrorBody {
  error?: {
    message?: string;
    details?: Array<{
      reason?: string;
      violations?: Array<{
        quotaId?: string;
        quotaMetric?: string;
        quotaDimensions?: { model?: string };
      }>;
    }>;
  };
}

/**
 * Classifies an HTTP error from Gemini without exposing raw response bodies,
 * separating non-retryable auth/request/global-quota failures from model fallbacks.
 */
export function classifyGeminiHttpError(status: number, raw: string): GeminiErrorCategory {
  let parsed: GeminiErrorBody = {};
  if (raw) {
    try {
      parsed = JSON.parse(raw) as GeminiErrorBody;
    } catch {
      parsed = {};
    }
  }

  let invalidCredential = false;
  let globalQuota = false;
  let hasModelViolation = false;

  for (const detail of parsed.error?.details ?? []) {
    if (detail.reason === "API_KEY_INVALID" || detail.reason === "API_KEY_EXPIRED") {
      invalidCredential = true;
    }
    for (const violation of detail.violations ?? []) {
      const metric = `${violation.quotaId ?? ""}${violation.quotaMetric ?? ""}`.toLowerCase();
      const perDay = metric.includes("perday") || metric.includes("per_day");
      const model = (violation.quotaDimensions?.model ?? "").trim();
      if (model) hasModelViolation = true;
      if ((perDay && !model) || metric.includes("spend") || metric.includes("billing")) {
        globalQuota = true;
      }
    }
  }

  if (
    status === 429 &&
    !globalQuota &&
    !hasModelViolation &&
    typeof parsed.error?.message === "string"
  ) {
    const message = parsed.error.message.toLowerCase();
    if (
      message.includes("spend limit") ||
      message.includes("spending cap") ||
      message.includes("billing account") ||
      message.includes("billing is disabled") ||
      message.includes("billing disabled")
    ) {
      globalQuota = true;
    }
  }

  if (status === 401 || status === 403 || invalidCredential) return "auth";
  if (status === 404) return "model_unavailable";
  if (status === 429) return globalQuota ? "global_quota" : "rate_limit";
  if (status === 400) return "bad_request";
  if (status === 408 || status >= 500) return "server";
  return "bad_request";
}

function apiBase(env: Env): string {
  return env.GEMINI_API_BASE || "https://generativelanguage.googleapis.com/v1beta";
}

function uploadBase(env: Env): string {
  return env.GEMINI_UPLOAD_BASE || "https://generativelanguage.googleapis.com/upload/v1beta";
}

function extractCandidateText(body: unknown): string {
  const parsed = body as {
    candidates?: Array<{
      content?: { parts?: Array<{ text?: string; thought?: boolean }> };
    }>;
  };
  const parts = parsed.candidates?.[0]?.content?.parts ?? [];
  return parts
    .filter((part) => part.thought !== true)
    .map((part) => part.text ?? "")
    .join("");
}

export async function callGemini(
  env: Env,
  deps: Deps,
  input: {
    model: string;
    system: string;
    parts: GeminiPart[];
    responseMimeType?: string;
    responseSchema?: Record<string, unknown>;
    temperature?: number;
    thinkingLevel?: "minimal" | "low" | "medium" | "high";
    mediaResolution?:
      | "MEDIA_RESOLUTION_LOW"
      | "MEDIA_RESOLUTION_MEDIUM"
      | "MEDIA_RESOLUTION_HIGH";
    timeoutMs?: number;
  },
): Promise<GeminiResult> {
  const generationConfig: Record<string, unknown> = {
    temperature: input.temperature ?? 0.1,
  };
  if (input.thinkingLevel) {
    generationConfig.thinkingConfig = { thinkingLevel: input.thinkingLevel };
  }
  if (input.responseMimeType) generationConfig.responseMimeType = input.responseMimeType;
  if (input.responseSchema) generationConfig.responseSchema = input.responseSchema;
  if (input.mediaResolution) generationConfig.mediaResolution = input.mediaResolution;

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), input.timeoutMs ?? DEFAULT_TIMEOUT_MS);
  try {
    const response = await deps.fetch(`${apiBase(env)}/models/${encodeURIComponent(input.model)}:generateContent`, {
      method: "POST",
      headers: {
        "content-type": "application/json",
        "x-goog-api-key": env.GEMINI_API_KEY,
      },
      body: JSON.stringify({
        systemInstruction: { parts: [{ text: input.system }] },
        contents: [{ role: "user", parts: input.parts }],
        generationConfig,
      }),
      signal: controller.signal,
    });
    if (!response.ok) {
      const raw = await response.text().catch(() => "");
      return {
        ok: false,
        kind: "provider",
        status: response.status,
        category: classifyGeminiHttpError(response.status, raw),
      };
    }
    const body = await response.json();
    const text = extractCandidateText(body).trim();
    if (!text) return { ok: false, kind: "invalid", status: 200 };
    return { ok: true, text };
  } catch (error) {
    if (error instanceof Error && error.name === "AbortError") {
      return { ok: false, kind: "timeout", status: 504 };
    }
    return { ok: false, kind: "provider", status: 502, category: "server" };
  } finally {
    clearTimeout(timer);
  }
}

export async function uploadGeminiFile(
  env: Env,
  deps: Deps,
  bytes: Uint8Array,
  mimeType: string,
  timeoutMs = DEFAULT_UPLOAD_TIMEOUT_MS,
): Promise<GeminiFile | null> {
  if (timeoutMs <= 0) return null;
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const startResponse = await deps.fetch(`${uploadBase(env)}/files`, {
      method: "POST",
      headers: {
        "x-goog-api-key": env.GEMINI_API_KEY,
        "x-goog-upload-protocol": "resumable",
        "x-goog-upload-command": "start",
        "x-goog-upload-header-content-length": String(bytes.length),
        "x-goog-upload-header-content-type": mimeType,
        "content-type": "application/json",
      },
      body: JSON.stringify({ file: { display_name: "finai-ocr" } }),
      signal: controller.signal,
    });
    if (!startResponse.ok) {
      await startResponse.text().catch(() => "");
      return null;
    }
    const uploadUrl = startResponse.headers.get("x-goog-upload-url");
    if (!uploadUrl) return null;
    let uploadOrigin: string;
    try {
      uploadOrigin = new URL(uploadUrl).origin;
    } catch {
      return null;
    }
    const allowedOrigins = new Set([
      new URL(uploadBase(env)).origin,
      "https://generativelanguage.googleapis.com",
    ]);
    if (!allowedOrigins.has(uploadOrigin)) return null;

    const uploadResponse = await deps.fetch(uploadUrl, {
      method: "POST",
      headers: {
        "x-goog-api-key": env.GEMINI_API_KEY,
        "x-goog-upload-command": "upload, finalize",
        "x-goog-upload-offset": "0",
        "content-type": mimeType,
      },
      body: bytes as BodyInit,
      signal: controller.signal,
    });
    if (!uploadResponse.ok) {
      await uploadResponse.text().catch(() => "");
      return null;
    }
    const body = (await uploadResponse.json()) as {
      file?: { name?: string; uri?: string; mimeType?: string };
    };
    if (!body.file?.name || !body.file.uri) return null;
    return {
      name: body.file.name,
      uri: body.file.uri,
      mimeType: body.file.mimeType ?? mimeType,
    };
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
}

export async function deleteGeminiFile(
  env: Env,
  deps: Deps,
  name: string,
  timeoutMs = DEFAULT_DELETE_TIMEOUT_MS,
): Promise<void> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    await deps.fetch(`${apiBase(env)}/${name}`, {
      method: "DELETE",
      headers: { "x-goog-api-key": env.GEMINI_API_KEY },
      signal: controller.signal,
    });
  } catch {
    // Best-effort cleanup: the file is ephemeral and expires on Google's side.
  } finally {
    clearTimeout(timer);
  }
}
