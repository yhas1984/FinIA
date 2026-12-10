#!/usr/bin/env node
/**
 * One-off migration for legacy account tombstones.
 *
 * Commit c478a45 stored the deletion marker as `deleted_at` inside `users/{uid}`.
 * The current Worker expects `deleted_accounts/{sha256(uid)}` and removes `users/{uid}`.
 * This script copies every legacy marker to the hashed tombstone and then deletes the
 * profile document, so a deleted profile cannot be resurrected by verify/status/AI.
 *
 * Safety:
 *  - Dry-run by default; writes only with `--apply`.
 *  - Idempotent: scans only `users` documents that still have `deleted_at`, preserves the
 *    original tombstone fields when they already exist, and never prints uid/email.
 *  - Uses the Firestore REST API with the service account in GOOGLE_APPLICATION_CREDENTIALS.
 *
 * Usage:
 *   GOOGLE_APPLICATION_CREDENTIALS=/path/service-account.json \
 *   FIREBASE_PROJECT_ID=finai-501616 FIRESTORE_DATABASE_ID=finai \
 *   node scripts/migrate-legacy-tombstones.mjs [--apply] [--verbose]
 */

import { createHash, createSign } from "node:crypto";
import { readFile } from "node:fs/promises";
import { pathToFileURL } from "node:url";

const PAGE_SIZE = 300;
const USERS_PER_COMMIT = 200; // two writes per user (tombstone + delete) => 400 writes
const MAX_WRITES_PER_COMMIT = 450;
const FALLBACK_TOMBSTONE_MS = 48 * 60 * 60 * 1000;
const FIRESTORE_SCOPE = "https://www.googleapis.com/auth/datastore";
const DEFAULT_TOKEN_URL = "https://oauth2.googleapis.com/token";
const FIRESTORE_API_BASE = "https://firestore.googleapis.com/v1";

const HELP = `Migra los tombstones legacy de users/{uid} a deleted_accounts/{sha256(uid)}.

Variables obligatorias:
  GOOGLE_APPLICATION_CREDENTIALS  Ruta al JSON de la cuenta de servicio.
  FIREBASE_PROJECT_ID             Proyecto de Firebase (o FIREBASE_PROJECT).

Variables opcionales:
  FIRESTORE_DATABASE_ID           Base de Firestore (por defecto: finai).

Opciones:
  --apply     Escribe los cambios. Sin esta opción solo muestra el recuento (dry-run).
  --verbose   Muestra los hashes SHA-256 de los documentos migrados.
  --help      Muestra esta ayuda.
`;

export function sha256Base64Url(value) {
  return createHash("sha256").update(String(value), "utf8").digest("base64url");
}

export function parseArgs(argv) {
  const parsed = { apply: false, verbose: false, help: false };
  for (const arg of argv) {
    if (arg === "--apply") parsed.apply = true;
    else if (arg === "--verbose") parsed.verbose = true;
    else if (arg === "--help" || arg === "-h") parsed.help = true;
    else throw new Error(`Argumento no reconocido: ${arg}`);
  }
  return parsed;
}

export function resolveConfig(env = process.env) {
  const projectId = env.FIREBASE_PROJECT_ID || env.FIREBASE_PROJECT;
  if (!projectId) {
    throw new Error("Define FIREBASE_PROJECT_ID o FIREBASE_PROJECT.");
  }
  const databaseId = env.FIRESTORE_DATABASE_ID || env.FIREBASE_DATABASE_ID || "finai";
  return { projectId, databaseId };
}

export async function loadServiceAccount(env = process.env) {
  const file = env.GOOGLE_APPLICATION_CREDENTIALS;
  if (!file) {
    throw new Error("Define GOOGLE_APPLICATION_CREDENTIALS con la ruta al JSON de la cuenta de servicio.");
  }
  let parsed;
  try {
    parsed = JSON.parse(await readFile(file, "utf8"));
  } catch {
    throw new Error("No se pudo leer GOOGLE_APPLICATION_CREDENTIALS como JSON válido.");
  }
  if (!parsed || typeof parsed.client_email !== "string" || typeof parsed.private_key !== "string") {
    throw new Error("La cuenta de servicio debe incluir client_email y private_key.");
  }
  return parsed;
}

export async function getAccessToken(credentials, fetchImpl = fetch, nowMs = Date.now()) {
  const tokenUrl =
    typeof credentials.token_uri === "string" && credentials.token_uri
      ? credentials.token_uri
      : DEFAULT_TOKEN_URL;
  const issuedAt = Math.floor(nowMs / 1000);
  const header = Buffer.from(JSON.stringify({ alg: "RS256", typ: "JWT" })).toString("base64url");
  const payload = Buffer.from(
    JSON.stringify({
      iss: credentials.client_email,
      scope: FIRESTORE_SCOPE,
      aud: tokenUrl,
      iat: issuedAt,
      exp: issuedAt + 3600,
    }),
  ).toString("base64url");
  const unsigned = `${header}.${payload}`;
  const signer = createSign("RSA-SHA256");
  signer.update(unsigned);
  signer.end();
  const assertion = `${unsigned}.${signer.sign(credentials.private_key).toString("base64url")}`;

  const response = await fetchImpl(tokenUrl, {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }).toString(),
  });
  if (!response.ok) {
    throw new Error(`OAuth token request failed (${response.status}${await oauthErrorDetail(response)}).`);
  }
  const body = await response.json();
  if (!body || typeof body.access_token !== "string" || !body.access_token) {
    throw new Error("OAuth response did not include access_token.");
  }
  return body.access_token;
}

async function oauthErrorDetail(response) {
  try {
    const body = await response.json();
    if (body && typeof body.error === "string") return `: ${body.error}`;
  } catch {
    // No body or not JSON: the status code is enough.
  }
  return "";
}

function firestoreDocumentsUrl(projectId, databaseId) {
  return `${FIRESTORE_API_BASE}/projects/${encodeURIComponent(projectId)}/databases/${encodeURIComponent(
    databaseId,
  )}/documents`;
}

async function firestoreError(operation, response) {
  let detail = "";
  try {
    const body = await response.json();
    const status = body?.error?.status;
    if (typeof status === "string") detail = ` ${status}`;
  } catch {
    // Keep the numeric status only; never echo response bodies that could contain data.
  }
  return new Error(`Firestore ${operation} failed (${response.status}${detail}).`);
}

function authHeaders(accessToken) {
  return {
    authorization: `Bearer ${accessToken}`,
    "content-type": "application/json",
  };
}

function stringField(fields, name) {
  const value = fields?.[name]?.stringValue;
  return typeof value === "string" && value.length > 0 ? value : null;
}

function numberField(fields, name) {
  const value = fields?.[name];
  if (!value || typeof value !== "object") return null;
  if (typeof value.integerValue === "string") {
    const parsed = Number(value.integerValue);
    return Number.isFinite(parsed) ? parsed : null;
  }
  if (typeof value.doubleValue === "number") {
    return Number.isFinite(value.doubleValue) ? value.doubleValue : null;
  }
  return null;
}

function documentUid(name) {
  const slash = name.lastIndexOf("/");
  if (slash < 0 || slash === name.length - 1) {
    throw new Error("Firestore returned a users document without an identifier.");
  }
  return decodeURIComponent(name.slice(slash + 1));
}

export async function listLegacyUsers(options) {
  const {
    fetchImpl = fetch,
    accessToken,
    projectId,
    databaseId,
    pageSize = PAGE_SIZE,
  } = options;
  const base = firestoreDocumentsUrl(projectId, databaseId);
  const users = [];
  let offset = 0;

  for (;;) {
    const response = await fetchImpl(`${base}:runQuery`, {
      method: "POST",
      headers: authHeaders(accessToken),
      body: JSON.stringify({
        structuredQuery: {
          from: [{ collectionId: "users" }],
          // A range filter on deleted_at requires the field to exist and be a string.
          where: {
            fieldFilter: {
              field: { fieldPath: "deleted_at" },
              op: "GREATER_THAN_OR_EQUAL",
              value: { stringValue: "" },
            },
          },
          offset,
          limit: pageSize,
        },
      }),
    });
    if (!response.ok) throw await firestoreError("runQuery", response);
    const payload = await response.json();
    const rows = Array.isArray(payload) ? payload : [];
    const docs = rows
      .filter((row) => row && row.document && typeof row.document.name === "string")
      .map((row) => ({ name: row.document.name, fields: row.document.fields ?? {} }));
    users.push(...docs);
    if (docs.length < pageSize) break;
    offset += docs.length;
  }

  return users;
}

async function batchGetDocuments(options, names) {
  const { fetchImpl = fetch, accessToken, projectId, databaseId } = options;
  if (names.length === 0) return new Map();
  const base = firestoreDocumentsUrl(projectId, databaseId);
  const response = await fetchImpl(`${base}:batchGet`, {
    method: "POST",
    headers: authHeaders(accessToken),
    body: JSON.stringify({ documents: names }),
  });
  if (!response.ok) throw await firestoreError("batchGet", response);
  const payload = await response.json();
  const found = new Map();
  for (const item of Array.isArray(payload) ? payload : []) {
    if (item?.found?.name && typeof item.found.name === "string") {
      found.set(item.found.name, item.found.fields ?? {});
    }
  }
  return found;
}

function buildTombstone(legacyFields, existingFields, nowMs) {
  const legacyDeletedAt = stringField(legacyFields, "deleted_at");
  if (!legacyDeletedAt) return null;

  const existingDeletedAt = stringField(existingFields, "deleted_at");
  const existingUpdatedAt = stringField(existingFields, "updated_at");
  const legacyUpdatedAt = stringField(legacyFields, "updated_at");
  const existingUntil = numberField(existingFields, "tombstone_hasta_ms");
  const legacyUntil = numberField(legacyFields, "tombstone_hasta_ms");
  const parsedDeletedAt = Date.parse(legacyDeletedAt);
  const fallbackUntil =
    (Number.isFinite(parsedDeletedAt) ? parsedDeletedAt : nowMs) + FALLBACK_TOMBSTONE_MS;

  return {
    deleted_at: existingDeletedAt ?? legacyDeletedAt,
    updated_at: existingUpdatedAt ?? legacyUpdatedAt ?? legacyDeletedAt,
    tombstone_hasta_ms: existingUntil ?? legacyUntil ?? fallbackUntil,
  };
}

async function commitWrites(options, writes) {
  const { fetchImpl = fetch, accessToken, projectId, databaseId } = options;
  const base = firestoreDocumentsUrl(projectId, databaseId);
  for (let start = 0; start < writes.length; start += MAX_WRITES_PER_COMMIT) {
    const chunk = writes.slice(start, start + MAX_WRITES_PER_COMMIT);
    const response = await fetchImpl(`${base}:commit`, {
      method: "POST",
      headers: authHeaders(accessToken),
      body: JSON.stringify({ writes: chunk }),
    });
    if (!response.ok) throw await firestoreError("commit", response);
  }
}

export async function migrateLegacyTombstones(options) {
  const {
    fetchImpl = fetch,
    accessToken,
    projectId,
    databaseId = "finai",
    apply = false,
    nowMs = Date.now(),
    pageSize = PAGE_SIZE,
  } = options;
  if (!accessToken) throw new Error("Falta accessToken para consultar Firestore.");

  const base = firestoreDocumentsUrl(projectId, databaseId);
  const users = await listLegacyUsers({
    fetchImpl,
    accessToken,
    projectId,
    databaseId,
    pageSize,
  });

  const hashes = [];
  let migrated = 0;
  let usersDeleted = 0;

  for (let offset = 0; offset < users.length; offset += USERS_PER_COMMIT) {
    const batch = users.slice(offset, offset + USERS_PER_COMMIT);
    const items = batch.map((doc) => {
      const uid = documentUid(doc.name);
      const hash = sha256Base64Url(uid);
      return { uid, hash, legacyFields: doc.fields };
    });
    const targetNames = items.map((item) => `${base}/deleted_accounts/${item.hash}`);
    const existing = await batchGetDocuments(
      { fetchImpl, accessToken, projectId, databaseId },
      targetNames,
    );

    const writes = [];
    for (const item of items) {
      const targetName = `${base}/deleted_accounts/${item.hash}`;
      const tombstone = buildTombstone(item.legacyFields, existing.get(targetName) ?? {}, nowMs);
      if (!tombstone) continue;
      hashes.push(item.hash);
      migrated += 1;
      writes.push({
        update: {
          name: targetName,
          fields: {
            deleted_at: { stringValue: tombstone.deleted_at },
            updated_at: { stringValue: tombstone.updated_at },
            tombstone_hasta_ms: { integerValue: String(tombstone.tombstone_hasta_ms) },
          },
        },
        updateMask: {
          fieldPaths: ["deleted_at", "updated_at", "tombstone_hasta_ms"],
        },
      });
      writes.push({ delete: `${base}/users/${encodeURIComponent(item.uid)}` });
    }

    if (apply && writes.length > 0) {
      await commitWrites({ fetchImpl, accessToken, projectId, databaseId }, writes);
      usersDeleted += writes.filter((write) => "delete" in write).length;
    }
  }

  return {
    candidates: users.length,
    migrated,
    usersDeleted,
    dryRun: !apply,
    hashes,
  };
}

export async function main(argv = process.argv.slice(2), env = process.env, fetchImpl = fetch) {
  const args = parseArgs(argv);
  if (args.help) {
    console.log(HELP);
    return null;
  }
  const { projectId, databaseId } = resolveConfig(env);
  const credentials = await loadServiceAccount(env);
  const accessToken = await getAccessToken(credentials, fetchImpl, Date.now());
  const result = await migrateLegacyTombstones({
    fetchImpl,
    accessToken,
    projectId,
    databaseId,
    apply: args.apply,
  });

  console.log(`Proyecto ${projectId}, base Firestore ${databaseId}.`);
  console.log(`Candidatos con deleted_at en users/: ${result.candidates}.`);
  if (args.verbose) {
    for (const hash of result.hashes) console.log(`- sha256:${hash}`);
  }
  if (!args.apply) {
    console.log(
      `Dry run: se migrarían ${result.migrated} tombstone(s) y se borrarían ${result.migrated} documento(s) users/{uid}.`,
    );
    console.log("Repite con --apply para escribir.");
    return result;
  }
  console.log(
    `Aplicado: ${result.migrated} tombstone(s) en deleted_accounts y ${result.usersDeleted} documento(s) users/{uid} borrados.`,
  );
  return result;
}

const invokedDirectly =
  process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href;
if (invokedDirectly) {
  main().catch((error) => {
    console.error(`Error: ${error instanceof Error ? error.message : "fallo desconocido"}`);
    process.exitCode = 1;
  });
}
