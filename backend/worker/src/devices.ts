import type { Deps } from "./deps";
import type { EntitlementDoc, SessionPayload } from "./env";
import { normalizeEntitlement } from "./entitlements";
import { ApiError } from "./errors";
import { DEVICE_ID_RE, sha256Hex } from "./util";

const DEVICE_TTL_MS = 30 * 24 * 60 * 60 * 1000;
export const MAX_DEVICES = 3;
/** Una escritura por hora y dispositivo como máximo al tocar el slot por uso. */
export const DEVICE_TOUCH_INTERVAL_MS = 60 * 60 * 1000;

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
  return devices.slice(-MAX_DEVICES);
}

/**
 * Añadir un móvil a una cuenta con los 3 slots ocupados sustituye a otro. Eso solo puede
 * ocurrir con una confirmación explícita (`recover=true`, el diálogo «Recuperar este móvil»),
 * nunca al renovar un token caducado. Con slots libres el alta sigue siendo normal.
 */
export function requiresDeviceRecovery(
  existing: EntitlementDoc | null,
  deviceHash: string,
  nowMs: number,
): boolean {
  const devices = activeDevices(existing, nowMs);
  return (
    devices.length >= MAX_DEVICES && !devices.some((item) => item.id_hash === deviceHash)
  );
}

async function readDeviceHash(request: Request): Promise<string | null> {
  const raw = request.headers.get("x-device-instance-id");
  if (!raw) return null;
  if (!DEVICE_ID_RE.test(raw)) {
    throw new ApiError(400, "ENTRADA_INVALIDA", "X-Device-Instance-Id inválido.");
  }
  return sha256Hex(raw);
}

/** Identificador obligatorio cuando el token ya está ligado a un dispositivo. */
export async function requireDeviceHash(request: Request): Promise<string> {
  const hash = await readDeviceHash(request);
  if (!hash) {
    throw new ApiError(400, "ENTRADA_INVALIDA", "Falta X-Device-Instance-Id.");
  }
  return hash;
}

/**
 * El uso real de la IA o de `/status` también cuenta como actividad. Sin esto, un móvil que
 * usa la IA durante horas conservaba un `visto_en_ms` viejo y la LRU podía expulsarlo antes
 * que a otro que solo se había reverificado. Devuelve `null` si no hay que escribir (throttle).
 */
export function touchDevice(
  ent: EntitlementDoc,
  deviceHash: string,
  nowMs: number,
  throttleMs = DEVICE_TOUCH_INTERVAL_MS,
): DeviceEntry[] | null {
  const devices = Array.isArray(ent.dispositivos) ? ent.dispositivos : [];
  const index = devices.findIndex((item) => item.id_hash === deviceHash);
  if (index < 0) return null;
  if (nowMs - Number(devices[index].visto_en_ms) < throttleMs) return null;
  return devices.map((item, position) =>
    position === index ? { ...item, visto_en_ms: nowMs } : item,
  );
}

/**
 * Persiste la actividad del dispositivo con throttle. Es best-effort: un fallo de escritura
 * no debe tumbar `/status` ni la IA, porque solo afecta al orden de la LRU.
 */
export async function touchDeviceUsage(
  deps: Pick<Deps, "firestore">,
  ent: EntitlementDoc,
  deviceHash: string,
  nowMs: number,
): Promise<EntitlementDoc> {
  const devices = touchDevice(ent, deviceHash, nowMs);
  if (!devices) return ent;
  const path = `entitlements/${ent.token_hash}`;
  try {
    await deps.firestore.runTransaction(async (tx) => {
      const raw = await tx.get(path);
      const current = normalizeEntitlement(raw);
      if (!current) return;
      const next = touchDevice(current, deviceHash, nowMs);
      if (next) tx.set(path, { ...raw, dispositivos: next });
    });
  } catch {
    // La marca de uso es una optimización de la LRU; se reintenta en la siguiente petición.
  }
  return { ...ent, dispositivos: devices };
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
  // Si el dispositivo del token ya no ocupa slot, el 403 propio se devuelve incluso sin
  // cabecera: el móvil expulsado debe recibir el flujo de recuperación, no un 400 genérico.
  if (!activeDevices(ent, nowMs).some((item) => item.id_hash === session.dev)) {
    throw new ApiError(
      403,
      "DISPOSITIVO_NO_VINCULADO",
      "Este dispositivo ya no está entre los 3 vinculados a la suscripción.",
    );
  }
  const hash = await requireDeviceHash(request);
  if (hash !== session.dev) {
    throw new ApiError(
      403,
      "DISPOSITIVO_NO_VINCULADO",
      "La sesión pertenece a otro dispositivo.",
    );
  }
}
