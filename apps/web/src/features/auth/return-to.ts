export const LOGIN_PATH = '/login';
export const RETURN_TO_PARAM = 'returnTo';

/** Pages a signed-in user is sent away from; returning to them after sign-in would only bounce. */
const GUEST_ONLY_PATHS = new Set(['/login', '/register']);

const BACKSLASH = 0x5c;
const DELETE = 0x7f;

/**
 * C0 controls, DEL and the backslash: URL parsers drop tabs/newlines and read `\` as `/`, which can turn an
 * innocent-looking `/\evil.example` or `/<TAB>/evil.example` into another origin.
 */
function hasUnsafeCharacter(value: string): boolean {
  for (let index = 0; index < value.length; index += 1) {
    const code = value.charCodeAt(index);
    if (code < 0x20 || code === DELETE || code === BACKSLASH) {
      return true;
    }
  }
  return false;
}

/**
 * Keeps a post-sign-in destination only if it is a path of this app (FR-310, A-28, AC-307): it must start with a
 * single `/`, and after URL parsing it must still be on this origin. Everything else — `https://evil.example`,
 * `//evil.example`, `javascript:alert(1)`, `/\evil.example` — is dropped, and the caller falls back to the dashboard.
 *
 * @returns path + query + fragment of an internal page, or `null`
 */
export function sanitizeReturnTo(raw: string | null | undefined, origin: string = window.location.origin): string | null {
  if (!raw || !raw.startsWith('/') || raw.startsWith('//') || hasUnsafeCharacter(raw)) {
    return null;
  }
  let url: URL;
  try {
    url = new URL(raw, origin);
  } catch {
    return null;
  }
  // Dot segments collapse during parsing: `/.//evil.example` becomes the path `//evil.example`, which a later
  // navigation would read as a protocol-relative URL to another origin (P2-T04 S-01). Re-check after normalising.
  if (url.origin !== origin || url.pathname.startsWith('//') || GUEST_ONLY_PATHS.has(url.pathname)) {
    return null;
  }
  return `${url.pathname}${url.search}${url.hash}`;
}

/** `/login?returnTo=<current page>` for a protected page; plain `/login` from the dashboard. */
export function loginPathFor(location: { pathname: string; search: string }): string {
  const current = `${location.pathname}${location.search}`;
  if (current === '/' || !sanitizeReturnTo(current)) {
    return LOGIN_PATH;
  }
  return `${LOGIN_PATH}?${new URLSearchParams({ [RETURN_TO_PARAM]: current }).toString()}`;
}

/** Carries a validated `returnTo` between the sign-in and registration screens. */
export function withReturnTo(path: string, returnTo: string | null): string {
  return returnTo ? `${path}?${new URLSearchParams({ [RETURN_TO_PARAM]: returnTo }).toString()}` : path;
}
