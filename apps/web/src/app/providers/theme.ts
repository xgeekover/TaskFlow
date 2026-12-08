import { type CSSVariablesResolver, createTheme } from '@mantine/core';

/**
 * Minimal design tokens. Shade 7 is the primary in both schemes: indigo.6 (#4c6ef5) reaches only ~4.3:1 against white,
 * indigo.7 (#4263eb) passes the WCAG AA 4.5:1 text contrast for links and white-on-filled buttons (4.98:1). The dark
 * scheme (D-121) uses the same shade for filled controls — Mantine's dark shade 5 left white text at 3.67:1 — so a
 * filled button or badge looks and measures the same in both.
 */
export const theme = createTheme({
  primaryColor: 'indigo',
  primaryShade: { light: 7, dark: 7 },
  defaultRadius: 'md',
  cursorType: 'pointer',
  fontFamily:
    "system-ui, -apple-system, 'Segoe UI', 'Apple SD Gothic Neo', 'Malgun Gothic', 'Noto Sans KR', Roboto, sans-serif",
  headings: {
    fontWeight: '700',
  },
});

/** A palette shade by reference, so an override follows the theme's colours. */
function shade(color: string, index: number): string {
  return `var(--mantine-color-${color}-${index})`;
}

/**
 * The app's own colour tokens (`--tf-*`) for what Mantine's semantic tokens do not cover: each fixed palette shade that
 * carries meaning or sits behind text went through one of these when the dark scheme came (D-121). The light value is
 * the shade the app used before, unchanged; the dark value is audited like the Mantine tokens below (ratios on the dark
 * body dark.7 #242424 unless noted; tests/app/theme.test.tsx recomputes every text pair):
 *
 * - `--tf-focus-ring` — every focus ring (global.css applies it to Mantine's rings, inputs' focus border, the skip
 *   link, scroll boxes, page titles and gantt bars): Mantine's primary filled colour in light; in dark indigo.3, 6.78
 *   on the body and 5.93 on inputs and cards (dark.6) — the filled indigo.7 there would be 3.11 and 2.72.
 * - `--tf-mark-danger` / `-warning` / `-milestone` — icon tints next to their text (overdue, due soon, a dependency
 *   conflict, a milestone) and the gantt's today and milestone lines, at least 3:1 (non-text): red.9 → red.5 (4.89 on
 *   a default badge, dark.6), orange.9 → orange.5 (6.07), violet.7 → violet.4 (4.03 on dark.6, 4.61 on the body).
 * - `--tf-surface-muted` — the deleted-comment box: gray.0 → dark.6 (its text 8.20). `--tf-border-subtle` — list
 *   separators: gray.3 → dark.4. `--tf-auth-bg` — behind the sign-in card: gray.0 → dark.8.
 * - `--tf-alert-link` — a link inside a gray light alert: indigo.8 → indigo.3 (8.13 on the alert's #111315).
 *   `--tf-danger-outline` — an outline danger button's text and border: red.9 → red.4 (6.70).
 * - `--tf-gantt-*` (features/timeline/gantt.css): grid lines rgba(0,0,0,…) → rgba(255,255,255,…) (decorative); row and
 *   month borders gray.2 → dark.5, gray.5 → dark.3; month text gray.9 → dark.0 (9.37); tick and status text
 *   gray.7 / gray.8 → dark.1 (7.82; 6.90 on the active row); the active row indigo.0 → the primary light colour
 *   #1b2864 (title text 8.26); the milestone label violet.0 / violet.9 → Mantine's violet light pair (#301f62 / violet.0);
 *   the conflict label white / gray.9 → dark.6 / dark.0 (8.20); a 1 px bar edge, transparent in light, dark.1 in dark,
 *   so a bar's extent stays above 3:1 against the dark body (gray.7 alone is 1.89 there; its white label 8.17).
 * - `--tf-brand` (D-122, new — no earlier shade) — the brand bar of the TaskFlow mark (components/BrandMark.tsx) in the
 *   header and on the sign-in pages, a non-text mark (at least 3:1): Mantine's primary filled colour indigo.7 #4263eb
 *   in light, 4.98 on the white header and 4.73 on the sign-in background gray.0; indigo.4 #748ffc in dark, 5.23 on
 *   the header dark.7 and 5.55 on the sign-in background dark.8 (indigo.7 would keep only ~3.1 and ~3.3 there).
 * - `--tf-table-hover` (WBS-13 F-b, new — WCAG 1.4.3) — a table row under the pointer (Mantine `highlightOnHover`,
 *   global.css binds every table's `--table-hover-color` to it): Mantine's light gray.1 #f1f3f5 left the title link
 *   indigo.7 of the list tree at 4.47; gray.0 #f8f9fa (the hovered default control) keeps it at 4.73, still darker than
 *   the white body. Dark keeps Mantine's dark.5 (the link indigo.3 4.89 there).
 */
function appTokens(primary: string): { light: Record<string, string>; dark: Record<string, string> } {
  const tokens: Record<string, [light: string, dark: string]> = {
    '--tf-focus-ring': ['var(--mantine-primary-color-filled)', shade(primary, 3)],
    '--tf-mark-danger': [shade('red', 9), shade('red', 5)],
    '--tf-mark-warning': [shade('orange', 9), shade('orange', 5)],
    '--tf-mark-milestone': [shade('violet', 7), shade('violet', 4)],
    '--tf-surface-muted': [shade('gray', 0), shade('dark', 6)],
    '--tf-border-subtle': [shade('gray', 3), shade('dark', 4)],
    '--tf-auth-bg': [shade('gray', 0), shade('dark', 8)],
    '--tf-alert-link': [shade('indigo', 8), shade('indigo', 3)],
    '--tf-danger-outline': [shade('red', 9), shade('red', 4)],
    '--tf-gantt-line': ['rgba(0, 0, 0, 0.07)', 'rgba(255, 255, 255, 0.08)'],
    '--tf-gantt-weekend': ['rgba(0, 0, 0, 0.035)', 'rgba(255, 255, 255, 0.04)'],
    '--tf-gantt-row-border': [shade('gray', 2), shade('dark', 5)],
    '--tf-gantt-month-border': [shade('gray', 5), shade('dark', 3)],
    '--tf-gantt-month-text': [shade('gray', 9), shade('dark', 0)],
    '--tf-gantt-tick-text': [shade('gray', 7), shade('dark', 1)],
    '--tf-gantt-status-text': [shade('gray', 8), shade('dark', 1)],
    '--tf-gantt-active-row': [shade('indigo', 0), 'var(--mantine-primary-color-light)'],
    '--tf-gantt-milestone-bg': [shade('violet', 0), 'var(--mantine-color-violet-light)'],
    '--tf-gantt-milestone-text': [shade('violet', 9), 'var(--mantine-color-violet-light-color)'],
    '--tf-gantt-warning-bg': ['var(--mantine-color-white)', shade('dark', 6)],
    '--tf-gantt-warning-text': [shade('gray', 9), shade('dark', 0)],
    '--tf-gantt-bar-edge': ['transparent', shade('dark', 1)],
    '--tf-brand': ['var(--mantine-primary-color-filled)', shade(primary, 4)],
    '--tf-table-hover': [shade('gray', 0), shade('dark', 5)],
  };
  const entries = Object.entries(tokens);
  return {
    light: Object.fromEntries(entries.map(([name, [light]]) => [name, light])),
    dark: Object.fromEntries(entries.map(([name, [, dark]]) => [name, dark])),
  };
}

/**
 * Colour tokens whose Mantine 9 defaults fall below the WCAG AA 4.5:1 text contrast (NFR-085), in both schemes. Each
 * replacement keeps a margin above 4.5:1 (tests/app/theme.test.tsx recomputes them from the resolved values, so a
 * Mantine upgrade that moves a default is caught there).
 *
 * Light (ratios against the white body unless noted):
 * - `dimmed` secondary text: gray.6 3.32 → gray.7 8.18 (P2-T03, D-054).
 * - `error` — the value, placeholder and message of an invalid field: red.6 3.28 → red.9 5.46 (P3-T04). red.8 would
 *   be 4.51, no margin. red.9 is also the app's danger colour (`ConfirmDialog`, `ProjectSettings`).
 * - `placeholder`: gray.5 2.07 → gray.7 8.18. axe never judges `::placeholder`, but WCAG 1.4.3 covers placeholder
 *   text too.
 * - `success` (not used yet): teal.8 3.95 → teal.9 5.00, so a first use does not start below AA.
 * - The primary `light` variant — the current main-navigation NavLink and `variant="light"` buttons: the hover
 *   background indigo.2 left the indigo.9 label at 4.13 (P3-T04). Both backgrounds move one shade lighter, so the
 *   label reaches 6.05 on indigo.0 at rest and 5.34 on indigo.1 under the pointer, and hovering still darkens.
 *
 * Dark (D-121 — dark is the default scheme, light and "system" can be chosen; ratios against the dark body dark.7
 * #242424, then the inputs', cards' and menus' dark.6 #2e2e2e, then the hover background dark.5 #3b3b3b):
 * - `dimmed`: dark.2 4.03 / 3.53 → dark.1 7.82 / 6.84 / 5.64.
 * - `placeholder`: dark.3 2.47 on dark.6 → dark.1 6.84.
 * - `error`: red.8 3.44 / 3.01 → red.4 6.70 / 5.86 (red.5 would be 4.89 on dark.6, little margin).
 * - `success`: teal.8 3.93 → teal.4 8.62 / 7.54.
 * - `anchor` (links): indigo.4 has 4.57 on dark.6 → indigo.3 6.78 / 5.93 / 4.89.
 * - Kept: text dark.0 (9.37 / 8.20), the primary light variant (indigo.0 on #1b2864 12.21) and the gray light alert.
 *
 * Plus the app tokens of {@link appTokens} in both blocks.
 */
export const cssVariablesResolver: CSSVariablesResolver = (resolvedTheme) => {
  const primary = resolvedTheme.primaryColor;
  const app = appTokens(primary);
  return {
    variables: {},
    light: {
      '--mantine-color-dimmed': shade('gray', 7),
      '--mantine-color-error': shade('red', 9),
      '--mantine-color-placeholder': shade('gray', 7),
      '--mantine-color-success': shade('teal', 9),
      [`--mantine-color-${primary}-light`]: shade(primary, 0),
      [`--mantine-color-${primary}-light-hover`]: shade(primary, 1),
      ...app.light,
    },
    dark: {
      '--mantine-color-dimmed': shade('dark', 1),
      '--mantine-color-error': shade('red', 4),
      '--mantine-color-placeholder': shade('dark', 1),
      '--mantine-color-success': shade('teal', 4),
      '--mantine-color-anchor': shade(primary, 3),
      ...app.dark,
    },
  };
};
