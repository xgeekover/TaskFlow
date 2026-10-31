import {
  type ConvertCSSVariablesInput,
  type CssVariable,
  DEFAULT_THEME,
  deepMerge,
  defaultCssVariablesResolver,
  mergeMantineTheme,
} from '@mantine/core';
import { render } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { AppProviders } from '@/app/providers/AppProviders';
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

/** A light-scheme variable followed through its `var(--…)` references down to a colour. */
function lightColor(name: CssVariable, path: readonly CssVariable[] = []): string {
  if (path.includes(name)) {
    throw new Error(`circular variables: ${[...path, name].join(' → ')}`);
  }
  // `:root[data-mantine-color-scheme='light']` overrides the scheme-independent `:root` block.
  const value = merged.light[name] ?? merged.variables[name];
  if (value === undefined) {
    throw new Error(`${[...path, name].join(' → ')} is not defined in the light scheme`);
  }
  const reference = /^var\((--[\w-]+)\)$/.exec(value.trim())?.[1] as CssVariable | undefined;
  return reference ? lightColor(reference, [...path, name]) : value;
}

interface TextOnBackground {
  /** Where the app shows this text. */
  usage: string;
  text: CssVariable;
  background: CssVariable;
}

const BODY = '--mantine-color-body';

/** Light-scheme text the app shows on Mantine's token backgrounds (Mantine 9 component CSS, NFR-085). */
const PAIRS: TextOnBackground[] = [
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
});

describe('light-scheme colour tokens', () => {
  // axe passes a ratio only when it is strictly above the threshold (`contrast > expected`).
  it.each(PAIRS)('$usage: $text on $background is above 4.5:1', ({ text, background }) => {
    expect(contrastRatio(lightColor(text), lightColor(background))).toBeGreaterThan(AA_NORMAL_TEXT);
  });

  it('still darkens the primary light background under the pointer', () => {
    const rest = lightColor('--mantine-primary-color-light');
    const hover = lightColor('--mantine-primary-color-light-hover');

    expect(relativeLuminance(hover)).toBeLessThan(relativeLuminance(rest));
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
 * The light-scheme values of Mantine's static stylesheet (`@mantine/core/styles.css`, not loaded in jsdom): the
 * defaults of DEFAULT_THEME. MantineProvider injects only the values that differ from these.
 */
const STATIC_LIGHT = defaultCssVariablesResolver(DEFAULT_THEME).light;

describe('AppProviders', () => {
  it('renders the light scheme and gives every light-scheme override effect on the page', () => {
    render(
      <AppProviders env="test">
        <p>content</p>
      </AppProviders>,
    );

    const injected = declarationsFor(
      [...document.querySelectorAll('style[data-mantine-styles]')].map((style) => style.textContent).join('\n'),
      ':root[data-mantine-color-scheme="light"]',
    );
    const overrides = cssVariablesResolver(resolvedTheme).light;
    // An injected value wins over the static stylesheet (same selector, later in the document).
    const onPage = Object.fromEntries(
      Object.keys(overrides).map((name) => [name, injected[name] ?? STATIC_LIGHT[name as CssVariable]]),
    );

    expect(document.documentElement).toHaveAttribute('data-mantine-color-scheme', 'light');
    expect(Object.keys(overrides)).not.toHaveLength(0);
    expect(onPage).toEqual(overrides);
  });
});
