import { hasUnpairedSurrogate, isAllowedHref, isAllowedImageSrc } from '../url-policy';

/**
 * The client normalisation of ADR-013 §3.5: when the editor schema reads HTML (paste, W11) or Markdown (W13), every
 * attribute is brought into the server's range, because the server refuses out-of-range values and does not repair
 * them (D-124, AC-363). These are the pure value rules; `wiki-schema.ts` wires them into the parse rules, and
 * {@link nodeAttributes}/{@link markAttributes} apply the same rules to nodes and marks that were built without a
 * parse rule (a pasted slice's `data-pm-slice` context — W11 review R3).
 */

/** `image` `alt` and `title`: at most this many code points (R16). */
export const MAX_IMAGE_TEXT_CODE_POINTS = 500;
export const MAX_COLSPAN = 50;
export const MAX_ROWSPAN = 500;
export const MAX_LIST_START = 2_147_483_647;
export const MAX_HEADING_LEVEL = 6;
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

/** `image` `alt`/`title`: a string (never the number or boolean TipTap's default parse makes), ≤ 500; else null. */
export function imageText(value: unknown): string | null {
  return typeof value === 'string' ? cutCodePoints(value, MAX_IMAGE_TEXT_CODE_POINTS) : null;
}

/** `codeBlock` `language`: lower case, and null unless it is `[a-z0-9+#-]{1,32}` (`language-JSON` → `json`). */
export function codeLanguage(value: unknown): string | null {
  if (typeof value !== 'string' || value === '') {
    return null;
  }
  const lower = value.toLowerCase();
  return CODE_LANGUAGE.test(lower) ? lower : null;
}

/** A `colspan`/`rowspan` (an HTML attribute or a number): an integer in 1..max (missing or unreadable is 1). */
export function cellSpan(value: unknown, max: number): number {
  const parsed =
    typeof value === 'string' ? Number.parseInt(value, 10) : typeof value === 'number' ? Math.trunc(value) : Number.NaN;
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

/** `heading` `level`: an integer in 1..6 (the parse reads it from `h1`…`h6`; a built node may hold any value). */
export function headingLevel(value: unknown): number {
  if (typeof value !== 'number' || !Number.isFinite(value)) {
    return 1;
  }
  return Math.min(Math.max(Math.trunc(value), 1), MAX_HEADING_LEVEL);
}

/** The attributes of one node or mark, as ProseMirror holds them. */
export type Attributes = Readonly<Record<string, unknown>>;

function stringOrNull(value: unknown): string | null {
  return typeof value === 'string' ? value : null;
}

/**
 * A node's attributes brought into the §3.5 ranges with the same value rules as the schema's parse rules — for a node
 * that was built without them (ProseMirror creates a pasted slice's `data-pm-slice` context nodes straight from the
 * clipboard's JSON). The keys stay the node's own; null when §3.7 refuses the node (an image whose `src` is not a wiki
 * file preview — the parse drops that image too).
 */
export function nodeAttributes(type: string, attrs: Attributes): Attributes | null {
  switch (type) {
    case 'heading':
      return { ...attrs, level: headingLevel(attrs['level']) };
    case 'orderedList':
      return { ...attrs, start: listStart(attrs['start']), type: listType(attrs['type']) };
    case 'codeBlock':
      return { ...attrs, language: codeLanguage(attrs['language']) };
    case 'tableCell':
    case 'tableHeader':
      return {
        ...attrs,
        colspan: cellSpan(attrs['colspan'], MAX_COLSPAN),
        rowspan: cellSpan(attrs['rowspan'], MAX_ROWSPAN),
        colwidth: null,
      };
    case 'image':
      return isAllowedImageSrc(stringOrNull(attrs['src']))
        ? { ...attrs, alt: imageText(attrs['alt']), title: imageText(attrs['title']), width: null, height: null }
        : null;
    default:
      return attrs;
  }
}

/**
 * A mark's attributes in the §3.5 ranges: a link's `target`/`rel`/`class` are the fixed values (the link extension
 * never reads them either), and null when §3.7 refuses its `href` — the mark goes, its text stays.
 */
export function markAttributes(type: string, attrs: Attributes): Attributes | null {
  if (type !== 'link') {
    return attrs;
  }
  return isAllowedHref(stringOrNull(attrs['href'])) ? { ...attrs, target: LINK_TARGET, rel: LINK_REL, class: null } : null;
}
