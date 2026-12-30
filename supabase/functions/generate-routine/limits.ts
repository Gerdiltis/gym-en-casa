// Limits that keep the OpenRouter bill under control.
export const MAX_BODY_BYTES = 32 * 1024;
export const MAX_SLUGS = 300;
export const LEVELS = ["principiante", "intermedio", "avanzado"];

/** Reads the body, giving up as soon as it exceeds `max` bytes (null = too large). */
export async function readLimited(req: Request, max = MAX_BODY_BYTES): Promise<string | null> {
  if (Number(req.headers.get("content-length") ?? 0) > max) return null;
  if (!req.body) return "";
  const decoder = new TextDecoder();
  let size = 0;
  let text = "";
  for await (const chunk of req.body) {
    size += chunk.byteLength;
    if (size > max) return null;
    text += decoder.decode(chunk, { stream: true });
  }
  return text + decoder.decode();
}

/** Only strings that look like catalog slugs, never more than MAX_SLUGS. */
export function slugList(value: unknown): string[] {
  if (!Array.isArray(value)) return [];
  return value.slice(0, MAX_SLUGS).filter((s): s is string => typeof s === "string" && /^[a-z0-9_-]{1,80}$/.test(s));
}

/** Positive integer from an environment variable; 0 is valid and switches the AI off. */
export function limitFrom(value: string | undefined, fallback: number): number {
  if (value === undefined || !/^\d{1,9}$/.test(value.trim())) return fallback;
  return Number(value);
}
