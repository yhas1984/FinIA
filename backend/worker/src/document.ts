export type DetectedMime = "image/jpeg" | "image/png" | "image/webp" | "application/pdf";

export interface DocumentInfo {
  mime: DetectedMime;
  isPdf: boolean;
  size: number;
  pages: number;
  unidades: number;
}

export const MAX_IMAGE_BYTES = 6 * 1024 * 1024;
export const MAX_PDF_BYTES = 10 * 1024 * 1024;

function startsWith(bytes: Uint8Array, signature: number[]): boolean {
  if (bytes.length < signature.length) return false;
  return signature.every((value, index) => bytes[index] === value);
}

export function detectMime(bytes: Uint8Array): DetectedMime | null {
  if (startsWith(bytes, [0xff, 0xd8, 0xff])) return "image/jpeg";
  if (startsWith(bytes, [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a])) return "image/png";
  if (
    bytes.length >= 12 &&
    startsWith(bytes, [0x52, 0x49, 0x46, 0x46]) &&
    bytes[8] === 0x57 &&
    bytes[9] === 0x45 &&
    bytes[10] === 0x42 &&
    bytes[11] === 0x50
  ) {
    return "image/webp";
  }
  if (startsWith(bytes, [0x25, 0x50, 0x44, 0x46, 0x2d])) return "application/pdf";
  return null;
}

export function inspectPdf(bytes: Uint8Array): { encrypted: boolean; pages: number } {
  const text = new TextDecoder("latin1").decode(bytes);
  const encrypted = /\/Encrypt\b/.test(text);
  let pages = (text.match(/\/Type\s*\/Page(?![s])/g) ?? []).length;
  if (pages === 0) {
    const counts = [...text.matchAll(/\/Count\s+(\d+)/g)].map((match) => Number(match[1]));
    pages = counts.length > 0 ? Math.max(...counts) : 0;
  }
  if (!encrypted && pages === 0) {
    // Modern PDFs may keep page objects inside compressed object streams.
    // Accept one unit rather than rejecting a valid document outright.
    pages = 1;
  }
  return { encrypted, pages };
}
