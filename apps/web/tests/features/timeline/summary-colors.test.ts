import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

import { DEFAULT_THEME, mergeMantineTheme } from '@mantine/core';
import { describe, expect, it } from 'vitest';

import { theme } from '@/app/providers/theme';

import { AA_NORMAL_TEXT, contrastRatio } from '../../support/contrast';

/** SC 1.4.11 minimum for the parts of a graphic needed to understand it (the bracket, the progress strip). */
const AA_NON_TEXT = 3;

// Read from disk like tests/features/tasks/TaskTreeGrid.test.tsx: Vitest leaves imported stylesheets out.
const ganttCss = readFileSync(
  resolve(dirname(fileURLToPath(import.meta.url)), '../../../src/features/timeline/gantt.css'),
  'utf8',
);

const resolvedTheme = mergeMantineTheme(DEFAULT_THEME, theme);

/** The page body in each scheme (white; dark.7 — tests/app/theme.test.tsx checks the same values). */
const BODY = { light: resolvedTheme.white, dark: resolvedTheme.colors.dark[7] } as const;

type Scheme = keyof typeof BODY;

/** The declarations of the first block whose selector is exactly `selector` in gantt.css. */
function block(selector: string): string {
  const start = ganttCss.indexOf(`${selector} {`);
  if (start < 0) {
    throw new Error(`no ${selector} block in gantt.css`);
  }
  return ganttCss.slice(start, ganttCss.indexOf('}', start));
}

/** The summary bar's colours of a scheme (`--tf-gantt-summary-*`), each a Mantine palette shade resolved to hex. */
function summaryColors(scheme: Scheme): Record<'edge' | 'track' | 'fill' | 'text', string> {
  const declarations = block(scheme === 'light' ? '.tf-gantt-scroller' : "[data-mantine-color-scheme='dark'] .tf-gantt-scroller");
  const colors: Record<string, string> = {};
  for (const match of declarations.matchAll(/--tf-gantt-summary-(\w+):\s*var\(--mantine-color-(\w+)-(\d)\);/g)) {
    const [, part = '', palette = '', shade = ''] = match;
    const color = resolvedTheme.colors[palette]?.[Number(shade)];
    if (!color) {
      throw new Error(`unknown colour ${palette}-${shade}`);
    }
    colors[part] = color;
  }
  expect(Object.keys(colors).sort()).toEqual(['edge', 'fill', 'text', 'track']);
  return colors;
}

describe.each(['light', 'dark'] as const)('gantt summary bar colours in the %s scheme (NFR-235, D-121)', (scheme) => {
  it('draws the bracket at least 3:1 against the body', () => {
    expect(contrastRatio(summaryColors(scheme).edge, BODY[scheme])).toBeGreaterThanOrEqual(AA_NON_TEXT);
  });

  it('writes the "요약 · 진척 2/3" text above 4.5:1 on the track', () => {
    const { text, track } = summaryColors(scheme);
    expect(contrastRatio(text, track)).toBeGreaterThan(AA_NORMAL_TEXT);
  });

  it('shows the progress strip at least 3:1 against the track', () => {
    const { fill, track } = summaryColors(scheme);
    expect(contrastRatio(fill, track)).toBeGreaterThanOrEqual(AA_NON_TEXT);
  });
});

describe('gantt summary bar colours', () => {
  it('differ between the schemes (the dark scheme has its own values, not the light ones)', () => {
    expect(summaryColors('dark')).not.toEqual(summaryColors('light'));
    expect(BODY.dark).toBe('#242424');
  });
});
