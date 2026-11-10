/**
 * E2E-00 smoke (testing-strategy §5.3, outside the 13 required flows): the app shell and the language switch, and —
 * since Phase 2 — the API reached through the page's own origin (dev server proxy, D-012).
 */
import { expect, test } from './support/fixtures';

test(
  'E2E-00 login screen loads and the language can be switched and is remembered',
  { tag: ['@E2E-00'] },
  async ({ page, lang }) => {
    // The `ko` project starts with nothing stored (Korean, the default) and switches to English; the `en` project starts
    // with English stored and switches to Korean. The texts are written out on purpose: a broken catalogue must fail here.
    const screen = {
      ko: { heading: '로그인', title: '로그인 · TaskFlow', language: '언어' },
      en: { heading: 'Sign in', title: 'Sign in · TaskFlow', language: 'Language' },
    } as const;
    const other = lang === 'ko' ? 'en' : 'ko';
    await page.goto('/login');

    await expect(page.getByRole('heading', { level: 1, name: screen[lang].heading })).toBeVisible();
    await expect(page.locator('html')).toHaveAttribute('lang', lang);
    await expect(page).toHaveTitle(screen[lang].title);

    await page.getByRole('combobox', { name: screen[lang].language }).selectOption(other);

    await expect(page.getByRole('heading', { level: 1, name: screen[other].heading })).toBeVisible();
    await expect(page.locator('html')).toHaveAttribute('lang', other);
    await expect(page).toHaveTitle(screen[other].title);

    await page.reload();

    await expect(page.getByRole('heading', { level: 1, name: screen[other].heading })).toBeVisible();
    await expect(page.getByRole('combobox', { name: screen[other].language })).toHaveValue(other);
  },
);

test(
  'E2E-00 the app gets its CSRF token from the API through its own origin',
  { tag: ['@E2E-00'] },
  async ({ page, baseURL }) => {
    const csrf = page.waitForResponse((response) => new URL(response.url()).pathname === '/api/v1/auth/csrf');
    await page.goto('/login');

    const response = await csrf;
    expect(response.status()).toBe(200);
    expect(new URL(response.url()).origin).toBe(new URL(baseURL ?? '').origin);
    // The SPA copies the cookie into the X-XSRF-TOKEN header, so the cookie must be readable by script (D-012).
    const token = (await page.context().cookies()).find((cookie) => cookie.name === 'XSRF-TOKEN');
    expect({ present: token !== undefined, httpOnly: token?.httpOnly }).toEqual({ present: true, httpOnly: false });
  },
);
