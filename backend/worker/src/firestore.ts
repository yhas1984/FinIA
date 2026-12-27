import type { Env } from "./env";
import { toFsFields, toFsValue, fromFsFields } from "./firestore-codec";

export type DocData = Record<string, unknown>;

export interface QueryFilter {
  field: string;
  op: "==" | "<";
  value: unknown;
}

export interface QueryResult {
  path: string;
  data: DocData;
}

export interface Transaction {
  getMany(paths: string[]): Promise<Array<DocData | null>>;
  get(path: string): Promise<DocData | null>;
  set(path: string, data: DocData, options?: { createOnly?: boolean }): void;
  delete(path: string): void;
  query(collection: string, filter: QueryFilter, limit?: number, offset?: number): Promise<QueryResult[]>;
}

export interface Firestore {
  get(path: string): Promise<DocData | null>;
  getMany(paths: string[]): Promise<Array<DocData | null>>;
  query(collection: string, filter: QueryFilter, limit?: number, offset?: number): Promise<QueryResult[]>;
  runTransaction<T>(fn: (tx: Transaction) => Promise<T>): Promise<T>;
  batchDelete(paths: string[]): Promise<void>;
  batchSet(items: Array<{ path: string; data: DocData }>): Promise<void>;
}

interface Write {
  kind: "set" | "delete";
  path: string;
  data?: DocData;
  createOnly?: boolean;
}

export class FirestoreError extends Error {
  constructor(
    readonly httpStatus: number,
    readonly firestoreStatus: string,
    message: string,
  ) {
    super(message);
    this.name = "FirestoreError";
  }
}

export class RestFirestore implements Firestore {
  readonly base: string;
  private readonly projectId: string;
  private readonly databaseId: string;

  constructor(
    env: Env,
    private readonly fetchImpl: typeof fetch,
    private readonly getAccessToken: () => Promise<string>,
  ) {
    this.projectId = env.GCP_PROJECT_ID;
    this.databaseId = env.FIRESTORE_DATABASE_ID || "(default)";
    const apiBase = env.FIRESTORE_API_BASE || "https://firestore.googleapis.com/v1";
    const databaseSegment =
      this.databaseId === "(default)" ? "(default)" : encodeURIComponent(this.databaseId);
    this.base = `${apiBase}/projects/${encodeURIComponent(this.projectId)}/databases/${databaseSegment}/documents`;
  }

  private name(path: string): string {
    const encodedPath = path.split("/").map(encodeURIComponent).join("/");
    return `projects/${this.projectId}/databases/${this.databaseId}/documents/${encodedPath}`;
  }

  private url(path: string): string {
    return `${this.base}/${path.split("/").map(encodeURIComponent).join("/")}`;
  }

  async request(url: string, init: RequestInit, allowNotFound = false): Promise<Response> {
    const token = await this.getAccessToken();
    const headers = new Headers(init.headers);
    headers.set("authorization", `Bearer ${token}`);
    headers.set("content-type", "application/json");
    const response = await this.fetchImpl(url, { ...init, headers });
    if (allowNotFound && response.status === 404) return response;
    if (!response.ok) {
      const raw = await response.text();
      let status = "";
      let message = "";
      try {
        const parsed = JSON.parse(raw) as { error?: { status?: string; message?: string } };
        status = parsed.error?.status ?? "";
        message = parsed.error?.message ?? "";
      } catch {
        message = "";
      }
      throw new FirestoreError(response.status, status, message || "Firestore request failed");
    }
    return response;
  }

  async get(path: string): Promise<DocData | null> {
    const response = await this.request(this.url(path), { method: "GET" }, true);
    if (response.status === 404) return null;
    const json = (await response.json()) as { fields?: Record<string, unknown> };
    return fromFsFields(json.fields);
  }

  async getMany(paths: string[]): Promise<Array<DocData | null>> {
    if (paths.length === 0) return [];
    const results: Array<DocData | null> = [];
    for (let offset = 0; offset < paths.length; offset += 500) {
      const chunk = paths.slice(offset, offset + 500);
      results.push(...await this.batchGetInTransaction(chunk));
    }
    return results;
  }

  async query(
    collection: string,
    filter: QueryFilter,
    limit = 100,
    offset = 0,
  ): Promise<QueryResult[]> {
    return this.runQuery(collection, filter, limit, offset);
  }

  async runQuery(
    collection: string,
    filter: QueryFilter,
    limit: number,
    offset = 0,
    transaction?: string,
  ): Promise<QueryResult[]> {
    const structuredQuery: Record<string, unknown> = {
      from: [{ collectionId: collection }],
      where: {
        fieldFilter: {
          field: { fieldPath: filter.field },
          op: filter.op === "==" ? "EQUAL" : "LESS_THAN",
          value: toFsValue(filter.value),
        },
      },
      limit,
    };
    if (offset > 0) structuredQuery.offset = offset;
    const body: Record<string, unknown> = { structuredQuery };
    if (transaction) body.transaction = transaction;
    const response = await this.request(`${this.base}:runQuery`, {
      method: "POST",
      body: JSON.stringify(body),
    });
    const rows = (await response.json()) as Array<{
      document?: { name: string; fields?: Record<string, unknown> };
    }>;
    const results: QueryResult[] = [];
    for (const row of rows) {
      if (!row.document) continue;
      const marker = "/documents/";
      const index = row.document.name.indexOf(marker);
      results.push({
        path: index >= 0 ? row.document.name.slice(index + marker.length) : row.document.name,
        data: fromFsFields(row.document.fields),
      });
    }
    return results;
  }

  async runTransaction<T>(fn: (tx: Transaction) => Promise<T>): Promise<T> {
    let lastError: unknown = null;
    for (let attempt = 0; attempt < 3; attempt++) {
      const beginResponse = await this.request(`${this.base}:beginTransaction`, {
        method: "POST",
        body: JSON.stringify({ options: { readWrite: {} } }),
      });
      const { transaction } = (await beginResponse.json()) as { transaction: string };
      const tx = new RestTransaction(this, transaction);
      try {
        const result = await fn(tx);
        await tx.commit();
        return result;
      } catch (error) {
        lastError = error;
        await this.rollback(transaction).catch(() => undefined);
        if (
          error instanceof FirestoreError &&
          (error.firestoreStatus === "ABORTED" || error.httpStatus === 409) &&
          attempt < 2
        ) {
          continue;
        }
        throw error;
      }
    }
    throw lastError instanceof Error ? lastError : new Error("Firestore transaction failed");
  }

  private async rollback(transaction: string): Promise<void> {
    await this.request(`${this.base}:rollback`, {
      method: "POST",
      body: JSON.stringify({ transaction }),
    });
  }

  async batchDelete(paths: string[]): Promise<void> {
    if (paths.length === 0) return;
    for (let offset = 0; offset < paths.length; offset += 500) {
      await this.commitWrites(
        paths.slice(offset, offset + 500).map((path) => ({ kind: "delete", path })),
      );
    }
  }

  async batchSet(items: Array<{ path: string; data: DocData }>): Promise<void> {
    if (items.length === 0) return;
    for (let offset = 0; offset < items.length; offset += 500) {
      await this.commitWrites(
        items.slice(offset, offset + 500).map((item) => ({
          kind: "set",
          path: item.path,
          data: item.data,
        })),
      );
    }
  }

  private async commitWrites(writes: Write[]): Promise<void> {
    await this.request(`${this.base}:commit`, {
      method: "POST",
      body: JSON.stringify({ writes: writes.map((write) => this.encodeWrite(write)) }),
    });
  }

  encodeWrite(write: Write): Record<string, unknown> {
    if (write.kind === "delete") return { delete: this.name(write.path) };
    const encoded: Record<string, unknown> = {
      update: { name: this.name(write.path), fields: toFsFields(write.data ?? {}) },
    };
    if (write.createOnly) encoded.currentDocument = { exists: false };
    return encoded;
  }

  async batchGetInTransaction(paths: string[], transaction?: string): Promise<Array<DocData | null>> {
    if (paths.length === 0) return [];
    const response = await this.request(`${this.base}:batchGet`, {
      method: "POST",
      body: JSON.stringify({ documents: paths.map((path) => this.name(path)), transaction }),
    });
    const rows = (await response.json()) as Array<{
      found?: { name: string; fields?: Record<string, unknown> };
      missing?: string;
    }>;
    // batchGet streams documents in arbitrary order, including missing entries.
    if (paths.length === 1 && rows.length === 1) {
      return [rows[0].found ? fromFsFields(rows[0].found.fields) : null];
    }
    const byName = new Map(rows.map(row => [
      row.found?.name ?? row.missing,
      row.found ? fromFsFields(row.found.fields) : null,
    ]));
    return paths.map(path => {
      const doc = byName.get(this.name(path));
      if (doc === undefined) throw new Error("Incomplete Firestore batchGet");
      return doc;
    });
  }
}

class RestTransaction implements Transaction {
  private readonly writes: Write[] = [];

  constructor(
    private readonly db: RestFirestore,
    private readonly transactionId: string,
  ) {}

  getMany(paths: string[]) {
    return this.db.batchGetInTransaction(paths, this.transactionId);
  }

  async get(path: string): Promise<DocData | null> {
    const [doc] = await this.db.batchGetInTransaction([path], this.transactionId);
    return doc ?? null;
  }

  set(path: string, data: DocData, options: { createOnly?: boolean } = {}): void {
    this.writes.push({ kind: "set", path, data, createOnly: options.createOnly });
  }

  delete(path: string): void {
    this.writes.push({ kind: "delete", path });
  }

  async query(
    collection: string,
    filter: QueryFilter,
    limit = 100,
    offset = 0,
  ): Promise<QueryResult[]> {
    return this.db.runQuery(collection, filter, limit, offset, this.transactionId);
  }

  async commit(): Promise<void> {
    await this.db.request(`${this.db.base}:commit`, {
      method: "POST",
      body: JSON.stringify({
        writes: this.writes.map((write) => this.db.encodeWrite(write)),
        transaction: this.transactionId,
      }),
    });
  }
}
