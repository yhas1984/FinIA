import { describe, expect, it } from "vitest";
import {
  migrateLegacyTombstones,
  sha256Base64Url,
} from "../scripts/migrate-legacy-tombstones.mjs";

const PROJECT = "finai-501616";
const DATABASE = "finai";
const BASE = `https://firestore.googleapis.com/v1/projects/${PROJECT}/databases/${DATABASE}/documents`;
const NOW = Date.parse("2026-12-09T12:00:00Z");

interface LegacyUser {
  uid: string;
  deleted_at: string;
  updated_at?: string;
  tombstone_hasta_ms?: number;
  email?: string;
}

interface FakeTombstone {
  deleted_at: string;
  updated_at: string;
  tombstone_hasta_ms: number;
}

function fsFields(values: Record<string, unknown>): Record<string, unknown> {
  const fields: Record<string, unknown> = {};
  for (const [key, value] of Object.entries(values)) {
    if (typeof value === "string") fields[key] = { stringValue: value };
    else if (typeof value === "number") fields[key] = { integerValue: String(value) };
  }
  return fields;
}

function makeFetch(legacy: LegacyUser[], tombstones: Record<string, FakeTombstone> = {}) {
  const calls: Array<{ url: string; body: Record<string, unknown> | null }> = [];
  const commits: Array<Array<Record<string, unknown>>> = [];

  const fetchImpl = async (input: RequestInfo | URL, init?: RequestInit): Promise<Response> => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    const body = typeof init?.body === "string" ? (JSON.parse(init.body) as Record<string, unknown>) : null;
    calls.push({ url, body });

    if (url.endsWith(":runQuery")) {
      return Response.json(
        legacy.map((user) => ({
          document: {
            name: `${BASE}/users/${user.uid}`,
            fields: fsFields(user as unknown as Record<string, unknown>),
          },
        })),
      );
    }
    if (url.endsWith(":batchGet")) {
      const names = (body?.documents as string[] | undefined) ?? [];
      return Response.json(
        names.map((name) => {
          const hash = name.split("/").pop() as string;
          const tombstone = tombstones[hash];
          return tombstone
            ? { found: { name, fields: fsFields(tombstone as unknown as Record<string, unknown>) } }
            : { missing: name };
        }),
      );
    }
    if (url.endsWith(":commit")) {
      commits.push((body?.writes as Array<Record<string, unknown>>) ?? []);
      return Response.json({ commitTime: "2026-12-09T12:00:00Z" });
    }
    throw new Error(`Unexpected fetch: ${url}`);
  };

  return { fetchImpl, calls, commits };
}

describe("legacy tombstone migration", () => {
  it("is a dry run by default and never exposes uid or email in its result", async () => {
    const legacy: LegacyUser[] = [
      {
        uid: "legacy-uid-one",
        email: "one@example.com",
        deleted_at: "2026-12-08T10:00:00Z",
        updated_at: "2026-12-08T10:00:00Z",
        tombstone_hasta_ms: NOW + 30 * 24 * 60 * 60 * 1000,
      },
      {
        uid: "legacy-uid-two",
        email: "two@example.com",
        deleted_at: "2026-12-08T11:00:00Z",
      },
    ];
    const fake = makeFetch(legacy);
    const result = await migrateLegacyTombstones({
      fetchImpl: fake.fetchImpl,
      accessToken: "test-token",
      projectId: PROJECT,
      databaseId: DATABASE,
      nowMs: NOW,
    });

    expect(result).toMatchObject({ candidates: 2, migrated: 2, usersDeleted: 0, dryRun: true });
    expect(result.hashes).toEqual([
      sha256Base64Url("legacy-uid-one"),
      sha256Base64Url("legacy-uid-two"),
    ]);
    expect(fake.commits).toHaveLength(0);
    const serialised = JSON.stringify(result);
    expect(serialised).not.toContain("legacy-uid-one");
    expect(serialised).not.toContain("one@example.com");
  });

  it("writes hashed tombstones and deletes users with --apply semantics", async () => {
    const legacy: LegacyUser[] = [
      {
        uid: "legacy-uid-one",
        deleted_at: "2026-12-08T10:00:00Z",
        updated_at: "2026-12-08T10:00:00Z",
        tombstone_hasta_ms: 123,
      },
      {
        uid: "legacy-uid-two",
        deleted_at: "2026-12-08T11:00:00Z",
      },
    ];
    const fake = makeFetch(legacy);
    const result = await migrateLegacyTombstones({
      fetchImpl: fake.fetchImpl,
      accessToken: "test-token",
      projectId: PROJECT,
      databaseId: DATABASE,
      apply: true,
      nowMs: NOW,
    });

    expect(result).toMatchObject({ candidates: 2, migrated: 2, usersDeleted: 2, dryRun: false });
    expect(fake.commits).toHaveLength(1);
    const writes = fake.commits[0];
    expect(writes).toHaveLength(4);

    const firstHash = sha256Base64Url("legacy-uid-one");
    const firstTombstone = writes.find(
      (write) =>
        typeof write.update === "object" &&
        (write.update as { name?: string }).name === `${BASE}/deleted_accounts/${firstHash}`,
    ) as { update: { fields: Record<string, { integerValue?: string }> } };
    expect(firstTombstone.update.fields.tombstone_hasta_ms.integerValue).toBe("123");

    expect(writes).toContainEqual({ delete: `${BASE}/users/legacy-uid-one` });
    expect(writes).toContainEqual({ delete: `${BASE}/users/legacy-uid-two` });
  });

  it("preserves an existing tombstone and falls back to 48 h from deleted_at", async () => {
    const existingHash = sha256Base64Url("legacy-existing");
    const legacy: LegacyUser[] = [
      { uid: "legacy-existing", deleted_at: "2026-12-08T10:00:00Z" },
      { uid: "legacy-fallback", deleted_at: "2026-12-08T11:00:00Z" },
    ];
    const fake = makeFetch(legacy, {
      [existingHash]: {
        deleted_at: "2026-12-01T00:00:00Z",
        updated_at: "2026-12-02T00:00:00Z",
        tombstone_hasta_ms: 999,
      },
    });
    await migrateLegacyTombstones({
      fetchImpl: fake.fetchImpl,
      accessToken: "test-token",
      projectId: PROJECT,
      databaseId: DATABASE,
      apply: true,
      nowMs: NOW,
    });

    const writes = fake.commits[0];
    const existingWrite = writes.find(
      (write) =>
        typeof write.update === "object" &&
        (write.update as { name?: string }).name === `${BASE}/deleted_accounts/${existingHash}`,
    ) as { update: { fields: Record<string, { stringValue?: string; integerValue?: string }> } };
    expect(existingWrite.update.fields.deleted_at.stringValue).toBe("2026-12-01T00:00:00Z");
    expect(existingWrite.update.fields.updated_at.stringValue).toBe("2026-12-02T00:00:00Z");
    expect(existingWrite.update.fields.tombstone_hasta_ms.integerValue).toBe("999");

    const fallbackHash = sha256Base64Url("legacy-fallback");
    const fallbackWrite = writes.find(
      (write) =>
        typeof write.update === "object" &&
        (write.update as { name?: string }).name === `${BASE}/deleted_accounts/${fallbackHash}`,
    ) as { update: { fields: Record<string, { integerValue?: string }> } };
    expect(fallbackWrite.update.fields.tombstone_hasta_ms.integerValue).toBe(
      String(Date.parse("2026-12-08T11:00:00Z") + 48 * 60 * 60 * 1000),
    );
  });
});
