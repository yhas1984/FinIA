export interface QuotaContext {
  periodo: string;
  escaneosRestantes: number;
  consultasRestantes: number;
  aviso80: boolean;
  fechaReinicio: string;
}

export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly context?: QuotaContext;
  readonly retryAfterSec?: number;

  constructor(
    status: number,
    code: string,
    message: string,
    options: { context?: QuotaContext; retryAfterSec?: number } = {},
  ) {
    super(message);
    this.name = "ApiError";
    this.status = status;
    this.code = code;
    this.context = options.context;
    this.retryAfterSec = options.retryAfterSec;
  }
}

export function errorEnvelope(
  code: string,
  message: string,
  context?: QuotaContext,
  retryAfterSec?: number,
): Record<string, unknown> {
  return {
    ok: false,
    codigo: code,
    mensaje: message,
    periodo: context?.periodo ?? null,
    cuota_restante: context
      ? { escaneos: context.escaneosRestantes, consultas: context.consultasRestantes }
      : null,
    fecha_reinicio: context?.fechaReinicio ?? null,
    aviso_80_por_ciento: context?.aviso80 ?? null,
    fallback: context ? { modo_manual_disponible: true, byok_disponible: true } : null,
    reintentar_en_seg: retryAfterSec ?? null,
  };
}

export function unauthorized(message = "Token de sesión ausente o inválido."): ApiError {
  return new ApiError(401, "TOKEN_INVALIDO", message);
}
