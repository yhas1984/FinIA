import type { Env } from "./env";
import { ApiError } from "./errors";

const rateBuckets = new Map<string, number[]>();

export function resetRateLimiter(): void {
  rateBuckets.clear();
}

export function checkRateLimit(uid: string, env: Env, nowMs: number): void {
  const limit = Number(env.RATE_LIMIT_PER_MINUTE ?? 60) || 60;
  const cutoff = nowMs - 60_000;
  const bucket = (rateBuckets.get(uid) ?? []).filter((timestamp) => timestamp > cutoff);
  if (bucket.length >= limit) {
    const retryAfterSec = Math.max(1, Math.ceil((bucket[0] + 60_000 - nowMs) / 1000));
    throw new ApiError(429, "RATE_LIMITED", "Demasiadas peticiones seguidas. Espera unos segundos.", {
      retryAfterSec,
    });
  }
  bucket.push(nowMs);
  rateBuckets.set(uid, bucket);
}
