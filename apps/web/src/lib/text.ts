const utf8 = new TextEncoder();

/** Bytes the string occupies in UTF-8 — what BCrypt (and the D-012 72-byte rule) counts. */
export function utf8ByteLength(value: string): number {
  return utf8.encode(value).length;
}

/**
 * Unicode code points, the unit of JSON Schema `minLength`/`maxLength` (the contract's unit), not UTF-16 code
 * units: an emoji is one character here although `'😀'.length === 2`.
 */
export function codePointLength(value: string): number {
  // The string iterator walks code points, so a surrogate pair counts once.
  return Array.from(value).length;
}
