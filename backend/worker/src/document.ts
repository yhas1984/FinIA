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
const MAX_DECOMPRESSED_BYTES = 16 * 1024 * 1024;
const MAX_STREAMS = 64;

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

function countPagesInText(text: string): number {
  const pageMatches = (text.match(/\/Type\s*\/Page(?![s])/g) ?? []).length;
  if (pageMatches > 0) return pageMatches;
  const counts = [...text.matchAll(/\/Count\s+(\d+)/g)].map((match) => Number(match[1]));
  return counts.length > 0 ? Math.max(...counts) : 0;
}

async function inflate(
  data: Uint8Array,
  format: "deflate" | "deflate-raw",
): Promise<Uint8Array | null> {
  try {
    const source = new Blob([data as unknown as BlobPart]).stream().pipeThrough(
      new DecompressionStream(format),
    );
    const reader = source.getReader();
    const chunks: Uint8Array[] = [];
    let total = 0;
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      if (!value) continue;
      total += value.byteLength;
      if (total > MAX_DECOMPRESSED_BYTES) {
        await reader.cancel();
        return null;
      }
      chunks.push(value);
    }
    const output = new Uint8Array(total);
    let offset = 0;
    for (const chunk of chunks) {
      output.set(chunk, offset);
      offset += chunk.byteLength;
    }
    return output;
  } catch {
    return null;
  }
}

async function countCompressedPages(bytes: Uint8Array, text: string): Promise<number> {
  let pages = 0;
  let maxCount = 0;
  let streams = 0;
  for (const match of text.matchAll(/stream\r?\n/g)) {
    if (streams >= MAX_STREAMS) break;
    const dictionaryStart = text.lastIndexOf("<<", match.index ?? 0);
    const dictionary = text.slice(Math.max(0, dictionaryStart), match.index ?? 0);
    if (!/\/FlateDecode\b/.test(dictionary)) continue;
    const dataStart = (match.index ?? 0) + match[0].length;
    const endMarker = text.indexOf("endstream", dataStart);
    if (endMarker < 0) continue;
    const lengthMatch = /\/Length\s+(\d+)\b/.exec(dictionary);
    let dataEnd = endMarker;
    let usedDeclaredLength = false;
    if (lengthMatch) {
      const declared = Number(lengthMatch[1]);
      if (Number.isFinite(declared) && declared > 0 && dataStart + declared <= bytes.length) {
        dataEnd = dataStart + declared;
        usedDeclaredLength = true;
      }
    }
    if (!usedDeclaredLength) {
      while (dataEnd > dataStart && (bytes[dataEnd - 1] === 0x0a || bytes[dataEnd - 1] === 0x0d)) {
        dataEnd--;
      }
    }
    const compressed = bytes.subarray(dataStart, dataEnd);
    if (compressed.length === 0) continue;
    streams++;
    const inflated =
      (await inflate(compressed, "deflate")) ?? (await inflate(compressed, "deflate-raw"));
    if (!inflated) continue;
    const inflatedText = new TextDecoder("latin1").decode(inflated);
    const pageMatches = (inflatedText.match(/\/Type\s*\/Page(?![s])/g) ?? []).length;
    pages += pageMatches;
    const counts = [...inflatedText.matchAll(/\/Count\s+(\d+)/g)].map((match) => Number(match[1]));
    if (counts.length > 0) maxCount = Math.max(maxCount, ...counts);
  }
  return pages > 0 ? pages : maxCount;
}

export async function inspectPdf(
  bytes: Uint8Array,
): Promise<{ encrypted: boolean; pages: number }> {
  const text = new TextDecoder("latin1").decode(bytes);
  const encrypted = /\/Encrypt\b/.test(text);
  const directPages = countPagesInText(text);
  if (encrypted || directPages > 0) {
    return { encrypted, pages: directPages };
  }
  // Modern PDFs can keep page dictionaries inside Flate-compressed object streams.
  const compressedPages = await countCompressedPages(bytes, text);
  return { encrypted: false, pages: compressedPages };
}
