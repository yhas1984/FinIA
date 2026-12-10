import { describe, expect, it } from "vitest";
import { CHAT_SYSTEM_PROMPT } from "../src/gemini-schema";

describe("reglas fiscales del chat", () => {
  it("fija el 130 de Ceuta y Melilla y los tramos 5/10/15", () => {
    expect(CHAT_SYSTEM_PROMPT).toContain(
      "5 % con tope de 2.000 € (en Ceuta, del 10 % con tope de 2.000 €)"
    );
    expect(CHAT_SYSTEM_PROMPT).toContain(
      "10 % con tope de 3.000 € del RDL 43/2026"
    );
    expect(CHAT_SYSTEM_PROMPT).toContain(
      "en Ceuta, el 15 % con tope de 3.000 €"
    );
    expect(CHAT_SYSTEM_PROMPT).toContain(
      "en Ceuta y Melilla, si procede la deducción del art. 68.4, el 8 %"
    );
    expect(CHAT_SYSTEM_PROMPT).toContain(
      "se calcula sobre el rendimiento neto previo (ingresos − gastos − amortizaciones), no sobre los gastos"
    );
    expect(CHAT_SYSTEM_PROMPT).toContain(
      "en cada trimestre, sin prorratear"
    );
    expect(CHAT_SYSTEM_PROMPT).toContain("75 € hasta 10.000 €");
    expect(CHAT_SYSTEM_PROMPT).toContain(
      "La casilla 15 lleva la suma de los negativos de la casilla 19 de trimestres anteriores no deducidos"
    );
    expect(CHAT_SYSTEM_PROMPT).toContain("17 = 14 − 15 − 16");
    expect(CHAT_SYSTEM_PROMPT).toContain(
      "02 gastos + amortizaciones + difícil justificación"
    );
    expect(CHAT_SYSTEM_PROMPT).toContain("13 = 100");
    expect(CHAT_SYSTEM_PROMPT).toContain("el 2T lleva 100 a la casilla 15");
    expect(CHAT_SYSTEM_PROMPT).not.toContain("irregularidad, Ceuta o Melilla");
  });

  it("no prorratea la línea de telefonía de uso mixto", () => {
    expect(CHAT_SYSTEM_PROMPT).toContain(
      "si una sola línea se usa también para fines privados, no deduzcas el 50 %"
    );
    expect(CHAT_SYSTEM_PROMPT).toContain("0 € en IVA y 0 € en IRPF");
    expect(CHAT_SYSTEM_PROMPT).toContain("95.Dos.2.º LIVA");
    expect(CHAT_SYSTEM_PROMPT).toContain("la línea debe ser exclusiva");
    expect(CHAT_SYSTEM_PROMPT).toContain(
      "No apliques el 30 % de suministros de vivienda a una línea móvil"
    );
  });
});
