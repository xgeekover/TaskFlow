/// <reference types="node" />
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

import {
  type ConvertCSSVariablesInput,
  type CssVariable,
  DEFAULT_THEME,
  deepMerge,
  defaultCssVariablesResolver,
  mergeMantineTheme,
} from '@mantine/core';
import { render } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import { AppProviders } from '@/app/providers/AppProviders';
import { COLOR_SCHEME_STORAGE_KEY } from '@/app/providers/color-scheme-config';
import { cssVariablesResolver, theme } from '@/app/providers/theme';

import { AA_NORMAL_TEXT, axeReportedRatio, contrastRatio, relativeLuminance } from '../support/contrast';

/** The theme as MantineProvider resolves it. */
const resolvedTheme = mergeMantineTheme(DEFAULT_THEME, theme);

/**
 * The variables the page ends up with: Mantine's defaults for this theme with the app's resolver merged over them —
 * the merge MantineProvider itself performs (`getMergedVariables`). Checking the merged result, not only the
 * overrides, keeps each pair meaningful when a Mantine upgrade moves a default the app does not override.
 */
const merged: ConvertCSSVariablesInput = deepMerge(
  defaultCssVariablesResolver(resolvedTheme),
  cssVariablesResolver(resolvedTheme),
);

type Scheme = 'light' | 'dark';
const SCHEMES: readonly Scheme[] = ['light', 'dark'];

/**
 * Mantine writes the colours it computes (`darken()` — the dark `light` variants) as `rgba(r, g, b, 1)`. Fully opaque,
 * that is exactly a hex colour; anything with another alpha stays as it is and the oracle refuses it.
 */
function opaqueHex(value: string): string {
  const rgba = /^rgba\((\d{1,3}), (\d{1,3}), (\d{1,3}), 1\)$/.exec(value.trim());
  if (!rgba) {
    return value;
  }
  return `#${rgba
    .slice(1, 4)
    .map((channel) => Number(channel).toString(16).padStart(2, '0'))
    .join('')}`;
}

/** A variable of `scheme` followed through its `var(--…)` references down to a colour. */
function schemeColor(scheme: Scheme, name: CssVariable, path: readonly CssVariable[] = []): string {
  if (path.includes(name)) {
    throw new Error(`circular variables: ${[...path, name].join(' → ')}`);
  }
  // `:root[data-mantine-color-scheme='<scheme>']` overrides the scheme-independent `:root` block.
  const value = merged[scheme][name] ?? merged.variables[name];
  if (value === undefined) {
    throw new Error(`${[...path, name].join(' → ')} is not defined in the ${scheme} scheme`);
  }
  const reference = /^var\((--[\w-]+)\)$/.exec(value.trim())?.[1] as CssVariable | undefined;
  return reference ? schemeColor(scheme, reference, [...path, name]) : opaqueHex(value);
}

interface ColourPair {
  /** Where the app shows this pair. */
  usage: string;
  text: CssVariable;
  background: CssVariable;
}

const BODY: CssVariable = '--mantine-color-body';
/** Inputs, default buttons and badges, cards, menus and popovers in dark (dark.6); white in light. */
const DEFAULT_BG: CssVariable = '--mantine-color-default';
/** A default control or a menu item under the pointer (dark.5; gray.0 in light). */
const DEFAULT_HOVER: CssVariable = '--mantine-color-default-hover';

/** Text the app shows on Mantine's token backgrounds (Mantine 9 component CSS, NFR-085), in both schemes. */
const PAIRS: ColourPair[] = [
  { usage: 'body text', text: '--mantine-color-text', background: BODY },
  { usage: 'dimmed text (descriptions, menu labels)', text: '--mantine-color-dimmed', background: BODY },
  { usage: 'field placeholder', text: '--mantine-color-placeholder', background: BODY },
  { usage: 'invalid field: text, asterisk, message', text: '--mantine-color-error', background: BODY },
  { usage: 'field success message', text: '--mantine-color-success', background: BODY },
  { usage: 'link', text: '--mantine-color-anchor', background: BODY },
  {
    usage: 'current nav item, light button: rest',
    text: '--mantine-primary-color-light-color',
    background: '--mantine-primary-color-light',
  },
  {
    usage: 'current nav item, light button: hover',
    text: '--mantine-primary-color-light-color',
    background: '--mantine-primary-color-light-hover',
  },
  {
    usage: 'filled primary button, badge: rest',
    text: '--mantine-color-white',
    background: '--mantine-primary-color-filled',
  },
  {
    usage: 'filled primary button: hover',
    text: '--mantine-color-white',
    background: '--mantine-primary-color-filled-hover',
  },
];

/**
 * The same text on the backgrounds of inputs, cards, default badges, menus and popovers (dark.6 in dark — the dark
 * scheme's lighter surfaces are where Mantine's dark defaults failed, D-121) and of a hovered default control.
 */
const SURFACE_PAIRS: ColourPair[] = [DEFAULT_BG, DEFAULT_HOVER].flatMap((background): ColourPair[] => [
  { usage: `input, card, menu text on ${background}`, text: '--mantine-color-text', background },
  { usage: `default button, badge text on ${background}`, text: '--mantine-color-default-color', background },
  { usage: `dimmed text on ${background}`, text: '--mantine-color-dimmed', background },
  { usage: `placeholder on ${background}`, text: '--mantine-color-placeholder', background },
  { usage: `invalid field text on ${background}`, text: '--mantine-color-error', background },
  { usage: `link in a card on ${background}`, text: '--mantine-color-anchor', background },
]);

/** Text on the app's own tokens (`--tf-*`, theme.ts `appTokens`) and on the fixed shades kept in both schemes. */
const TOKEN_PAIRS: ColourPair[] = [
  // D-122: the app name above the sign-in card is body text (the link no longer takes the anchor colour), and the
  // tagline under it is dimmed text; no link sits directly on this background any more.
  { usage: 'app name on the sign-in page background', text: '--mantine-color-text', background: '--tf-auth-bg' },
  { usage: 'tagline on the sign-in page background', text: '--mantine-color-dimmed', background: '--tf-auth-bg' },
  { usage: 'deleted comment', text: '--mantine-color-text', background: '--tf-surface-muted' },
  {
    usage: 'link inside a gray light alert (workspace members)',
    text: '--tf-alert-link',
    background: '--mantine-color-gray-light',
  },
  { usage: 'outline danger button (delete project)', text: '--tf-danger-outline', background: BODY },
  { usage: 'gantt month label', text: '--tf-gantt-month-text', background: BODY },
  { usage: 'gantt day / week tick', text: '--tf-gantt-tick-text', background: BODY },
  { usage: 'gantt status text', text: '--tf-gantt-status-text', background: BODY },
  { usage: 'gantt status text, active row', text: '--tf-gantt-status-text', background: '--tf-gantt-active-row' },
  { usage: 'gantt task title, active row', text: '--mantine-color-text', background: '--tf-gantt-active-row' },
  { usage: 'gantt milestone label', text: '--tf-gantt-milestone-text', background: '--tf-gantt-milestone-bg' },
  { usage: 'gantt conflict label', text: '--tf-gantt-warning-text', background: '--tf-gantt-warning-bg' },
  { usage: 'gantt today label (fixed)', text: '--mantine-color-white', background: '--mantine-color-red-9' },
  { usage: 'gantt bar: not started (fixed)', text: '--mantine-color-white', background: '--mantine-color-gray-7' },
  { usage: 'gantt bar: in progress (fixed)', text: '--mantine-color-white', background: '--mantine-color-blue-9' },
  { usage: 'gantt bar: done (fixed)', text: '--mantine-color-white', background: '--mantine-color-teal-9' },
  { usage: 'gantt bar: cancelled (fixed)', text: '--mantine-color-white', background: '--mantine-color-red-9' },
  { usage: 'notification badge, danger dialog button (fixed red.9)', text: '--mantine-color-white', background: '--mantine-color-red-9' },
  // WBS-13 F-b: a table row under the pointer (`highlightOnHover` — the list tree's title links, global.css).
  { usage: 'link in a table row under the pointer', text: '--mantine-color-anchor', background: '--tf-table-hover' },
  { usage: 'text in a table row under the pointer', text: '--mantine-color-text', background: '--tf-table-hover' },
  { usage: 'dimmed text in a table row under the pointer', text: '--mantine-color-dimmed', background: '--tf-table-hover' },
];

/** WCAG 1.4.11 non-text contrast: focus indicators and the parts of graphics that carry meaning. */
const AA_NON_TEXT = 3;

/** Non-text marks against what lies next to them, in both schemes (D-121). */
const NON_TEXT_PAIRS: { usage: string; mark: CssVariable; background: CssVariable }[] = [
  ...[BODY, DEFAULT_BG, DEFAULT_HOVER].map((background) => ({
    usage: `focus ring on ${background}`,
    mark: '--tf-focus-ring' as const,
    background,
  })),
  { usage: 'focus ring of a page title, the skip link, a gantt bar', mark: '--tf-focus-ring', background: BODY },
  { usage: 'overdue icon on a default badge', mark: '--tf-mark-danger', background: DEFAULT_BG },
  { usage: 'overdue icon on a dashboard tile', mark: '--tf-mark-danger', background: BODY },
  { usage: 'gantt today line', mark: '--tf-mark-danger', background: BODY },
  { usage: 'due-soon / conflict icon on a default badge', mark: '--tf-mark-warning', background: DEFAULT_BG },
  { usage: 'due-soon icon on a dashboard tile, gantt alert', mark: '--tf-mark-warning', background: BODY },
  { usage: 'gantt conflict label border and icon', mark: '--tf-mark-warning', background: '--tf-gantt-warning-bg' },
  { usage: 'milestone icon in a card or the side panel', mark: '--tf-mark-milestone', background: DEFAULT_BG },
  { usage: 'gantt milestone line', mark: '--tf-mark-milestone', background: BODY },
  { usage: 'gantt dependency arrow (fixed gray.6)', mark: '--mantine-color-gray-6', background: BODY },
  { usage: 'gantt conflict arrow (fixed orange.8)', mark: '--mantine-color-orange-8', background: BODY },
  { usage: 'brand bar of the TaskFlow mark in the header (D-122)', mark: '--tf-brand', background: BODY },
  { usage: 'brand bar of the TaskFlow mark on the sign-in pages (D-122)', mark: '--tf-brand', background: '--tf-auth-bg' },
];

describe('contrast oracle', () => {
  it('agrees with the WCAG definition and with the ratios axe measured in the P3-T04 failures', () => {
    expect(contrastRatio('#000', '#fff')).toBeCloseTo(21, 10);
    expect(contrastRatio('#c92a2a', '#c92a2a')).toBe(1);
    expect(contrastRatio('#ffffff', '#767676')).toBe(contrastRatio('#767676', '#ffffff'));
    expect(axeReportedRatio('#767676', '#ffffff')).toBe(4.54);
    // Invalid field (add project member dialog) and current NavLink under the pointer, as axe reported them.
    expect(axeReportedRatio('#fa5252', '#ffffff')).toBe(3.28);
    expect(axeReportedRatio('#364fc7', '#bac8ff')).toBe(4.12);
  });

  it("reads Mantine's opaque computed colours exactly and refuses translucent ones", () => {
    expect(opaqueHex('rgba(27, 40, 100, 1)')).toBe('#1b2864');
    expect(opaqueHex('rgba(0, 0, 0, 0.07)')).toBe('rgba(0, 0, 0, 0.07)');
    expect(() => contrastRatio(opaqueHex('rgba(0, 0, 0, 0.07)'), '#ffffff')).toThrow(/not an opaque hex colour/);
  });

  it('resolves the scheme blocks as the page does: the dark body is dark.7 and the dark primary is shade 7', () => {
    expect(schemeColor('light', BODY)).toBe(DEFAULT_THEME.white);
    expect(schemeColor('dark', BODY)).toBe('#242424');
    expect(schemeColor('dark', DEFAULT_BG)).toBe('#2e2e2e');
    expect(schemeColor('dark', DEFAULT_HOVER)).toBe('#3b3b3b');
    expect(schemeColor('light', '--mantine-primary-color-filled')).toBe('#4263eb');
    expect(schemeColor('dark', '--mantine-primary-color-filled')).toBe('#4263eb');
  });

  it('resolves the brand colour of the mark (D-122): indigo.7 in light, indigo.4 in dark', () => {
    expect(schemeColor('light', '--tf-brand')).toBe('#4263eb');
    expect(schemeColor('light', '--tf-brand')).toBe(DEFAULT_THEME.colors.indigo[7]);
    expect(schemeColor('dark', '--tf-brand')).toBe('#748ffc');
    expect(schemeColor('dark', '--tf-brand')).toBe(DEFAULT_THEME.colors.indigo[4]);
  });
});

describe.each(SCHEMES)('%s-scheme colour tokens', (scheme) => {
  // axe passes a ratio only when it is strictly above the threshold (`contrast > expected`).
  it.each([...PAIRS, ...SURFACE_PAIRS, ...TOKEN_PAIRS])(
    '$usage: $text on $background is above 4.5:1',
    ({ text, background }) => {
      expect(contrastRatio(schemeColor(scheme, text), schemeColor(scheme, background))).toBeGreaterThan(AA_NORMAL_TEXT);
    },
  );

  it.each(NON_TEXT_PAIRS)('$usage: $mark on $background is at least 3:1', ({ mark, background }) => {
    expect(contrastRatio(schemeColor(scheme, mark), schemeColor(scheme, background))).toBeGreaterThanOrEqual(
      AA_NON_TEXT,
    );
  });
});

describe('light-scheme colour tokens', () => {
  it('still darkens the primary light background under the pointer', () => {
    const rest = schemeColor('light', '--mantine-primary-color-light');
    const hover = schemeColor('light', '--mantine-primary-color-light-hover');

    expect(relativeLuminance(hover)).toBeLessThan(relativeLuminance(rest));
  });

  it('keeps every app token at the shade the app used before the dark scheme (D-121)', () => {
    const app = Object.fromEntries(
      Object.entries(cssVariablesResolver(resolvedTheme).light).filter(([name]) => name.startsWith('--tf-')),
    );
    expect(app).toEqual({
      '--tf-focus-ring': 'var(--mantine-primary-color-filled)',
      '--tf-mark-danger': 'var(--mantine-color-red-9)',
      '--tf-mark-warning': 'var(--mantine-color-orange-9)',
      '--tf-mark-milestone': 'var(--mantine-color-violet-7)',
      '--tf-surface-muted': 'var(--mantine-color-gray-0)',
      '--tf-border-subtle': 'var(--mantine-color-gray-3)',
      '--tf-auth-bg': 'var(--mantine-color-gray-0)',
      '--tf-alert-link': 'var(--mantine-color-indigo-8)',
      '--tf-danger-outline': 'var(--mantine-color-red-9)',
      '--tf-gantt-line': 'rgba(0, 0, 0, 0.07)',
      '--tf-gantt-weekend': 'rgba(0, 0, 0, 0.035)',
      '--tf-gantt-row-border': 'var(--mantine-color-gray-2)',
      '--tf-gantt-month-border': 'var(--mantine-color-gray-5)',
      '--tf-gantt-month-text': 'var(--mantine-color-gray-9)',
      '--tf-gantt-tick-text': 'var(--mantine-color-gray-7)',
      '--tf-gantt-status-text': 'var(--mantine-color-gray-8)',
      '--tf-gantt-active-row': 'var(--mantine-color-indigo-0)',
      '--tf-gantt-milestone-bg': 'var(--mantine-color-violet-0)',
      '--tf-gantt-milestone-text': 'var(--mantine-color-violet-9)',
      '--tf-gantt-warning-bg': 'var(--mantine-color-white)',
      '--tf-gantt-warning-text': 'var(--mantine-color-gray-9)',
      '--tf-gantt-bar-edge': 'transparent',
      // New with the brand mark (D-122), not a shade from before the dark scheme: the primary filled colour.
      '--tf-brand': 'var(--mantine-primary-color-filled)',
      // New with WBS-13 F-b: a hovered table row was Mantine's gray.1 (see below), now the hovered control's gray.0.
      '--tf-table-hover': 'var(--mantine-color-gray-0)',
    });
    // The light focus ring is exactly the ring Mantine draws, and the default border the gantt uses is gray.4.
    expect(schemeColor('light', '--tf-focus-ring')).toBe(schemeColor('light', '--mantine-primary-color-filled'));
    expect(schemeColor('light', '--mantine-color-default-border')).toBe(DEFAULT_THEME.colors.gray[4]);
  });
});

describe('table rows under the pointer (WBS-13 F-b — WCAG 1.4.3)', () => {
  // Read from disk like tests/features/tasks/TaskTreeGrid.test.tsx: Vitest leaves imported stylesheets out.
  const GLOBAL_CSS = readFileSync(
    resolve(dirname(fileURLToPath(import.meta.url)), '../../src/app/global.css'),
    'utf8',
  ).replace(/\/\*[\s\S]*?\*\//g, '');

  it("binds every table's hover colour to the app token, in both schemes", () => {
    expect(declarationsFor(GLOBAL_CSS, '[data-mantine-color-scheme] .mantine-Table-table')).toEqual({
      '--table-hover-color': 'var(--tf-table-hover)',
    });
  });

  it("replaces Mantine's light gray.1, under which the link fell to 4.47:1, and still shows the hover", () => {
    const link = schemeColor('light', '--mantine-color-anchor');
    expect(contrastRatio(link, schemeColor('light', '--mantine-color-gray-1'))).toBeLessThan(AA_NORMAL_TEXT);
    expect(contrastRatio(link, schemeColor('light', '--tf-table-hover'))).toBeGreaterThan(AA_NORMAL_TEXT);
    expect(relativeLuminance(schemeColor('light', '--tf-table-hover'))).toBeLessThan(
      relativeLuminance(schemeColor('light', BODY)),
    );
  });

  it("keeps Mantine's dark hover colour dark.5 (its link contrast already passed)", () => {
    expect(schemeColor('dark', '--tf-table-hover')).toBe(DEFAULT_THEME.colors.dark[5]);
  });
});

describe('dark-scheme colour tokens', () => {
  it('defines every app token in the dark scheme too', () => {
    const { light, dark } = cssVariablesResolver(resolvedTheme);
    const appNames = (block: Record<string, string>) => Object.keys(block).filter((name) => name.startsWith('--tf-'));

    expect(appNames(dark)).toEqual(appNames(light));
  });

  it('gives a gantt bar an edge above 3:1 against the dark body (the bar colours alone are not)', () => {
    const body = schemeColor('dark', BODY);
    expect(contrastRatio(schemeColor('dark', '--mantine-color-gray-7'), body)).toBeLessThan(AA_NON_TEXT);
    expect(contrastRatio(schemeColor('dark', '--tf-gantt-bar-edge'), body)).toBeGreaterThanOrEqual(AA_NON_TEXT);
  });
});

/** The declarations of the CSS rules whose selector list contains `selector`. */
function declarationsFor(css: string, selector: string): Record<string, string> {
  const declarations: Record<string, string> = {};
  for (const [, selectors = '', body = ''] of css.matchAll(/([^{}]+)\{([^{}]*)\}/g)) {
    if (!selectors.split(',').some((candidate) => candidate.trim() === selector)) {
      continue;
    }
    for (const declaration of body.split(';')) {
      const colon = declaration.indexOf(':');
      if (colon > 0) {
        declarations[declaration.slice(0, colon).trim()] = declaration.slice(colon + 1).trim();
      }
    }
  }
  return declarations;
}

/**
 * The values of Mantine's static stylesheet (`@mantine/core/styles.css`, not loaded in jsdom): the defaults of
 * DEFAULT_THEME. MantineProvider injects only the values that differ from these.
 */
const STATIC = defaultCssVariablesResolver(DEFAULT_THEME);

/** What each override of `scheme` is on the page: the injected value, else the static stylesheet's. */
function overridesOnPage(scheme: Scheme): {
  overrides: Record<string, string>;
  onPage: Record<string, string | undefined>;
} {
  const injected = declarationsFor(
    [...document.querySelectorAll('style[data-mantine-styles]')].map((style) => style.textContent).join('\n'),
    `:root[data-mantine-color-scheme="${scheme}"]`,
  );
  const overrides = cssVariablesResolver(resolvedTheme)[scheme];
  // An injected value wins over the static stylesheet (same selector, later in the document).
  const onPage = Object.fromEntries(
    Object.keys(overrides).map((name) => [name, injected[name] ?? STATIC[scheme][name as CssVariable]]),
  );
  return { overrides, onPage };
}

function renderProviders() {
  render(
    <AppProviders env="test">
      <p>content</p>
    </AppProviders>,
  );
}

describe('AppProviders', () => {
  it('renders the dark scheme when this browser has stored none (D-121)', () => {
    renderProviders();

    expect(document.documentElement).toHaveAttribute('data-mantine-color-scheme', 'dark');
    expect(window.localStorage.getItem(COLOR_SCHEME_STORAGE_KEY)).toBeNull();
  });

  it.each(SCHEMES)('gives every %s-scheme override effect on the page', (scheme) => {
    renderProviders();

    const { overrides, onPage } = overridesOnPage(scheme);
    expect(Object.keys(overrides)).not.toHaveLength(0);
    expect(onPage).toEqual(overrides);
  });

  it('injects the dark primary shade 7: filled controls are indigo.7, as in light', () => {
    renderProviders();

    const injected = declarationsFor(
      [...document.querySelectorAll('style[data-mantine-styles]')].map((style) => style.textContent).join('\n'),
      ':root[data-mantine-color-scheme="dark"]',
    );
    expect(injected['--mantine-color-indigo-filled']).toBe('var(--mantine-color-indigo-7)');
    expect(injected['--mantine-color-indigo-filled-hover']).toBe('var(--mantine-color-indigo-8)');
  });

  it('renders a stored light choice light', () => {
    window.localStorage.setItem(COLOR_SCHEME_STORAGE_KEY, 'light');
    renderProviders();

    expect(document.documentElement).toHaveAttribute('data-mantine-color-scheme', 'light');
  });

  it.each([
    { osDark: true, expected: 'dark' },
    { osDark: false, expected: 'light' },
  ])('renders a stored "system" choice as the OS prefers (OS dark: $osDark → $expected)', ({ osDark, expected }) => {
    const setupMatchMedia = window.matchMedia.bind(window);
    vi.spyOn(window, 'matchMedia').mockImplementation((query: string) => ({
      ...setupMatchMedia(query),
      matches: query === '(prefers-color-scheme: dark)' && osDark,
    }));
    window.localStorage.setItem(COLOR_SCHEME_STORAGE_KEY, 'auto');
    renderProviders();

    expect(document.documentElement).toHaveAttribute('data-mantine-color-scheme', expected);
  });
});
