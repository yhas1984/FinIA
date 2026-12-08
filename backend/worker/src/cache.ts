export interface StoredResponse {
  status: number;
  body: string;
  headers: Record<string, string>;
}

export interface ResponseCache {
  get(key: string): Promise<StoredResponse | null>;
  put(key: string, value: StoredResponse, ttlSec: number): Promise<void>;
}

interface CacheEntry {
  value: StoredResponse;
  expiresAt: number;
}

export class MemoryResponseCache implements ResponseCache {
  readonly entries = new Map<string, CacheEntry>();

  async get(key: string): Promise<StoredResponse | null> {
    const entry = this.entries.get(key);
    if (!entry) return null;
    if (entry.expiresAt <= Date.now()) {
      this.entries.delete(key);
      return null;
    }
    return entry.value;
  }

  async put(key: string, value: StoredResponse, ttlSec: number): Promise<void> {
    this.entries.set(key, { value, expiresAt: Date.now() + ttlSec * 1000 });
  }
}

interface WorkersCache {
  match(request: Request | string): Promise<Response | undefined>;
  put(request: Request | string, response: Response): Promise<void>;
  delete(request: Request | string): Promise<boolean>;
}

function cacheUrl(key: string): string {
  return `https://finai-idempotency.internal/v1/${encodeURIComponent(key)}`;
}

export class CacheApiResponseCache implements ResponseCache {
  constructor(private readonly cache: WorkersCache) {}

  async get(key: string): Promise<StoredResponse | null> {
    try {
      const response = await this.cache.match(cacheUrl(key));
      if (!response) return null;
      return (await response.json()) as StoredResponse;
    } catch {
      return null;
    }
  }

  async put(key: string, value: StoredResponse, ttlSec: number): Promise<void> {
    try {
      const response = new Response(JSON.stringify(value), {
        headers: {
          "content-type": "application/json; charset=utf-8",
          "cache-control": `max-age=${ttlSec}`,
        },
      });
      await this.cache.put(cacheUrl(key), response);
    } catch {
      // The cache is a best-effort replay window; Firestore remains the source of truth.
    }
  }
}
