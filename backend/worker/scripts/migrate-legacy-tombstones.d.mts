export interface MigrationArgs {
  apply: boolean;
  verbose: boolean;
  help: boolean;
}

export interface MigrationConfig {
  projectId: string;
  databaseId: string;
}

export interface ServiceAccount {
  client_email: string;
  private_key: string;
  token_uri?: string;
}

export interface MigrationOptions {
  fetchImpl?: typeof fetch;
  accessToken: string;
  projectId: string;
  databaseId?: string;
  apply?: boolean;
  nowMs?: number;
  pageSize?: number;
}

export interface MigrationResult {
  candidates: number;
  migrated: number;
  usersDeleted: number;
  dryRun: boolean;
  hashes: string[];
}

export function sha256Base64Url(value: string): string;
export function parseArgs(argv: string[]): MigrationArgs;
export function resolveConfig(env?: Record<string, string | undefined>): MigrationConfig;
export function loadServiceAccount(env?: Record<string, string | undefined>): Promise<ServiceAccount>;
export function getAccessToken(
  credentials: ServiceAccount,
  fetchImpl?: typeof fetch,
  nowMs?: number,
): Promise<string>;
export function listLegacyUsers(options: {
  fetchImpl?: typeof fetch;
  accessToken: string;
  projectId: string;
  databaseId: string;
  pageSize?: number;
}): Promise<Array<{ name: string; fields: Record<string, unknown> }>>;
export function migrateLegacyTombstones(options: MigrationOptions): Promise<MigrationResult>;
export function main(
  argv?: string[],
  env?: Record<string, string | undefined>,
  fetchImpl?: typeof fetch,
): Promise<MigrationResult | null>;
