/// <reference types="node" />
import { runInNewContext } from 'node:vm';

import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { colorSchemeManager } from '@/app/providers/color-scheme';
import {
  COLOR_SCHEME_STORAGE_KEY,
  type ColorSchemeChoice,
  DEFAULT_COLOR_SCHEME,
} from '@/app/providers/color-scheme-config';

import indexHtml from '../../index.html?raw';

/**
 * D-121, AC5: index.html sets the stored colour scheme on `<html>` before the first paint, with a classic inline script
 * that runs before the app's module. It repeats the storage key and the default by hand, so this test reads the real
 * file and runs its script against jsdom's document and storage: a key or default that drifts from
 * src/app/providers/color-scheme-config.ts fails here.
 */

/** The `<head>` of index.html and the inline classic scripts in it (no `src`, no `type`). */
const head = /<head>([\s\S]*?)<\/head>/.exec(indexHtml)?.[1] ?? '';
const inlineScripts = [...head.matchAll(/<script>([\s\S]*?)<\/script>/g)].map((match) => match[1] ?? '');
const script = inlineScripts[0] ?? '';

const ATTRIBUTE = 'data-mantine-color-scheme';

/** Runs the inline script with `prefers-color-scheme: dark` answering `osDark`, and returns what it set on `<html>`. */
function runScript({ osDark = false, storage = window.localStorage }: { osDark?: boolean; storage?: Storage } = {}) {
  const queries: string[] = [];
  const matchMedia = (query: string) => {
    queries.push(query);
    return { matches: query === '(prefers-color-scheme: dark)' && osDark };
  };
  runInNewContext(script, { window: { localStorage: storage, matchMedia }, document });
  return { scheme: document.documentElement.getAttribute(ATTRIBUTE), queries };
}

describe('index.html colour-scheme script (no flash, D-121)', () => {
  beforeEach(() => {
    document.documentElement.removeAttribute(ATTRIBUTE);
  });

  afterEach(() => {
    document.documentElement.removeAttribute(ATTRIBUTE);
  });

  it('is one classic inline script in <head>, before the module entry, and the page allows both schemes', () => {
    expect(inlineScripts).toHaveLength(1);
    expect(indexHtml.indexOf(script)).toBeLessThan(indexHtml.indexOf('<script type="module"'));
    expect(head).toContain('<meta name="color-scheme" content="dark light" />');
  });

  it('uses the storage key and the default of color-scheme-config.ts', () => {
    expect(script).toContain(`window.localStorage.getItem('${COLOR_SCHEME_STORAGE_KEY}')`);
    expect(script).toContain(`: '${DEFAULT_COLOR_SCHEME}'`);
    expect(DEFAULT_COLOR_SCHEME).toBe('dark');
  });

  it('sets the default (dark) when nothing is stored, and for a value that is no scheme', () => {
    expect(runScript().scheme).toBe(DEFAULT_COLOR_SCHEME);

    window.localStorage.setItem(COLOR_SCHEME_STORAGE_KEY, 'sepia');
    expect(runScript({ osDark: false }).scheme).toBe(DEFAULT_COLOR_SCHEME);
  });

  it.each<ColorSchemeChoice>(['light', 'dark'])('sets a stored %s whatever the OS prefers', (stored) => {
    window.localStorage.setItem(COLOR_SCHEME_STORAGE_KEY, stored);

    expect(runScript({ osDark: stored === 'light' })).toEqual({ scheme: stored, queries: [] });
  });

  it.each([
    { osDark: true, expected: 'dark' },
    { osDark: false, expected: 'light' },
  ])('resolves a stored "auto" through prefers-color-scheme (OS dark: $osDark → $expected)', ({ osDark, expected }) => {
    window.localStorage.setItem(COLOR_SCHEME_STORAGE_KEY, 'auto');

    expect(runScript({ osDark })).toEqual({ scheme: expected, queries: ['(prefers-color-scheme: dark)'] });
  });

  it('ignores the value under another key (only the app key counts)', () => {
    window.localStorage.setItem('mantine-color-scheme-value', 'light');

    expect(runScript().scheme).toBe(DEFAULT_COLOR_SCHEME);
  });

  it('leaves the page to the app when the browser blocks storage (no exception)', () => {
    const blocked = {
      getItem: () => {
        throw new DOMException('Storage is disabled', 'SecurityError');
      },
    } as unknown as Storage;

    expect(() => runScript({ storage: blocked })).not.toThrow();
    expect(document.documentElement).not.toHaveAttribute(ATTRIBUTE);
  });

  it('reads the same key as the Mantine colour-scheme manager the app uses', () => {
    window.localStorage.setItem(COLOR_SCHEME_STORAGE_KEY, 'auto');
    expect(colorSchemeManager.get(DEFAULT_COLOR_SCHEME)).toBe('auto');

    colorSchemeManager.set('light');
    expect(window.localStorage.getItem(COLOR_SCHEME_STORAGE_KEY)).toBe('light');
    expect(runScript({ osDark: true }).scheme).toBe('light');
  });
});
