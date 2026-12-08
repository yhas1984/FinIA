const FORBIDDEN_FIELDS = new Set(["__proto__", "constructor", "prototype"]);

export function toFsFields(data: Record<string, unknown>): Record<string, unknown> {
  const fields: Record<string, unknown> = {};
  for (const [key, value] of Object.entries(data)) {
    if (value === undefined || FORBIDDEN_FIELDS.has(key)) continue;
    fields[key] = toFsValue(value);
  }
  return fields;
}

export function toFsValue(value: unknown): Record<string, unknown> {
  if (value === null || value === undefined) return { nullValue: null };
  if (typeof value === "string") return { stringValue: value };
  if (typeof value === "boolean") return { booleanValue: value };
  if (typeof value === "number") {
    if (Number.isInteger(value)) return { integerValue: String(value) };
    return { doubleValue: value };
  }
  if (Array.isArray(value)) return { arrayValue: { values: value.map(toFsValue) } };
  if (typeof value === "object") {
    return { mapValue: { fields: toFsFields(value as Record<string, unknown>) } };
  }
  return { nullValue: null };
}

export function fromFsFields(fields: Record<string, unknown> | undefined): Record<string, unknown> {
  const data: Record<string, unknown> = {};
  if (!fields) return data;
  for (const [key, value] of Object.entries(fields)) {
    if (FORBIDDEN_FIELDS.has(key)) continue;
    data[key] = fromFsValue(value as Record<string, unknown>);
  }
  return data;
}

export function fromFsValue(value: Record<string, unknown>): unknown {
  if ("nullValue" in value) return null;
  if ("stringValue" in value) return value.stringValue;
  if ("booleanValue" in value) return value.booleanValue;
  if ("integerValue" in value) return Number(value.integerValue);
  if ("doubleValue" in value) return Number(value.doubleValue);
  if ("timestampValue" in value) return value.timestampValue;
  if ("referenceValue" in value) return value.referenceValue;
  if ("bytesValue" in value) return value.bytesValue;
  if ("mapValue" in value) {
    const map = value.mapValue as { fields?: Record<string, unknown> };
    return fromFsFields(map.fields);
  }
  if ("arrayValue" in value) {
    const array = value.arrayValue as { values?: Array<Record<string, unknown>> };
    return (array.values ?? []).map(fromFsValue);
  }
  return null;
}
