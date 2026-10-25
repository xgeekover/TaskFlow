/**
 * Messages browsers (and Vite's preload helper) use when a lazily loaded file is
 * missing — typically because a new deployment replaced the hashed chunk names.
 */
const CHUNK_LOAD_ERROR_PATTERN =
  /Failed to fetch dynamically imported module|error loading dynamically imported module|Importing a module script failed|Unable to preload CSS/i;

export function isChunkLoadError(error: unknown): boolean {
  return error instanceof Error && CHUNK_LOAD_ERROR_PATTERN.test(error.message);
}
