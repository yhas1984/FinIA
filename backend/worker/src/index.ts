import { deleteAccount, getProfile, putProfile } from "./account";
import { handleChat, handleOcr } from "./ai";
import { ApiError, errorEnvelope, type QuotaContext } from "./errors";
import { runScheduled } from "./cron";
import { createDeps, type Deps } from "./deps";
import type { Env } from "./env";
import {
  checkDeviceSlot,
  renewSession,
  subscriptionStatus,
  verifySubscription,
} from "./subscriptions";
import { jsonResponse } from "./util";

interface ExecutionContext {
  waitUntil(promise: Promise<unknown>): void;
  passThroughOnException(): void;
}

interface ScheduledController {
  scheduledTime: number;
  cron: string;
}

function quotaHeadersFromContext(context: QuotaContext): Record<string, string> {
  return {
    "X-FinAI-Periodo": context.periodo,
    "X-FinAI-Escaneos-Restantes": String(context.escaneosRestantes),
    "X-FinAI-Consultas-Restantes": String(context.consultasRestantes),
    "X-FinAI-Aviso-80": String(context.aviso80),
    "X-FinAI-Fecha-Reinicio": context.fechaReinicio,
  };
}

async function route(request: Request, env: Env, deps: Deps): Promise<Response> {
  const url = new URL(request.url);
  const method = request.method.toUpperCase();

  if (method === "OPTIONS") return new Response(null, { status: 204 });
  if (method === "GET" && (url.pathname === "/" || url.pathname === "/healthz")) {
    return jsonResponse({ status: "ok" });
  }
  if (url.pathname === "/v2/account/profile") {
    if (method === "GET") return getProfile(request, env, deps);
    if (method === "PUT") return putProfile(request, env, deps);
  }
  if (url.pathname === "/v2/account" && method === "DELETE") {
    return deleteAccount(request, env, deps);
  }
  if (url.pathname === "/v2/subscriptions/verify" && method === "POST") {
    return verifySubscription(request, env, deps);
  }
  if (url.pathname === "/v2/subscriptions/status" && method === "GET") {
    return subscriptionStatus(request, env, deps);
  }
  if (url.pathname === "/v2/subscriptions/session" && method === "POST") {
    return renewSession(request, env, deps);
  }
  if (url.pathname === "/v2/subscriptions/device" && method === "GET") {
    return checkDeviceSlot(request, env, deps);
  }
  if (url.pathname === "/v2/ai/ocr" && method === "POST") {
    return handleOcr(request, env, deps);
  }
  if (url.pathname === "/v2/ai/chat" && method === "POST") {
    return handleChat(request, env, deps);
  }
  throw new ApiError(404, "NO_ENCONTRADO", "Ruta no encontrada.");
}

function applyCors(response: Response, request: Request, env: Env): Response {
  const origin = request.headers.get("origin");
  if (!origin) return response;
  const allowed = (env.ALLOWED_CORS_ORIGINS ?? "")
    .split(",")
    .map((value) => value.trim())
    .filter(Boolean);
  if (!allowed.includes(origin)) return response;
  const headers = new Headers(response.headers);
  headers.set("Access-Control-Allow-Origin", origin);
  headers.set("Vary", "Origin");
  headers.set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
  headers.set(
    "Access-Control-Allow-Headers",
    "Authorization, Content-Type, X-Idempotency-Key, X-App-Package, X-App-Version, " +
      "X-Device-Instance-Id, X-Purchase-Token",
  );
  headers.set("Access-Control-Max-Age", "86400");
  return new Response(response.body, {
    status: response.status,
    statusText: response.statusText,
    headers,
  });
}

function accessLog(method: string, path: string, status: number, ms: number, code: string): void {
  const entry: Record<string, unknown> = {
    type: "request",
    method,
    path,
    status,
    ms: Math.max(0, Math.round(ms)),
  };
  if (code) entry.code = code;
  console.log(JSON.stringify(entry));
}

export async function handleRequest(request: Request, env: Env, deps: Deps): Promise<Response> {
  const started = deps.now();
  const path = new URL(request.url).pathname;
  let response: Response;
  let code = "";
  try {
    response = await route(request, env, deps);
  } catch (error) {
    if (error instanceof ApiError) {
      code = error.code;
      const headers: Record<string, string> = { ...(error.context ? quotaHeadersFromContext(error.context) : {}) };
      if (error.retryAfterSec) headers["Retry-After"] = String(error.retryAfterSec);
      response = jsonResponse(
        errorEnvelope(error.code, error.message, error.context, error.retryAfterSec),
        error.status,
        headers,
      );
    } else {
      code = "ERROR_INTERNO";
      response = jsonResponse(errorEnvelope("ERROR_INTERNO", "Error interno del servidor."), 500);
    }
  }
  response = applyCors(response, request, env);
  accessLog(request.method, path, response.status, deps.now() - started, code);
  return response;
}

export default {
  async fetch(request: Request, env: Env, ctx: ExecutionContext): Promise<Response> {
    return handleRequest(request, env, createDeps(env, (promise) => ctx.waitUntil(promise)));
  },
  async scheduled(_controller: ScheduledController, env: Env, ctx: ExecutionContext): Promise<void> {
    ctx.waitUntil(runScheduled(env, createDeps(env)));
  },
};
