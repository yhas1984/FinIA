import type { EntitlementDoc, QuotaDoc } from "./env";
import { addMonthsUtc, isoDateUtc, isoSeconds } from "./util";

export const LIMITS = {
  escaneosMes: 150,
  consultasMes: 150,
  avisoPorcentaje: 80,
  maxPaginasPdf: 20,
  paginasPorEscaneo: 5,
  maxTurnosChat: 6,
  maxMensajesChat: 12,
  maxCharsMensaje: 2000,
  maxCharsTotal: 16000,
} as const;

export interface PeriodInfo {
  periodo: string;
  inicioMs: number;
  reiniciaMs: number;
}

export function isAnnualPlan(basePlanId: string | null | undefined, startMs: number, expiryMs: number): boolean {
  if (basePlanId && /anual|annual|year/i.test(basePlanId)) return true;
  return expiryMs - startMs > 60 * 24 * 60 * 60 * 1000;
}

export function computePeriod(
  startMs: number,
  expiryMs: number,
  nowMs: number,
  annual: boolean,
  testPurchase = false,
): PeriodInfo {
  // Play can renew a test subscription several times on one UTC day.
  // Never apply accelerated cycles to a purchase based on duration alone.
  if (testPurchase) {
    return { periodo: `test_${expiryMs}`, inicioMs: startMs, reiniciaMs: expiryMs };
  }
  if (!annual) {
    return {
      periodo: `${isoDateUtc(startMs)}_${isoDateUtc(expiryMs)}`,
      inicioMs: startMs,
      reiniciaMs: expiryMs,
    };
  }

  // Always anchor to the original day. February must not move a Jan 31
  // renewal to Mar 28, and an old subscription must not reuse month 24.
  const origin = new Date(startMs);
  const reference = Math.max(startMs, Math.min(nowMs, expiryMs - 1));
  const current = new Date(reference);
  let index = (current.getUTCFullYear() - origin.getUTCFullYear()) * 12
    + current.getUTCMonth() - origin.getUTCMonth();
  if (index > 0 && addMonthsUtc(startMs, index) > reference) index--;
  const start = addMonthsUtc(startMs, index);
  const end = Math.min(addMonthsUtc(startMs, index + 1), expiryMs);
  return {
    periodo: `${isoDateUtc(start)}_${isoDateUtc(end)}`,
    inicioMs: start,
    reiniciaMs: end,
  };
}

export function periodForEntitlement(ent: EntitlementDoc, nowMs: number): PeriodInfo {
  const annual = isAnnualPlan(ent.base_plan_id, ent.inicio_ciclo_ms, ent.fin_periodo_ms);
  return computePeriod(ent.inicio_ciclo_ms, ent.fin_periodo_ms, nowMs, annual, ent.compra_prueba === true);
}

export function quotaView(escaneosUsados: number, consultasUsadas: number) {
  return {
    escaneosRestantes: Math.max(0, LIMITS.escaneosMes - escaneosUsados),
    consultasRestantes: Math.max(0, LIMITS.consultasMes - consultasUsadas),
    aviso80:
      escaneosUsados >= Math.ceil((LIMITS.escaneosMes * LIMITS.avisoPorcentaje) / 100) ||
      consultasUsadas >= Math.ceil((LIMITS.consultasMes * LIMITS.avisoPorcentaje) / 100),
  };
}

export function quotaContext(period: PeriodInfo, escaneosUsados: number, consultasUsadas: number) {
  const view = quotaView(escaneosUsados, consultasUsadas);
  return {
    periodo: period.periodo,
    escaneosRestantes: view.escaneosRestantes,
    consultasRestantes: view.consultasRestantes,
    aviso80: view.aviso80,
    fechaReinicio: isoSeconds(period.reiniciaMs),
  };
}

export function quotaHeaders(quota: QuotaDoc): Record<string, string> {
  const view = quotaView(quota.escaneos_usados, quota.consultas_usadas);
  return {
    "X-FinAI-Periodo": quota.periodo,
    "X-FinAI-Escaneos-Restantes": String(view.escaneosRestantes),
    "X-FinAI-Consultas-Restantes": String(view.consultasRestantes),
    "X-FinAI-Aviso-80": String(view.aviso80),
    "X-FinAI-Fecha-Reinicio": isoSeconds(quota.reinicia_en_ms),
  };
}

export function limitesPayload() {
  return {
    escaneos_mes: LIMITS.escaneosMes,
    consultas_mes: LIMITS.consultasMes,
    aviso_porcentaje: LIMITS.avisoPorcentaje,
    max_paginas_pdf: LIMITS.maxPaginasPdf,
    paginas_por_escaneo: LIMITS.paginasPorEscaneo,
    max_turnos_chat: LIMITS.maxTurnosChat,
  };
}
