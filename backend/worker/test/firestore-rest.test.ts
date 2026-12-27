import { describe, expect, it } from "vitest";
import { RestFirestore } from "../src/firestore";
import { makeEnv } from "./helpers";

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json" },
  });
}

describe("Firestore REST adapter", () => {
  const env = makeEnv({ FIRESTORE_API_BASE: "https://fs.test/v1" });

  it("maps unordered reads including absent documents back to their requested paths", async () => {
    const fetchImpl = async (_: RequestInfo | URL, init?: RequestInit) => {
      const { documents } = JSON.parse(String(init?.body));
      return json([
        { found: { name: documents[2], fields: { uid: { stringValue: "last" } } } },
        { missing: documents[1] },
        { found: { name: documents[0], fields: { uid: { stringValue: "first" } } } },
      ]);
    };
    const db = new RestFirestore(env, fetchImpl, async () => "token");
    const paths = ["entitlements/first", "entitlements/missing", "entitlements/last"];
    const expected = [{ uid: "first" }, null, { uid: "last" }];
    expect(await db.getMany(paths)).toEqual(expected);
    expect(await db.batchGetInTransaction(paths, "tx")).toEqual(expected);
  });

  it("encodes document paths, decodes typed values and commits transaction writes", async () => {
    const calls: Array<{ url: string; body: unknown }> = [];
    const fetchImpl = async (input: RequestInfo | URL, init?: RequestInit): Promise<Response> => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      const body = init?.body ? JSON.parse(String(init.body)) : null;
      calls.push({ url, body });
      if (url === "https://fs.test/v1/projects/finai-501616/databases/finai/documents:beginTransaction") {
        return json({ transaction: "dHg=" });
      }
      if (url === "https://fs.test/v1/projects/finai-501616/databases/finai/documents:batchGet") {
        return json([
          {
            found: {
              fields: {
                uid: { stringValue: "u1" },
                escaneos_usados: { integerValue: "4" },
              },
            },
          },
        ]);
      }
      if (url === "https://fs.test/v1/projects/finai-501616/databases/finai/documents:commit") {
        return json({});
      }
      throw new Error(`unexpected ${url}`);
    };
    const db = new RestFirestore(env, fetchImpl, async () => "token");
    const committed = await db.runTransaction(async (tx) => {
      const doc = await tx.get("ai_quotas/hash_2026-12-08_2027-01-08");
      expect(doc).toEqual({ uid: "u1", escaneos_usados: 4 });
      tx.set("ai_idempotency/key", { estado: "en_vuelo", unidades: 1 }, { createOnly: true });
      return "ok";
    });
    expect(committed).toBe("ok");
    const begin = calls.find((call) => call.url.endsWith(":beginTransaction"));
    expect(begin?.body).toEqual({ options: { readWrite: {} } });
    const batch = calls.find((call) => call.url.endsWith(":batchGet"));
    expect(batch?.body).toMatchObject({
      transaction: "dHg=",
      documents: ["projects/finai-501616/databases/finai/documents/ai_quotas/hash_2026-12-08_2027-01-08"],
    });
    const commit = calls.find((call) => call.url.endsWith(":commit"));
    const writes = (commit?.body as { writes: Array<Record<string, unknown>>; transaction: string }).writes;
    expect(commit?.body).toMatchObject({ transaction: "dHg=" });
    expect(writes[0]).toEqual({
      update: {
        name: "projects/finai-501616/databases/finai/documents/ai_idempotency/key",
        fields: {
          estado: { stringValue: "en_vuelo" },
          unidades: { integerValue: "1" },
        },
      },
      currentDocument: { exists: false },
    });
  });

  it("queries a collection and decodes document paths", async () => {
    const fetchImpl = async (input: RequestInfo | URL): Promise<Response> => {
      const url = String(input);
      expect(url).toBe("https://fs.test/v1/projects/finai-501616/databases/finai/documents:runQuery");
      return json([
        {
          document: {
            name: "projects/finai-501616/databases/finai/documents/entitlements/hash1",
            fields: {
              tipo: { stringValue: "subscription" },
              uid: { stringValue: "u1" },
            },
          },
        },
        { readTime: "2026-12-08T12:00:00Z" },
      ]);
    };
    const db = new RestFirestore(env, fetchImpl, async () => "token");
    const rows = await db.query("entitlements", { field: "uid", op: "==", value: "u1" }, 10);
    expect(rows).toEqual([
      { path: "entitlements/hash1", data: { tipo: "subscription", uid: "u1" } },
    ]);
  });

  it("retries a transaction after an ABORTED commit", async () => {
    let commits = 0;
    const fetchImpl = async (input: RequestInfo | URL): Promise<Response> => {
      const url = String(input);
      if (url.endsWith(":beginTransaction")) return json({ transaction: `tx${commits}` });
      if (url.endsWith(":batchGet")) return json([{ missing: "x" }]);
      if (url.endsWith(":rollback")) return json({});
      if (url.endsWith(":commit")) {
        commits++;
        if (commits === 1) {
          return json({ error: { status: "ABORTED", message: "contention" } }, 409);
        }
        return json({});
      }
      throw new Error(`unexpected ${url}`);
    };
    const db = new RestFirestore(env, fetchImpl, async () => "token");
    const result = await db.runTransaction(async (tx) => {
      const doc = await tx.get("users/u1");
      expect(doc).toBeNull();
      tx.set("users/u1", { uid: "u1" });
      return "retried";
    });
    expect(result).toBe("retried");
    expect(commits).toBe(2);
  });

  it("batch deletes documents without a transaction", async () => {
    let commitBody: unknown = null;
    const fetchImpl = async (input: RequestInfo | URL, init?: RequestInit): Promise<Response> => {
      const url = String(input);
      if (url.endsWith(":commit")) {
        commitBody = JSON.parse(String(init?.body));
        return json({});
      }
      throw new Error(`unexpected ${url}`);
    };
    const db = new RestFirestore(env, fetchImpl, async () => "token");
    await db.batchDelete(["ai_idempotency/a", "ai_idempotency/b"]);
    expect(commitBody).toEqual({
      writes: [
        { delete: "projects/finai-501616/databases/finai/documents/ai_idempotency/a" },
        { delete: "projects/finai-501616/databases/finai/documents/ai_idempotency/b" },
      ],
    });
  });

  it("keeps the literal (default) database id in the REST path", async () => {
    const defaultEnv = makeEnv({
      FIRESTORE_API_BASE: "https://fs.test/v1",
      FIRESTORE_DATABASE_ID: "(default)",
    });
    let seen = "";
    const db = new RestFirestore(
      defaultEnv,
      async (input: RequestInfo | URL): Promise<Response> => {
        seen = String(input);
        return json({ fields: { uid: { stringValue: "u1" } } });
      },
      async () => "token",
    );
    expect(await db.get("users/u1")).toEqual({ uid: "u1" });
    expect(seen).toContain("/databases/(default)/documents/users/u1");
  });

  it("drops prototype-polluting field names from Firestore documents", async () => {
    const fields = JSON.parse(
      '{"uid":{"stringValue":"u1"},"__proto__":{"stringValue":"polluted"},"constructor":{"stringValue":"polluted"},"prototype":{"stringValue":"polluted"}}',
    ) as Record<string, unknown>;
    const fetchImpl = async (): Promise<Response> => json({ fields });
    const db = new RestFirestore(env, fetchImpl, async () => "token");
    const doc = await db.get("users/u1");
    expect(doc).toEqual({ uid: "u1" });
    expect(({} as Record<string, unknown>).polluted).toBeUndefined();
  });
});
