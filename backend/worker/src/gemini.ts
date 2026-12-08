import type { Deps } from "./deps";
import type { Env } from "./env";

export interface GeminiPart {
  text?: string;
  inlineData?: { mimeType: string; data: string };
  fileData?: { mimeType: string; fileUri: string };
}

export type GeminiResult =
  | { ok: true; text: string }
  | { ok: false; kind: "provider" | "invalid" | "timeout"; status: number };

export interface GeminiFile {
  name: string;
  uri: string;
  mimeType: string;
}

const FORBIDDEN_FRAGMENT = "3.8-flash";
const DEFAULT_TIMEOUT_MS = 25_000;

export function isForbiddenModel(model: string): boolean {
  return model.includes(FORBIDDEN_FRAGMENT) || model.includes("3.8");
}

export function resolveModel(configured: string | undefined, fallback: string): string {
  if (!configured || isForbiddenModel(configured)) return fallback;
  return configured;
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
    timeoutMs?: number;
  },
): Promise<GeminiResult> {
  if (isForbiddenModel(input.model)) {
    throw new Error("gemini-3.8-flash is forbidden in the managed proxy");
  }
  const generationConfig: Record<string, unknown> = {
    temperature: input.temperature ?? 0.1,
  };
  if (input.responseMimeType) generationConfig.responseMimeType = input.responseMimeType;
  if (input.responseSchema) generationConfig.responseSchema = input.responseSchema;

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
      await response.text().catch(() => "");
      return { ok: false, kind: "provider", status: response.status };
    }
    const body = await response.json();
    const text = extractCandidateText(body).trim();
    if (!text) return { ok: false, kind: "invalid", status: 200 };
    return { ok: true, text };
  } catch (error) {
    if (error instanceof Error && error.name === "AbortError") {
      return { ok: false, kind: "timeout", status: 504 };
    }
    return { ok: false, kind: "provider", status: 502 };
  } finally {
    clearTimeout(timer);
  }
}

export async function uploadGeminiFile(
  env: Env,
  deps: Deps,
  bytes: Uint8Array,
  mimeType: string,
): Promise<GeminiFile | null> {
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
  }
}

export async function deleteGeminiFile(env: Env, deps: Deps, name: string): Promise<void> {
  try {
    await deps.fetch(`${apiBase(env)}/${name}`, {
      method: "DELETE",
      headers: { "x-goog-api-key": env.GEMINI_API_KEY },
    });
  } catch {
    // Best-effort cleanup: the file is ephemeral and expires on Google's side.
  }
}
