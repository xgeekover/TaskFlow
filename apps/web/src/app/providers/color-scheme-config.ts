/**
 * The colour-scheme choice (D-121): dark by default, light, or "system" (`auto` — the OS `prefers-color-scheme`). It
 * is remembered in this browser only — never sent to the API, never stored on the account.
 *
 * No Mantine import here on purpose: playwright.config.ts (the `en` project's stored light scheme) and the drift test
 * of index.html's inline script (tests/app/color-scheme-script.test.ts) read these constants without the UI library.
 * That inline script repeats the key and the default by hand (it runs before any module); the test keeps them equal.
 */

/** The choices in menu order (`ColorSchemeMenu`): 다크 / 라이트 / 시스템. The values are Mantine's `MantineColorScheme`. */
export const COLOR_SCHEME_CHOICES = ['dark', 'light', 'auto'] as const;

export type ColorSchemeChoice = (typeof COLOR_SCHEME_CHOICES)[number];

/** What a browser without a stored choice shows (the user's decision of 2026-11-23). */
export const DEFAULT_COLOR_SCHEME: ColorSchemeChoice = 'dark';

/** localStorage key, after the app's `taskflow.<name>` convention (cf. `LANGUAGE_STORAGE_KEY`). */
export const COLOR_SCHEME_STORAGE_KEY = 'taskflow.color-scheme';
