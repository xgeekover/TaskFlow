import { createTheme } from '@mantine/core';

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
