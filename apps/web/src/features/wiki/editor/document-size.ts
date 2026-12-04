/**
 * The size check before a save (FR-358, ADR-013 §3.6 "크기의 세 지점"): the UTF-8 bytes of the whole request body
 * `{version, doc}` — what the server counts against its 1 MiB limit. From 90% the editor warns; above the limit it does
 * not send (the server's 413 is the last line of defence).
 */
export const MAX_REQUEST_BYTES = 1_048_576;
export const WARN_RATIO = 0.9;

export type SizeLevel = 'ok' | 'warn' | 'over';

const encoder = new TextEncoder();

export function requestBytes(version: number, doc: unknown): number {
  return encoder.encode(JSON.stringify({ version, doc })).length;
}

export function sizeLevel(bytes: number): SizeLevel {
  if (bytes > MAX_REQUEST_BYTES) {
    return 'over';
  }
  return bytes >= MAX_REQUEST_BYTES * WARN_RATIO ? 'warn' : 'ok';
}
