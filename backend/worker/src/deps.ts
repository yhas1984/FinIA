import type { Env } from "./env";
import { RestFirestore, type Firestore } from "./firestore";
import { getAccessToken } from "./google";

export interface Deps {
  fetch: typeof fetch;
  now(): number;
  firestore: Firestore;
}

export function createDeps(env: Env): Deps {
  const fetchImpl = globalThis.fetch.bind(globalThis);
  return {
    fetch: fetchImpl,
    now: () => Date.now(),
    firestore: new RestFirestore(env, fetchImpl, () => getAccessToken(env, fetchImpl)),
  };
}
