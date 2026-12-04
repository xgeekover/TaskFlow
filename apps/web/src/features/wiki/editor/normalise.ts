import { hasUnpairedSurrogate } from '../url-policy';

/**
 * The client normalisation of ADR-013 §3.5: when the editor schema reads HTML (paste, W11) or Markdown (W13), every
 * attribute is brought into the server's range, because the server refuses out-of-range values and does not repair
 * them (D-124, AC-363). These are the pure value rules; `wiki-schema.ts` wires them into the parse rules.
 */

/** `image` `alt` and `title`: at most this many code points (R16). */
export const MAX_IMAGE_TEXT_CODE_POINTS = 500;
export const MAX_COLSPAN = 50;
export const MAX_ROWSPAN = 500;
export const MAX_LIST_START = 2_147_483_647;
export const LINK_REL = 'noopener noreferrer nofollow';
export const LINK_TARGET = '_blank';
export const ORDERED_LIST_TYPES: readonly string[] = ['1', 'a', 'A', 'i', 'I'];

const CODE_LANGUAGE = /^[a-z0-9+#-]{0,32}$/;

/** A lone surrogate becomes U+FFFD — the server refuses unpaired surrogates in every string (400). */
export function wellFormed(value: string): string {
  if (!hasUnpairedSurrogate(value)) {
    return value;
  }
  let out = '';
  for (let i = 0; i < value.length; i++) {
    const unit = value.charCodeAt(i);
    const next = value.charCodeAt(i + 1);
    if (unit >= 0xd800 && unit <= 0xdbff && next >= 0xdc00 && next <= 0xdfff) {
      out += value.charAt(i) + value.charAt(i + 1);
      i++;
    } else if (unit >= 0xd800 && unit <= 0xdfff) {
      out += '�';
    } else {
      out += value.charAt(i);
    }
  }
  return out;
}

/** At most `max` code points, cut on a code-point boundary — never half of a surrogate pair (R16). */
export function cutCodePoints(value: string, max: number): string {
  const clean = wellFormed(value);
  let points = 0;
  for (let i = 0; i < clean.length; i++) {
    if (points === max) {
      return clean.slice(0, i);
    }
    const unit = clean.charCodeAt(i);
    if (unit >= 0xd800 && unit <= 0xdbff) {
      i++;
    }
    points++;
  }
  return clean;
}

/** `image` `alt`/`title` from HTML: a string (never the number or boolean TipTap's default parse makes), ≤ 500. */
export function imageText(value: string | null): string | null {
  return value === null ? null : cutCodePoints(value, MAX_IMAGE_TEXT_CODE_POINTS);
}

/** `codeBlock` `language`: lower case, and null unless it is `[a-z0-9+#-]{1,32}` (`language-JSON` → `json`). */
export function codeLanguage(value: string | null | undefined): string | null {
  if (value === null || value === undefined || value === '') {
    return null;
  }
  const lower = value.toLowerCase();
  return CODE_LANGUAGE.test(lower) ? lower : null;
}

/** A `colspan`/`rowspan` from HTML: an integer in 1..max (missing or unreadable is 1). */
export function cellSpan(value: string | null, max: number): number {
  const parsed = value === null ? Number.NaN : Number.parseInt(value, 10);
  if (!Number.isFinite(parsed) || parsed < 1) {
    return 1;
  }
  return Math.min(parsed, max);
}

/** `orderedList` `start`: an integer in 0..2^31-1; a negative start is clamped to 0, an unreadable one is 1. */
export function listStart(value: unknown): number {
  if (typeof value !== 'number' || !Number.isFinite(value)) {
    return 1;
  }
  return Math.min(Math.max(Math.trunc(value), 0), MAX_LIST_START);
}

/** `orderedList` `type`: one of HTML's `1 a A i I`, otherwise null. */
export function listType(value: unknown): string | null {
  return typeof value === 'string' && ORDERED_LIST_TYPES.includes(value) ? value : null;
}
