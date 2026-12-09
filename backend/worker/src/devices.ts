import type { EntitlementDoc, SessionPayload } from "./env";
import { ApiError } from "./errors";
import { DEVICE_ID_RE, sha256Hex } from "./util";

const DEVICE_TTL_MS = 30 * 24 * 60 * 60 * 1000;

export interface DeviceEntry {
  id_hash: string;
  visto_en_ms: number;
}

/** Slots de los últimos 30 días, en orden de uso. */
export function activeDevices(
  existing: EntitlementDoc | null,
  nowMs: number,
): DeviceEntry[] {
  const cutoff = nowMs - DEVICE_TTL_MS;
  return Array.isArray(existing?.dispositivos)
    ? existing.dispositivos.filter(
        (item) => item && typeof item.id_hash === "string" && Number(item.visto_en_ms) >= cutoff,
      )
    : [];
}

/**
 * Límite de 3 dispositivos *simultáneos*, no 3 instalaciones históricas. El dispositivo
 * que renueva sustituye al que lleva más tiempo sin aparecer. Así una reinstalación o un
 * móvil nuevo se autocuran sin dejar al cliente legítimo bloqueado 30 días.
 */
export function mergeDevices(
  existing: EntitlementDoc | null,
  deviceHash: string,
  nowMs: number,
): DeviceEntry[] {
  let devices = activeDevices(existing, nowMs);
  devices = devices.filter((item) => item.id_hash !== deviceHash);
  devices.push({ id_hash: deviceHash, visto_en_ms: nowMs });
  devices.sort((a, b) => a.visto_en_ms - b.visto_en_ms);
  return devices.slice(-3);
}

/** Identificador obligatorio en /verify y /session: sin él no hay slot que aplicar. */
export async function requireDeviceHash(request: Request): Promise<string> {
  const raw = request.headers.get("x-device-instance-id");
  if (!raw) {
    throw new ApiError(400, "ENTRADA_INVALIDA", "Falta X-Device-Instance-Id.");
  }
  if (!DEVICE_ID_RE.test(raw)) {
    throw new ApiError(400, "ENTRADA_INVALIDA", "X-Device-Instance-Id inválido.");
  }
  return sha256Hex(raw);
}

/**
 * Un token con `dev` solo vale en ese dispositivo y mientras siga entre los 3 slots.
 * Los tokens sin `dev` se aceptan hasta su `exp` (máximo 24 h) por compatibilidad.
 */
export async function assertSessionDevice(
  request: Request,
  session: SessionPayload,
  ent: EntitlementDoc,
  nowMs: number,
): Promise<void> {
  if (!session.dev) return;
  const hash = await requireDeviceHash(request);
  if (hash !== session.dev) {
    throw new ApiError(403, "SIN_SUSCRIPCION", "La sesión pertenece a otro dispositivo.");
  }
  if (!activeDevices(ent, nowMs).some((item) => item.id_hash === hash)) {
    throw new ApiError(
      403,
      "SIN_SUSCRIPCION",
      "Este dispositivo ya no está vinculado a la suscripción.",
    );
  }
}
