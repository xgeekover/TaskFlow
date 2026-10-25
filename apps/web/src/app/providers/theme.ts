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

/**
 * Mantine's light-scheme `dimmed` text (gray.6 #868e96) is only 3.32:1 on white — below the WCAG AA 4.5:1 for body
 * text (NFR-085, found by the E2E axe check in P2-T03). gray.7 (#495057) reaches 8.18:1 and stays visibly secondary.
 */
export const cssVariablesResolver: CSSVariablesResolver = (resolvedTheme) => ({
  variables: {},
  light: { '--mantine-color-dimmed': resolvedTheme.colors.gray[7] ?? '#495057' },
  dark: {},
});
