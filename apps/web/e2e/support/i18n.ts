/**
 * The app's own ko/en catalogues (`src/i18n/<language>/*.json`) for accessible names and expected texts, so one test
 * runs in both languages and a missing translation fails the test (testing-strategy §3.4 "i18n.ts").
 *
 * The JSON is read from disk because Playwright loads test files as native ES modules, where a JSON import needs an
 * import attribute the app's Vite-built sources do not use. Only the key *types* come from `src/i18n/resources.ts`.
 */
import { readdirSync, readFileSync } from 'node:fs';

import type { resources } from '../../src/i18n/resources';
import { LIMITS } from '../../src/lib/limits';

export type Language = keyof typeof resources;

type Catalog = (typeof resources)['ko'];
type Namespace = keyof Catalog;
type Leaf<T> = {
  [K in keyof T & string]: T[K] extends string ? K : `${K}.${Leaf<T[K]>}`;
}[keyof T & string];
type PluralCategory = 'zero' | 'one' | 'two' | 'few' | 'many' | 'other';
/** Plural keys are written without their suffix (`memberCount_other` → `memberCount`), as in i18next. */
type WithoutPluralSuffix<K extends string> = K extends `${infer Base}_${PluralCategory}` ? Base : K;

/** `namespace:dotted.key` of a Korean (source) message, checked by tsc. */
export type MessageKey = { [N in Namespace]: `${N}:${WithoutPluralSuffix<Leaf<Catalog[N]>>}` }[Namespace];

export type MessageValues = Record<string, string | number>;

const I18N_DIR = new URL('../../src/i18n/', import.meta.url);
const INTL_LOCALE: Record<Language, string> = { ko: 'ko-KR', en: 'en-US' };

const catalogs = new Map<Language, Record<string, unknown>>();

function catalog(language: Language): Record<string, unknown> {
  let loaded = catalogs.get(language);
  if (!loaded) {
    const directory = new URL(`${language}/`, I18N_DIR);
    loaded = Object.fromEntries(
      readdirSync(directory)
        .filter((file) => file.endsWith('.json'))
        .map((file) => [
          file.slice(0, -'.json'.length),
          JSON.parse(readFileSync(new URL(file, directory), 'utf8')) as unknown,
        ]),
    );
    catalogs.set(language, loaded);
  }
  return loaded;
}

function lookup(node: unknown, path: readonly string[]): unknown {
  let current = node;
  for (const segment of path) {
    if (typeof current !== 'object' || current === null) {
      return undefined;
    }
    current = (current as Record<string, unknown>)[segment];
  }
  return current;
}

/**
 * The message for `key` in `language`, with `{{placeholders}}` filled from `values` and the contract limits (like the
 * app's `useTranslateMessage`). A number `count` picks the plural form. Throws when the message is missing.
 */
export function translate(language: Language, key: MessageKey, values: MessageValues = {}): string {
  const [namespace = '', dotted = ''] = key.split(':');
  const path = dotted.split('.');
  const root = catalog(language)[namespace];
  let message = lookup(root, path);
  if (message === undefined && typeof values['count'] === 'number') {
    const category = new Intl.PluralRules(INTL_LOCALE[language]).select(values['count']);
    const last = path.at(-1) ?? '';
    const parent = path.slice(0, -1);
    message = lookup(root, [...parent, `${last}_${category}`]) ?? lookup(root, [...parent, `${last}_other`]);
  }
  if (typeof message !== 'string') {
    throw new Error(`No ${language} message for "${key}" in src/i18n/${language}.`);
  }
  const all: MessageValues = { ...LIMITS, ...values };
  return message.replace(/\{\{\s*(\w+)\s*\}\}/g, (placeholder, name: string) => {
    const value = all[name];
    if (value === undefined) {
      throw new Error(`No value for ${placeholder} in "${key}".`);
    }
    return String(value);
  });
}

export function intlLocale(language: Language): string {
  return INTL_LOCALE[language];
}

/** The test's UI language from the project's browser locale (`ko-KR` → `ko`). */
export function languageOf(locale: string | undefined): Language {
  return locale?.startsWith('en') ? 'en' : 'ko';
}
