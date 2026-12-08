import type { Env } from "./env";
import { CacheApiResponseCache, MemoryResponseCache, type ResponseCache } from "./cache";
import { RestFirestore, type Firestore } from "./firestore";
import { getAccessToken } from "./google";

export interface Deps {
  fetch: typeof fetch;
  now(): number;
  firestore: Firestore;
  cache: ResponseCache;
}

interface WorkersCacheGlobal {
  default?: {
    match(request: Request | string): Promise<Response | undefined>;
    put(request: Request | string, response: Response): Promise<void>;
    delete(request: Request | string): Promise<boolean>;
  };
}

export function createDeps(env: Env): Deps {
  const fetchImpl = globalThis.fetch.bind(globalThis);
  const workersCache = (globalThis as unknown as { caches?: WorkersCacheGlobal }).caches?.default;
  return {
    fetch: fetchImpl,
    now: () => Date.now(),
    firestore: new RestFirestore(env, fetchImpl, () => getAccessToken(env, fetchImpl)),
    cache: workersCache ? new CacheApiResponseCache(workersCache) : new MemoryResponseCache(),
  };
}
