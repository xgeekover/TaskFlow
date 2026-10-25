import { describe, expect, expectTypeOf, it } from 'vitest';

import type { components } from '@/api/generated/schema';
import { type AppLanguage, SUPPORTED_LANGUAGES } from '@/i18n/config';
import { namespaces } from '@/i18n/resources';

/** Every namespace file on disk, so a new JSON file is checked without touching this test. */
const files = import.meta.glob<Record<string, unknown>>('/src/i18n/*/*.json', {
  eager: true,
  import: 'default',
});

type Catalog = Map<string, Map<string, string>>;

function flatten(value: unknown, prefix: string, into: Map<string, string>): void {
  if (typeof value === 'string') {
    into.set(prefix, value);
    return;
  }
  if (typeof value === 'object' && value !== null && !Array.isArray(value)) {
    for (const [key, child] of Object.entries(value)) {
      flatten(child, prefix ? `${prefix}.${key}` : key, into);
    }
    return;
  }
  throw new Error(`Unsupported translation value at "${prefix}": ${JSON.stringify(value)}`);
}

function loadCatalogs(): Map<string, Catalog> {
  const catalogs = new Map<string, Catalog>();
  for (const [path, content] of Object.entries(files)) {
    const match = /\/src\/i18n\/([^/]+)\/([^/]+)\.json$/.exec(path);
    if (!match?.[1] || !match[2]) {
      throw new Error(`Unexpected translation file path: ${path}`);
    }
    const [, language, namespace] = match;
    const catalog = catalogs.get(language) ?? new Map<string, Map<string, string>>();
    const entries = new Map<string, string>();
    flatten(content, '', entries);
    catalog.set(namespace, entries);
    catalogs.set(language, catalog);
  }
  return catalogs;
}

function placeholders(text: string): string[] {
  return [...text.matchAll(/\{\{\s*([\w.]+)\s*(?:,[^}]*)?\}\}/g)].map((m) => m[1] ?? '').sort();
}

/**
 * i18next plural keys carry a CLDR category suffix, and languages need different sets: Korean has only
 * `other`, English has `one` and `other`. Keys are therefore compared by their base name, and each language is
 * checked for the categories it needs (decision-log D-045 G-03). A non-plural key must not end in these suffixes.
 */
const PLURAL_SUFFIX = /_(zero|one|two|few|many|other)$/;

function pluralBase(key: string): string {
  return key.replace(PLURAL_SUFFIX, '');
}

function baseKeys(entries: Map<string, string>): string[] {
  return [...new Set([...entries.keys()].map(pluralBase))].sort();
}

/** Placeholders of a base key, merged over its plural forms (each form may mention only some of them). */
function placeholdersByBase(entries: Map<string, string>): Map<string, string[]> {
  const merged = new Map<string, Set<string>>();
  for (const [key, text] of entries) {
    const base = pluralBase(key);
    const vars = merged.get(base) ?? new Set<string>();
    for (const name of placeholders(text)) {
      vars.add(name);
    }
    merged.set(base, vars);
  }
  return new Map([...merged].map(([base, vars]) => [base, [...vars].sort()]));
}

const catalogs = loadCatalogs();
const ko = catalogs.get('ko') ?? new Map<string, Map<string, string>>();
const en = catalogs.get('en') ?? new Map<string, Map<string, string>>();

describe('translation catalogs', () => {
  it('exist for exactly the supported languages', () => {
    expect([...catalogs.keys()].sort()).toEqual([...SUPPORTED_LANGUAGES].sort());
  });

  it('cover exactly the user locales of the API contract', () => {
    // Checked by `npm run typecheck`: adding a locale to the contract without UI support fails tsc.
    expectTypeOf<AppLanguage>().toEqualTypeOf<components['schemas']['Locale']>();
  });

  it('have the same namespaces in ko and en, all registered in resources.ts', () => {
    expect([...en.keys()].sort()).toEqual([...ko.keys()].sort());
    expect([...namespaces].sort()).toEqual([...ko.keys()].sort());
  });

  it('have identical key sets in ko and en (plural forms compared by base key)', () => {
    for (const [namespace, koEntries] of ko) {
      const koBases = baseKeys(koEntries);
      const enBases = baseKeys(en.get(namespace) ?? new Map<string, string>());
      const missingInEn = koBases.filter((key) => !enBases.includes(key));
      const missingInKo = enBases.filter((key) => !koBases.includes(key));
      expect({ namespace, missingInEn, missingInKo }).toEqual({ namespace, missingInEn: [], missingInKo: [] });
    }
  });

  it('provide every plural category each language needs', () => {
    for (const [language, catalog] of catalogs) {
      const required = new Intl.PluralRules(language).resolvedOptions().pluralCategories;
      for (const [namespace, entries] of catalog) {
        const pluralBases = new Set([...entries.keys()].filter((key) => PLURAL_SUFFIX.test(key)).map(pluralBase));
        const missing = [...pluralBases].flatMap((base) =>
          required.filter((category) => !entries.has(`${base}_${category}`)).map((category) => `${base}_${category}`),
        );
        expect({ language, namespace, missing }).toEqual({ language, namespace, missing: [] });
      }
    }
  });

  it('use the same interpolation variables for each key', () => {
    for (const [namespace, koEntries] of ko) {
      const koVars = placeholdersByBase(koEntries);
      const enVars = placeholdersByBase(en.get(namespace) ?? new Map<string, string>());
      for (const [base, vars] of koVars) {
        expect({ key: `${namespace}:${base}`, vars: enVars.get(base) ?? [] }).toEqual({ key: `${namespace}:${base}`, vars });
      }
    }
  });

  it('contain no empty translations', () => {
    for (const [language, catalog] of catalogs) {
      for (const [namespace, entries] of catalog) {
        const empty = [...entries].filter(([, text]) => text.trim() === '').map(([key]) => key);
        expect({ language, namespace, empty }).toEqual({ language, namespace, empty: [] });
      }
    }
  });
});
