/**
 * Link `href` and image `src` rules of the wiki (ADR-013 §3.7) — the same rules and the same test vectors as the
 * server's `WikiLinkPolicy` (AC-363, AC-371), so the editor never builds a document the server refuses. TipTap's Link
 * takes {@link isAllowedHref} as `isAllowedUri` (parsing, `setLink`, autolink and paste); the image parse rule takes
 * {@link isAllowedImageSrc}, and the image's render guard too. Every link — external or not — renders with
 * `rel="noopener noreferrer nofollow"` and a new tab (`wiki-schema.ts`).
 *
 * - href: `http:`, `https:`, `mailto:` and a same-origin path starting with one `/`. Never control characters, spaces,
 *   format characters or a backslash, never `//…`, never a dot segment after one percent-decode (`%2e` too, either
 *   case) — in relative paths and in the path of absolute http(s) URLs alike.
 * - A value whose percent-decoded path starts with `/api/v1/wiki/files/` (case-insensitive; repeated `/`, `;`
 *   parameters and a decoded `\` normalised first — W6 review R2) must be exactly
 *   `/api/v1/wiki/files/{lowercase uuid}/(download|preview)`; an absolute URL with that path is refused whatever the host.
 * - image src: exactly `/api/v1/wiki/files/{lowercase uuid}/preview`.
 * - Lengths are code points (R16): at most {@link MAX_URL_CODE_POINTS}; an unpaired surrogate is a format error.
 */

export const MAX_URL_CODE_POINTS = 2_048;
export const WIKI_FILE_PATH_PREFIX = '/api/v1/wiki/files/';

/** The server's field error codes for a refused value (`FieldErrorCode`). */
export type UrlViolation = 'REQUIRED' | 'INVALID_FORMAT' | 'TOO_LONG' | 'INVALID_VALUE';

export type UrlCheck =
  | { readonly ok: true; readonly fileId: string | null }
  | { readonly ok: false; readonly violation: UrlViolation };

const WIKI_FILE_PATH =
  /^\/api\/v1\/wiki\/files\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\/(download|preview)$/;
const SCHEME = /^([A-Za-z][A-Za-z0-9+.-]*):/;
/** Java `isISOControl`, `isWhitespace`, `isSpaceChar` and type FORMAT, plus `\` (`WikiLinkPolicy.isForbidden`). */
const FORBIDDEN = /[\\\p{Cc}\p{Zs}\p{Zl}\p{Zp}\p{Cf}]/u;

const ACCEPTED: UrlCheck = { ok: true, fileId: null };

function rejected(violation: UrlViolation): UrlCheck {
  return { ok: false, violation };
}

/** True when the string has a high surrogate without its low half, or a low one without its high half. */
export function hasUnpairedSurrogate(value: string): boolean {
  for (let i = 0; i < value.length; i++) {
    const unit = value.charCodeAt(i);
    if (unit >= 0xd800 && unit <= 0xdbff) {
      const next = value.charCodeAt(i + 1);
      if (!(next >= 0xdc00 && next <= 0xdfff)) {
        return true;
      }
      i++;
    } else if (unit >= 0xdc00 && unit <= 0xdfff) {
      return true;
    }
  }
  return false;
}

/** Length in code points (R16) — a supplementary-plane character counts once. */
export function codePointLength(value: string): number {
  let count = 0;
  for (let i = 0; i < value.length; i++) {
    const unit = value.charCodeAt(i);
    const next = value.charCodeAt(i + 1);
    if (unit >= 0xd800 && unit <= 0xdbff && next >= 0xdc00 && next <= 0xdfff) {
      i++;
    }
    count++;
  }
  return count;
}

function checkCommon(value: string | null | undefined): UrlCheck | null {
  if (value === null || value === undefined || value === '') {
    return rejected('REQUIRED');
  }
  if (hasUnpairedSurrogate(value)) {
    return rejected('INVALID_FORMAT');
  }
  if (codePointLength(value) > MAX_URL_CODE_POINTS) {
    return rejected('TOO_LONG');
  }
  if (FORBIDDEN.test(value)) {
    return rejected('INVALID_VALUE');
  }
  return null;
}

/** The rule for a link `href`; `fileId` is set when it is a wiki file reference (download or preview). */
export function checkHref(value: string | null | undefined): UrlCheck {
  const common = checkCommon(value);
  if (common !== null || value == null) {
    return common ?? rejected('REQUIRED');
  }
  if (value.startsWith('//')) {
    return rejected('INVALID_VALUE');
  }
  if (value.startsWith('/')) {
    return relativePath(value);
  }
  const scheme = SCHEME.exec(value);
  if (!scheme) {
    return rejected('INVALID_VALUE');
  }
  const name = asciiLower(scheme[1] ?? '');
  const afterColon = scheme[0].length;
  switch (name) {
    case 'mailto':
      return afterColon < value.length ? ACCEPTED : rejected('INVALID_VALUE');
    case 'http':
    case 'https':
      return absoluteHttp(value, afterColon);
    default:
      return rejected('INVALID_VALUE');
  }
}

/** The rule for an image `src`: exactly a wiki file preview path. */
export function checkImageSrc(value: string | null | undefined): UrlCheck {
  const common = checkCommon(value);
  if (common !== null || value == null) {
    return common ?? rejected('REQUIRED');
  }
  const path = WIKI_FILE_PATH.exec(value);
  return path && path[2] === 'preview' ? { ok: true, fileId: path[1] ?? null } : rejected('INVALID_VALUE');
}

/** TipTap Link `isAllowedUri`. */
export function isAllowedHref(value: string | null | undefined): boolean {
  return checkHref(value).ok;
}

export function isAllowedImageSrc(value: string | null | undefined): boolean {
  return checkImageSrc(value).ok;
}

function absoluteHttp(value: string, afterColon: number): UrlCheck {
  if (!value.startsWith('//', afterColon)) {
    return rejected('INVALID_VALUE');
  }
  const authorityStart = afterColon + 2;
  const authorityEnd = indexOfAny(value, authorityStart, '/?#');
  if (authorityEnd === authorityStart || authorityStart >= value.length) {
    return rejected('INVALID_VALUE'); // an empty host
  }
  if (authorityEnd < 0 || value.charAt(authorityEnd) !== '/') {
    return ACCEPTED; // no path
  }
  const pathEnd = indexOfAny(value, authorityEnd, '?#');
  const decoded = percentDecodeOnce(value.substring(authorityEnd, pathEnd < 0 ? value.length : pathEnd));
  if (decoded === null) {
    return rejected('INVALID_FORMAT');
  }
  const comparable = comparablePath(decoded);
  if (hasDotSegment(comparable) || asciiLower(comparable).startsWith(WIKI_FILE_PATH_PREFIX)) {
    return rejected('INVALID_VALUE');
  }
  return ACCEPTED;
}

function relativePath(value: string): UrlCheck {
  const pathEnd = indexOfAny(value, 0, '?#');
  const decoded = percentDecodeOnce(pathEnd < 0 ? value : value.substring(0, pathEnd));
  if (decoded === null) {
    return rejected('INVALID_FORMAT');
  }
  const comparable = comparablePath(decoded);
  if (hasDotSegment(comparable)) {
    return rejected('INVALID_VALUE');
  }
  if (!asciiLower(comparable).startsWith(WIKI_FILE_PATH_PREFIX)) {
    return ACCEPTED;
  }
  const path = WIKI_FILE_PATH.exec(value);
  return path ? { ok: true, fileId: path[1] ?? null } : rejected('INVALID_VALUE');
}

/**
 * The decoded path as the prefix check sees it (`WikiLinkPolicy.comparablePath`): a `\` is a separator, repeated `/`
 * collapse into one and `;` parameters are dropped up to the next `/`.
 */
export function comparablePath(decodedPath: string): string {
  let comparable = '';
  let inParameters = false;
  for (const raw of decodedPath) {
    const c = raw === '\\' ? '/' : raw;
    if (c === '/') {
      inParameters = false;
      if (comparable === '' || !comparable.endsWith('/')) {
        comparable += '/';
      }
    } else if (c === ';') {
      inParameters = true;
    } else if (!inParameters) {
      comparable += c;
    }
  }
  return comparable;
}

function hasDotSegment(decodedPath: string): boolean {
  return decodedPath.split('/').some((segment) => segment === '.' || segment === '..');
}

/** One percent-decode, byte by byte as the server does (each `%XX` becomes the code unit XX); null when malformed. */
export function percentDecodeOnce(path: string): string | null {
  let decoded = '';
  for (let i = 0; i < path.length; i++) {
    const c = path.charAt(i);
    if (c !== '%') {
      decoded += c;
      continue;
    }
    if (i + 2 >= path.length) {
      return null;
    }
    const high = asciiHex(path.charAt(i + 1));
    const low = asciiHex(path.charAt(i + 2));
    if (high < 0 || low < 0) {
      return null;
    }
    decoded += String.fromCharCode(high * 16 + low);
    i += 2;
  }
  return decoded;
}

function asciiHex(c: string): number {
  if (c >= '0' && c <= '9') {
    return c.charCodeAt(0) - 48;
  }
  if (c >= 'a' && c <= 'f') {
    return c.charCodeAt(0) - 87;
  }
  if (c >= 'A' && c <= 'F') {
    return c.charCodeAt(0) - 55;
  }
  return -1;
}

function indexOfAny(value: string, from: number, chars: string): number {
  for (let i = from; i < value.length; i++) {
    if (chars.includes(value.charAt(i))) {
      return i;
    }
  }
  return -1;
}

function asciiLower(value: string): string {
  return value.replace(/[A-Z]/g, (c) => String.fromCharCode(c.charCodeAt(0) + 32));
}
