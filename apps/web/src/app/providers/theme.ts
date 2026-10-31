import { type CSSVariablesResolver, createTheme } from '@mantine/core';

/**
 * Minimal design tokens. Shade 7 is the light-scheme primary because indigo.6
 * (#4c6ef5) reaches only ~4.3:1 against white; indigo.7 (#4263eb) passes the
 * WCAG AA 4.5:1 text contrast for links and white-on-filled buttons.
 */
export const theme = createTheme({
  primaryColor: 'indigo',
  primaryShade: { light: 7, dark: 5 },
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
 * Light-scheme colour tokens whose Mantine 9 defaults fall below the WCAG AA 4.5:1 text contrast (NFR-085). Each
 * replacement keeps a margin above 4.5:1 (ratios against the white body unless noted; tests/app/theme.test.tsx
 * recomputes them from the resolved values, so a Mantine upgrade that moves a default is caught there):
 *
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
 * The dark scheme keeps Mantine's values: the app offers no dark mode (light by default, no switch anywhere).
 */
export const cssVariablesResolver: CSSVariablesResolver = (resolvedTheme) => {
  const primary = resolvedTheme.primaryColor;
  return {
    variables: {},
    light: {
      '--mantine-color-dimmed': shade('gray', 7),
      '--mantine-color-error': shade('red', 9),
      '--mantine-color-placeholder': shade('gray', 7),
      '--mantine-color-success': shade('teal', 9),
      [`--mantine-color-${primary}-light`]: shade(primary, 0),
      [`--mantine-color-${primary}-light-hover`]: shade(primary, 1),
    },
    dark: {},
  };
};
