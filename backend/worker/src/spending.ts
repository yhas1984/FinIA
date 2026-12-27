// Older Android clients send ledger questions as plain chat. Only Android can
// read receipts. Never answer those questions from prior conversational amounts.
export type SpendingIntent = "monthly" | "query" | "chat";

const spendingVerb = /^cuanto (?:dinero )?(?:me )?(?:he gastado|gaste|gasto|llevo gastado|llevo gastando)\b/;
const spendingNoun = /^(?:(?:cual es|cual fue|cuales son|a cuanto ascienden?) )?(?:el )?(?:total de |resumen de )?(?:(?:mi|mis|los|el) )?gastos?(?: total(?:es)?)?\b/;
const spendingEnglish = /^(?:how much (?:did i spend|have i spent)|(?:my )?(?:total )?(?:expenses|spending))\b/;
const month = /^(?:en total )?(?:de |del |en )?(?:este mes|mes actual|lo que va de mes)$/;
const whenOrWhere = /^(?:en|de|del|hoy|ayer|este|esta|estas|estos|el|la|durante|desde|entre|por|sin|excepto|lo que va|this|last|today|yesterday|on|at|for|in|during|from|between)\b/;

export function spendingIntent(text: string): SpendingIntent {
  const clean = text.normalize("NFD").replace(/\p{M}+/gu, "").toLowerCase()
    .replace(/[^a-z0-9]+/g, " ").trim()
    .replace(/^(?:por favor |please )/, "").replace(/ (?:por favor|please)$/, "")
    .replace(/^(?:me puedes decir|puedes decirme|dime|muestrame|ensename|calcula|suma|ver|show me) /, "");
  const verb = spendingVerb.exec(clean);
  const noun = spendingNoun.exec(clean);
  const english = spendingEnglish.exec(clean);
  const lead = verb ?? noun ?? english;
  if (!lead || /\b(?:registra|anade|guarda|apunta|borra|elimina|corrige|cambia|edita|add|delete|update)\b/.test(clean)) {
    return "chat";
  }
  const rest = clean.slice(lead[0].length).trim();
  if (english ? /^(?:for )?this month$/.test(rest) : month.test(rest)) return "monthly";
  // More complex requests need the structured query schema to distinguish a
  // merchant, category, product and date range. Don't turn statements into queries.
  if (whenOrWhere.test(rest) || (!rest && (verb || clean.startsWith("how much ")))) return "query";
  return "chat";
}
