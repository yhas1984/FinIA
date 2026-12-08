import type { Deps } from "./deps";
import type { Env, FirebaseUser, SessionPayload } from "./env";
import { ApiError } from "./errors";
import { verifyFirebaseIdToken } from "./firebase";
import { verifySessionToken } from "./session";
import { parseBearer } from "./util";

export function requireBearer(request: Request): string {
  const token = parseBearer(request.headers.get("authorization"));
  if (!token) throw new ApiError(401, "TOKEN_INVALIDO", "Falta el token de autorización.");
  return token;
}

export async function requireFirebaseUser(
  request: Request,
  env: Env,
  deps: Deps,
): Promise<FirebaseUser> {
  const token = requireBearer(request);
  return verifyFirebaseIdToken(token, env, deps.fetch, deps.now());
}

export async function requireSession(
  request: Request,
  env: Env,
  deps: Deps,
): Promise<SessionPayload> {
  const token = requireBearer(request);
  return verifySessionToken(token, env, deps.now());
}

export function requireAppPackage(request: Request, env: Env): string {
  const appPackage = request.headers.get("x-app-package");
  const allowed = [env.PLAY_PACKAGE_NAME, env.PLAY_PACKAGE_NAME_DEV].filter(Boolean) as string[];
  if (!appPackage || !allowed.includes(appPackage)) {
    throw new ApiError(400, "ENTRADA_INVALIDA", "Cabecera X-App-Package ausente o no permitida.");
  }
  return appPackage;
}
