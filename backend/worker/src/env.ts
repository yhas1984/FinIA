export interface Env {
  GCP_PROJECT_ID: string;
  FIRESTORE_DATABASE_ID?: string;

  PLAY_PACKAGE_NAME: string;
  PLAY_PACKAGE_NAME_DEV?: string;
  PLAY_SUBSCRIPTION_IDS: string;
  PLAY_LEGACY_INAPP_ID: string;
  PLAY_BASE_PLAN_IDS?: string;
  REQUIRE_PLAY_INTEGRITY?: string;

  /**
   * Fin de la ventana en la que `/verify` y `/session` aceptan clientes antiguos sin
   * `X-Device-Instance-Id`. Pasada la fecha, la cabecera es obligatoria (400).
   */
  DEVICE_HEADER_GRACE_UNTIL?: string;

  ALLOWED_CORS_ORIGINS?: string;

  GEMINI_API_KEY: string;
  GEMINI_OCR_MODEL?: string;
  GEMINI_OCR_FALLBACK_MODEL?: string;
  GEMINI_CHAT_MODEL?: string;
  GEMINI_UPLOAD_THRESHOLD_BYTES?: string;

  GOOGLE_SERVICE_ACCOUNT_JSON: string;
  SESSION_TOKEN_SECRET: string;
  SESSION_TOKEN_TTL_SEC?: string;

  RATE_LIMIT_PER_MINUTE?: string;

  // Optional overrides used by tests and local tooling.
  FIREBASE_JWKS_URL?: string;
  OAUTH_TOKEN_URL?: string;
  PLAY_API_BASE?: string;
  PLAY_INTEGRITY_BASE?: string;
  IDENTITY_TOOLKIT_BASE?: string;
  GEMINI_API_BASE?: string;
  GEMINI_UPLOAD_BASE?: string;
  FIRESTORE_API_BASE?: string;
}

export interface FirebaseUser {
  uid: string;
  email: string | null;
  providers: string[];
  authTime: number | null;
}

export interface SessionPayload {
  sub: string;
  th: string;
  pkg: string;
  ai: true;
  /** Hash del dispositivo ligado a la sesión. Ausente solo en tokens legacy. */
  dev?: string;
  iat: number;
  exp: number;
  iss: string;
}

export interface EntitlementDoc {
  token_hash: string;
  /** Legacy camelCase duplicate written for backend/billing compatibility. */
  tokenHash?: string;
  uid: string | null;
  tipo: "subscription" | "one_time";
  product_id: string;
  base_plan_id: string | null;
  estado: string;
  subscription_state_play: string | null;
  auto_renovacion: boolean;
  inicio_ciclo_ms: number;
  fin_periodo_ms: number;
  periodo: string | null;
  fecha_reinicio_ms: number | null;
  ai_incluida: boolean;
  vinculado_uid?: string | null;
  linked_from_token_hash?: string | null;
  reemplazada_por_token_hash?: string | null;
  dispositivos?: Array<{ id_hash: string; visto_en_ms: number }>;
  created_at: string;
  updated_at: string;
}

export interface QuotaDoc {
  token_hash: string;
  periodo: string;
  inicio_ms: number;
  reinicia_en_ms: number;
  escaneos_usados: number;
  escaneos_limite: number;
  consultas_usadas: number;
  consultas_limite: number;
  actualizado_en_ms: number;
}

export interface IdempotencyDoc {
  idempotency_key: string;
  uid: string;
  token_hash: string;
  recurso: "ocr" | "chat";
  unidades: number;
  estado: "en_vuelo" | "completado";
  request_hash: string;
  expira_en_ms: number;
  creado_en_ms: number;
  completado_en_ms?: number;
  respuesta_status?: number;
  respuesta_headers?: string;
  /** Path of the quota document touched by this reservation (for orphan leases). */
  quota_path?: string;
  periodo?: string;
  kind?: "escaneos" | "consultas";
}
