import { z } from 'zod';

import { LIMITS } from '@/lib/limits';
import { codePointLength } from '@/lib/text';

const SPACE_CHARACTER = /^[\p{Zs}\p{Zl}\p{Zp}]$/u;

/**
 * What the server strips from both ends of a title (`Texts.isBlankCodePoint`): Java's whitespace
 * (`Character.isWhitespace` — the controls U+0009–U+000D and U+001C–U+001F included) united with the space characters
 * (`isSpaceChar`: Zs, Zl, Zp — no-break spaces too) and the BOM. JavaScript's `trim()` misses U+001C–U+001F, so the
 * title rules use this instead.
 */
function isBlank(character: string): boolean {
  const code = character.codePointAt(0) ?? 0;
  return (
    (code >= 0x09 && code <= 0x0d) || (code >= 0x1c && code <= 0x1f) || code === 0xfeff || SPACE_CHARACTER.test(character)
  );
}

/** A control character (Cc: U+0000–U+001F, U+007F–U+009F — `Character.CONTROL`). */
function isControl(character: string): boolean {
  const code = character.codePointAt(0) ?? 0;
  return code <= 0x1f || (code >= 0x7f && code <= 0x9f);
}

/** The title as the server stores it (FR-350, `WikiTitles.normalize`). */
export function stripWikiTitle(value: string): string {
  const characters = Array.from(value);
  let start = 0;
  let end = characters.length;
  while (start < end && isBlank(characters[start] ?? '')) {
    start += 1;
  }
  while (end > start && isBlank(characters[end - 1] ?? '')) {
    end -= 1;
  }
  return characters.slice(start, end).join('');
}

/**
 * `WikiPageTitle` (create and rename — FR-350, `WikiTitles.violationOf`): stripped, then 1–200 code points and no
 * control character (Cc — a tab or line break inside the title). The checks come in the server's order: blank, too
 * long, control character. Messages are keys of the `wiki` namespace.
 */
export const wikiTitleSchema = z
  .string()
  .overwrite(stripWikiTitle)
  .min(1, 'wiki:form.titleRequired')
  .refine((value) => codePointLength(value) <= LIMITS.wikiPageTitleMax, 'wiki:form.titleTooLong')
  .refine((value) => !Array.from(value).some(isControl), 'wiki:form.titleControl');

export const wikiTitleFormSchema = z.object({ title: wikiTitleSchema });

export type WikiTitleFormValues = z.infer<typeof wikiTitleFormSchema>;
