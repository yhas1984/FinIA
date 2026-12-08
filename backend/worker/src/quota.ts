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
): PeriodInfo {
  if (!annual) {
    return {
      periodo: `${isoDateUtc(startMs)}_${isoDateUtc(expiryMs)}`,
      inicioMs: startMs,
      reiniciaMs: expiryMs,
    };
  }

  let start = startMs;
  let end = addMonthsUtc(startMs, 1);
  if (end > expiryMs) end = expiryMs;
  let step = 1;
  while (end <= nowMs && end < expiryMs && step < 24) {
    step++;
    start = addMonthsUtc(startMs, step - 1);
    end = addMonthsUtc(startMs, step);
    if (end > expiryMs) end = expiryMs;
  }
  if (end <= start) end = expiryMs;
  return {
    periodo: `${isoDateUtc(start)}_${isoDateUtc(end)}`,
    inicioMs: start,
    reiniciaMs: end,
  };
}

export function periodForEntitlement(ent: EntitlementDoc, nowMs: number): PeriodInfo {
  const annual = isAnnualPlan(ent.base_plan_id, ent.inicio_ciclo_ms, ent.fin_periodo_ms);
  return computePeriod(ent.inicio_ciclo_ms, ent.fin_periodo_ms, nowMs, annual);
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
